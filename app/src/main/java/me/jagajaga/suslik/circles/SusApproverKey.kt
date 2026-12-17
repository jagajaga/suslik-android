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
import me.jagajaga.suslik.core.circles.Seal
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
 * keys**, X-Wing seeds that open what the front desk keeps sealed for him: every one this device was given, since each
 * device removed and each new recovery code sets a new one. They reach it sealed to its **key-agreement key**, an X-Wing
 * seed of its own ([me.jagajaga.suslik.core.circles.AuditKeys]). All are kept only wrapped by a keystore AES key. The
 * per-key counter of envelopes lives here too, and never goes down. The demo signs with DemoCircles' invented phone key,
 * behind the app's own option sheet in place of the prompt.
 */
// feature: approvers.manage
object SusApproverKey {
  private const val ALIAS = "suslik-approver-v1"
  private const val WRAP_ALIAS = "suslik-audit-wrap-v1"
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

  /** Drops the approver key, its key-agreement key and the audit keys (this device was removed, or circles was reset on the host). */
  fun forget(c: Context) {
    if (!SusDemo.isActive) runCatching { store().deleteEntry(ALIAS) }
    prefs(c).edit().remove("audit_seeds").remove("agree").remove("agree_for").remove("ctr").apply()
  }

  // ---------------------------------------------------------------- the key-agreement key

  /**
   * This device's key-agreement public key, which the chain names by hash and every new audit key is wrapped to. It
   * belongs to the approver key: another approver key (a lock change ends one for good) is another device, and no two
   * devices may name one. Null when this phone has no approver key or its keystore fails.
   */
  fun agreePub(c: Context): String? = agreeSeed(c, true)?.let { Seal.pub(it) }

  /** The key-agreement key's seed; null when there is none. */
  fun agreeSeed(c: Context): ByteArray? = agreeSeed(c, false)

  private fun agreeSeed(c: Context, make: Boolean): ByteArray? {
    if (SusDemo.isActive) return DemoCircles.deviceAgreeSeed()
    val key = keyId() ?: return null
    val p = prefs(c)
    if (p.getString("agree_for", null) == key) p.getString("agree", null)?.let { open(it) }?.let { return it }
    if (!make) return null
    val seed = Proto.random(32)
    val kept = runCatching { wrap(seed) }.getOrNull() ?: return null
    // on disk before its public half goes anywhere
    return if (p.edit().putString("agree", kept).putString("agree_for", key).commit()) seed else null
  }

  // ---------------------------------------------------------------- the counter

  /** The next envelope counter: above both this device's own and the highest the chains hold for its key. */
  fun nextCounter(c: Context, chainsMax: Long): Long {
    val p = prefs(c)
    val next = maxOf(p.getLong("ctr", 0L), chainsMax) + 1
    p.edit().putLong("ctr", next).commit()
    return next
  }

  // ---------------------------------------------------------------- the audit keys

  private fun wrapKey(): SecretKey {
    (store().getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
    val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
    g.init(KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
    return g.generateKey()
  }

  private fun wrap(seed: ByteArray): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
    val ct = cipher.doFinal(seed)
    return Proto.b64u(cipher.iv) + "." + Proto.b64u(ct)
  }

  private fun open(kept: String): ByteArray? = runCatching {
    val (iv, ct) = kept.split('.').let { Proto.unb64u(it[0]) to Proto.unb64u(it[1]) }
    Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv)) }.doFinal(ct)
  }.getOrNull()

  /**
   * Keeps the audit seeds, each wrapped by the keystore key (never in the clear on disk), in place of those kept before;
   * false when they could not be. A new one is kept before the change that sets it is sent: its answer may never come.
   * One the keystore does not open now stays as it is, since it may be this device's only copy.
   */
  fun keepAuditSeeds(c: Context, seeds: List<ByteArray>): Boolean {
    if (SusDemo.isActive) return true.also { DemoCircles.keepAuditSeeds(seeds) }
    val shut = keptSeeds(c).filter { open(it) == null }
    val kept = runCatching { seeds.map { wrap(it) } }.getOrNull() ?: return false
    return prefs(c).edit().putString("audit_seeds", (shut + kept).joinToString(" ")).commit()
  }

  private fun keptSeeds(c: Context): List<String> = prefs(c).getString("audit_seeds", null).orEmpty().split(' ').filter { it.isNotEmpty() }

  /** The audit seeds kept, unwrapped; none when this device was given none. */
  fun auditSeeds(c: Context): List<ByteArray> {
    if (SusDemo.isActive) return DemoCircles.auditSeeds()
    return keptSeeds(c).mapNotNull { open(it) }
  }

  // ---------------------------------------------------------------- signing

  fun canSign(c: ViewController<*>): Boolean = SusDemo.isActive ||
    BiometricManager.from(c.context()).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

  /** Why there is no signature: he cancelled, this phone's key is gone for good, or the phone could not. */
  enum class Stop { CANCELLED, KEY_GONE, FAILED }

  /**
   * Signs [message] (the envelope's bytes: label ‖ C ‖ heads.approvers ‖ root) right after the owner's fingerprint,
   * face or passcode, the prompt saying [lines]: what he signs ("" when he has just read it on a sheet or a page). [done]
   * gets the raw r‖s signature; without one, [stopped] says why.
   */
  fun sign(c: ViewController<*>, title: String, what: String, lines: String, message: ByteArray, stopped: (Stop) -> Unit, done: (ByteArray) -> Unit) {
    if (SusDemo.isActive) {
      // the demo's stand-in for the prompt: the app's own option sheet, tapped like the real one
      var picked = false
      val sheet = c.showOptions(listOf(title, what, lines).filter { it.isNotEmpty() }.joinToString("\n"), intArrayOf(R.id.btn_suslikSecureTouch, R.id.btn_cancel),
        arrayOf(title, c.context().getString(R.string.Cancel)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
        picked = true
        if (id == R.id.btn_suslikSecureTouch) done(Proto.unb64u(Proto.signRaw(DemoCircles.deviceKey(), message))) else stopped(Stop.CANCELLED)
        true
      }
      if (sheet == null) return stopped(Stop.FAILED)
      sheet.setDismissListener { if (!picked) stopped(Stop.CANCELLED) }   // tapped away, as Back on the real prompt
      return
    }
    val activity = c.context() as? FragmentActivity ?: return stopped(Stop.FAILED)
    val signature = try {
      Signature.getInstance("SHA256withECDSA").apply { initSign(store().getKey(ALIAS, null) as PrivateKey) }
    } catch (e: KeyPermanentlyInvalidatedException) {
      // the fingerprints or the lock changed: this key is gone for good, and the next one made here is another device
      runCatching { store().deleteEntry(ALIAS) }
      return stopped(Stop.KEY_GONE)
    } catch (e: Exception) {
      android.util.Log.w("Suslik", "circles: no approver key to sign with", e)
      return stopped(Stop.FAILED)
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val sig = runCatching { result.cryptoObject!!.signature!!.let { s -> s.update(message); Proto.derToRaw(s.sign()) } }.getOrNull()
        if (sig != null) done(sig) else stopped(Stop.FAILED)
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_CANCELED
        // the system's own reason (too many tries, no screen lock), then that nothing was signed
        if (!cancelled) UI.showToast(errString.toString(), Toast.LENGTH_LONG)
        stopped(if (cancelled) Stop.CANCELLED else Stop.FAILED)
      }
    })
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle(title.ifEmpty { what })
      .setSubtitle(what)
      .setDescription(lines)
      .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
      .setConfirmationRequired(true)
    prompt.authenticate(info.build(), BiometricPrompt.CryptoObject(signature))
  }
}
