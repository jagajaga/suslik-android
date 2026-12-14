/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import me.jagajaga.suslik.core.circles.DemoCircles
import me.jagajaga.suslik.core.circles.Proto
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * This device's circles keys (docs/CIRCLES.md §8.2, §15.3): the **approver key**, a P-256 key in the Android keystore
 * (StrongBox when there is one) that signs only right after a strong biometric or the passcode, for every signature,
 * and is separate from the step-up key ([me.jagajaga.suslik.secure.SusPhoneKey], another alias); and the **audit
 * key**, an X-Wing seed kept only wrapped by a keystore AES key, which opens the digest's sealed questions. The
 * per-key counter of envelopes lives here too, and never goes down. The demo signs with DemoCircles' invented phone key,
 * behind the app's own option sheet in place of the prompt.
 */
// feature: approvers.manage
object SusApproverKey {
  private const val ALIAS = "suslik-approver-v1"
  private const val WRAP_ALIAS = "suslik-audit-wrap-v1"
  private const val AGREE_ALIAS = "suslik-approver-agree-v1"
  private const val PREFS = "suslik_circles_keys"

  private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
  private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The approver key's public half (base64url SEC1), or null before one is made. */
  fun publicKey(): String? {
    if (SusDemo.isActive) return DemoCircles.devicePub()
    return runCatching { store().getCertificate(ALIAS)?.publicKey?.let { Proto.pubOf(it) } }.getOrNull()
  }

  fun keyId(): String? = publicKey()?.let { Proto.keyId(it) }

  /** Makes the approver key when there is none; null when the phone cannot (no screen lock). */
  fun ensure(): String? {
    publicKey()?.let { return it }
    fun make(strongBox: Boolean) {
      val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setUserAuthenticationRequired(true)
        // 0: every signature asks again
        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        .setInvalidatedByBiometricEnrollment(true)
        .setIsStrongBoxBacked(strongBox)
        .build()
      KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
    try {
      try {
        make(true)
      } catch (e: ProviderException) {
        make(false)
      }
    } catch (e: Exception) {
      return null
    }
    return publicKey()
  }

  /** Drops the approver key and the audit key (this device was removed, or circles was reset on the host). */
  fun forget(c: Context) {
    if (!SusDemo.isActive) runCatching { store().deleteEntry(ALIAS) }
    prefs(c).edit().remove("audit").remove("ctr").apply {
      prefs(c).all.keys.filter { it.startsWith("secret.") }.forEach { remove(it) }
      demoKept.clear()
    }.apply()
  }

  // ---------------------------------------------------------------- the key-agreement key (adding this device)

  /**
   * This device's P-256 key-agreement key (PURPOSE_AGREE_KEY, Android 12+), which an enrolled device seals the audit
   * key to when it adds this one (audit_wrap, PROTOCOL.md §14); null where the keystore has none (no wrap then).
   */
  fun agreePub(): String? {
    if (SusDemo.isActive) return Proto.pubOfScalar(demoAgree)
    if (android.os.Build.VERSION.SDK_INT < 31) return null
    runCatching { store().getCertificate(AGREE_ALIAS)?.publicKey?.let { return Proto.pubOf(it) } }
    return runCatching {
      val spec = KeyGenParameterSpec.Builder(AGREE_ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).build()
      KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
      store().getCertificate(AGREE_ALIAS)?.publicKey?.let { Proto.pubOf(it) }
    }.getOrNull()
  }

  private val demoAgree: ByteArray by lazy { me.jagajaga.suslik.core.circles.Enrolment.newScalar() }

  /** ECDH with the agreement key, for opening an audit_wrap. */
  fun agreement(): me.jagajaga.suslik.core.circles.Seal.Agreement {
    if (SusDemo.isActive) return me.jagajaga.suslik.core.circles.Seal.agreement(Proto.privFromScalar(demoAgree))
    return me.jagajaga.suslik.core.circles.Seal.Agreement { eph ->
      runCatching {
        val ka = javax.crypto.KeyAgreement.getInstance("ECDH", "AndroidKeyStore")
        ka.init(store().getKey(AGREE_ALIAS, null) as PrivateKey)
        ka.doPhase(eph, true)
        ka.generateSecret()
      }.getOrNull()
    }
  }

  // ---------------------------------------------------------------- the counter

  /** The next envelope counter: above both this device's own and the highest the chains hold for its key. */
  fun nextCounter(c: Context, chainsMax: Long): Long {
    val p = prefs(c)
    val next = maxOf(p.getLong("ctr", 0L), chainsMax) + 1
    p.edit().putLong("ctr", next).commit()
    return next
  }

  // ---------------------------------------------------------------- the audit key

  private fun wrapKey(): SecretKey {
    (store().getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
    val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    g.init(KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
    return g.generateKey()
  }

  /** Keeps the audit seed, wrapped by the keystore key (never in the clear on disk). */
  fun keepAuditSeed(c: Context, seed: ByteArray) {
    if (SusDemo.isActive) return
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
    val ct = cipher.doFinal(seed)
    prefs(c).edit().putString("audit", Proto.b64u(cipher.iv) + "." + Proto.b64u(ct)).apply()
  }

  /** The audit seed, unwrapped; null when this device has none. */
  fun auditSeed(c: Context): ByteArray? {
    if (SusDemo.isActive) return Proto.unhex(DemoCircles.auditSeedHex())
    val kept = prefs(c).getString("audit", null) ?: return null
    return runCatching {
      val (iv, ct) = kept.split('.').let { Proto.unb64u(it[0]) to Proto.unb64u(it[1]) }
      Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv)) }.doFinal(ct)
    }.getOrNull()
  }

  // ---------------------------------------------------------------- other secrets kept beside the approver key

  private val demoKept = HashMap<String, ByteArray>()

  private fun secretKey(name: String) = "secret." + name

  /** Keeps [value] under [name], wrapped by the same keystore key as the audit seed (circles phase 4: the revocation). */
  fun keepSecret(c: Context, name: String, value: ByteArray) {
    if (SusDemo.isActive) { demoKept[name] = value; return }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
    val ct = cipher.doFinal(value)
    prefs(c).edit().putString(secretKey(name), Proto.b64u(cipher.iv) + "." + Proto.b64u(ct)).apply()
  }

  /** What [keepSecret] kept under [name], unwrapped; null when there is none. */
  fun secret(c: Context, name: String): ByteArray? {
    if (SusDemo.isActive) return demoKept[name]
    val kept = prefs(c).getString(secretKey(name), null) ?: return null
    return runCatching {
      val (iv, ct) = kept.split('.').let { Proto.unb64u(it[0]) to Proto.unb64u(it[1]) }
      Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv)) }.doFinal(ct)
    }.getOrNull()
  }

  // ---------------------------------------------------------------- signing

  fun canSign(c: ViewController<*>): Boolean = SusDemo.isActive ||
    BiometricManager.from(c.context()).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

  /**
   * Signs [message] (the envelope's bytes: label ‖ C ‖ heads.approvers ‖ root) right after the owner's fingerprint,
   * face or passcode. [done] gets the raw r‖s signature, or null when he cancelled or it failed (already said).
   */
  fun sign(c: ViewController<*>, title: String, what: String, message: ByteArray, done: (ByteArray?) -> Unit) {
    if (SusDemo.isActive) {
      // the demo's stand-in for the prompt: the app's own option sheet, tapped like the real one
      c.showOptions("$title\n$what", intArrayOf(R.id.btn_suslikSecureTouch, R.id.btn_cancel),
        arrayOf(title, c.context().getString(R.string.Cancel)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
        done(if (id == R.id.btn_suslikSecureTouch) Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), message)) else null)
        true
      }
      return
    }
    val activity = c.context() as? FragmentActivity ?: return done(null)
    val signature = try {
      Signature.getInstance("SHA256withECDSA").apply { initSign(store().getKey(ALIAS, null) as PrivateKey) }
    } catch (e: KeyPermanentlyInvalidatedException) { // fingerprints or the lock changed: this key is gone for good
      return done(null)
    } catch (e: Exception) {
      return done(null)
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val s = result.cryptoObject?.signature ?: return done(null)
        done(runCatching { s.update(message); Proto.derToRaw(s.sign()) }.getOrNull())
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_CANCELED) {
          UI.showToast(errString.toString(), Toast.LENGTH_LONG)
        }
        done(null)
      }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle(title)
      .setSubtitle(what)
      .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
      .setConfirmationRequired(true)
    prompt.authenticate(info.build(), BiometricPrompt.CryptoObject(signature))
  }
}
