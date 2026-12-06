/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import me.jagajaga.suslik.core.PhoneKeyEntry
import me.jagajaga.suslik.settings.SusDemo
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * This phone's key for Settings → Secrets (suslik-gateway docs/API.md "Secrets", step-up): a P-256 key in the Android
 * keystore (StrongBox when the phone has it) that signs only right after a strong biometric or the phone's passcode,
 * for every signature. The host knows its public half once the owner set it up with his authenticator code; a change
 * it signs is his. Same alias as the 2026-11-14 Secrets & payments key, so a key made then is reused (same host device
 * list); a key made now also accepts the passcode, as the contract asks. The demo has no fingerprint: an in-memory
 * key, and the glass option sheet stands in for the prompt.
 */
// feature: secrets.step_up
object SusPhoneKey {
  private const val ALIAS = "suslik-secure-v1"
  private var demoKey: KeyPair? = null

  private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

  /** The public key (SubjectPublicKeyInfo DER, standard base64), or null before one is made. */
  fun publicKey(): String? {
    if (SusDemo.isActive) return demoKey?.public?.encoded?.let { Base64.getEncoder().encodeToString(it) }
    return PhoneKeyEntry.publicKey(entry)
  }

  private val entry = object : PhoneKeyEntry.Store {
    override fun publicKey(): String? = store().getCertificate(ALIAS)?.let { Base64.getEncoder().encodeToString(it.publicKey.encoded) }
    override fun hasKey(): Boolean = store().getKey(ALIAS, null) != null
    override fun listed(): Boolean = store().containsAlias(ALIAS)
    override fun make(): Boolean = makeKey()
  }

  /** The keystore did not give the key and did not say there is none: it stays as it is, and he can try again. */
  fun isUnreadable(): Boolean = !SusDemo.isActive && PhoneKeyEntry.state(entry) == PhoneKeyEntry.State.UNREADABLE

  fun cannotRead(): String = "Suslik couldn't read this phone's key. Nothing was changed. Try again."

  /** The public key that goes with a change sent without a signature; never makes or changes the phone's key. */
  fun forUnsigned(): String? = if (SusDemo.isActive) ensure() else PhoneKeyEntry.forUnsigned(entry)

  /**
   * For setting this phone up: the public key, made first only when there is none; null when the phone cannot make
   * one (no screen lock) or cannot read the one it has.
   */
  fun ensure(): String? {
    if (!SusDemo.isActive) return PhoneKeyEntry.ensure(entry)
    if (demoKey == null) {
      demoKey = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
    return publicKey()
  }

  private fun makeKey(): Boolean {
    fun make(strongBox: Boolean) {
      val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setUserAuthenticationRequired(true)
        // 0 = every signature asks again; a strong biometric or the phone's passcode.
        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        .setInvalidatedByBiometricEnrollment(true) // a fingerprint added later cannot use it
        .setIsStrongBoxBacked(strongBox)
        .build()
      KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
    try {
      try {
        make(true)
      } catch (e: ProviderException) { // no StrongBox on this phone (StrongBoxUnavailableException): the TEE
        make(false)
      }
    } catch (e: Exception) { // no secure screen lock: the keystore refuses a key that needs one
      UI.showToast("Set a screen lock on this phone first (Android settings → Security).", Toast.LENGTH_LONG)
      return false
    }
    return true
  }

  /** The demo's signature without its stand-in prompt, for the captures' links only; null outside the demo. */
  fun demoSign(payload: String): String? {
    if (!SusDemo.isActive) return null
    val key = demoKey ?: run { ensure(); demoKey!! }
    val s = Signature.getInstance("SHA256withECDSA").apply { initSign(key.private); update(payload.toByteArray(Charsets.UTF_8)) }
    return Base64.getEncoder().encodeToString(s.sign())
  }

  /** Drops the key (the host is told separately: device.forget). */
  fun forget() {
    demoKey = null
    if (!SusDemo.isActive) runCatching { store().deleteEntry(ALIAS) }
  }

  /** What the key accepts: both for keys made now, strong biometrics only for a 2026-11-14 key. */
  private fun authenticators(): Int {
    val key = runCatching { store().getKey(ALIAS, null) as? PrivateKey }.getOrNull() ?: return BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    val info = runCatching { KeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) }.getOrNull()
      ?: return BIOMETRIC_STRONG
    return if (info.userAuthenticationType and KeyProperties.AUTH_DEVICE_CREDENTIAL != 0) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_STRONG
  }

  fun canSign(c: ViewController<*>): Boolean = SusDemo.isActive ||
    BiometricManager.from(c.context()).canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS

  /** Why it cannot, in words. */
  fun cannotSign(): String = if (authenticators() and DEVICE_CREDENTIAL != 0)
    "Set a screen lock on this phone first (Android settings → Security)."
  else "Set up a fingerprint on this phone first (Android settings → Security)."

  /**
   * Signs [payload] (its UTF-8 bytes, SHA256withECDSA, DER) right after the owner's fingerprint, face or passcode.
   * [done] gets the signature (base64), or null when he cancelled or it failed (already said on screen).
   */
  fun sign(c: ViewController<*>, title: String, what: String, payload: String, done: (String?) -> Unit) {
    if (SusDemo.isActive) {
      val key = demoKey ?: run { ensure(); demoKey!! }
      // The demo's stand-in for the prompt: the app's own glass option sheet, tapped like the real one.
      c.showOptions("$title\n$what\n" + "Demo: no fingerprint on this device.",
        intArrayOf(R.id.btn_suslikSecureTouch, R.id.btn_cancel),
        arrayOf("Touch to confirm", c.context().getString(R.string.Cancel)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_suslikSecureTouch) {
          val s = Signature.getInstance("SHA256withECDSA").apply { initSign(key.private); update(payload.toByteArray(Charsets.UTF_8)) }
          done(Base64.getEncoder().encodeToString(s.sign()))
        } else done(null)
        true
      }
      return
    }
    val activity = c.context() as? FragmentActivity ?: return done(null)
    val allowed = authenticators()
    val signature = try {
      Signature.getInstance("SHA256withECDSA").apply { initSign(store().getKey(ALIAS, null) as PrivateKey) }
    } catch (e: KeyPermanentlyInvalidatedException) { // fingerprints or the lock changed since: this key is gone for good
      forget()
      UI.showToast("Your fingerprints or screen lock changed: set this phone up again with your code.", Toast.LENGTH_LONG)
      return done(null)
    } catch (e: Exception) {
      UI.showToast("This phone can't sign with its key. Set this phone up again with your code.", Toast.LENGTH_LONG)
      return done(null)
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val s = result.cryptoObject?.signature ?: return done(null)
        done(runCatching { s.update(payload.toByteArray(Charsets.UTF_8)); Base64.getEncoder().encodeToString(s.sign()) }.getOrNull())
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
      .setAllowedAuthenticators(allowed)
      .setConfirmationRequired(true)
    if (allowed and DEVICE_CREDENTIAL == 0) info.setNegativeButtonText(c.context().getString(R.string.Cancel)) // not allowed with the passcode
    prompt.authenticate(info.build(), BiometricPrompt.CryptoObject(signature))
  }
}
