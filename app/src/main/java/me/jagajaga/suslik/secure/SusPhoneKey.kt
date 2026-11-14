/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.secure

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.tr
import org.thunderdog.challegram.R
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.tool.UI
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * This phone's key for Settings → Secrets & payments (docs/modules/app-secure.md in suslik): a P-256 key in
 * the Android keystore that signs only right after a strong biometric check (StrongBox when the phone has it). The
 * host knows its public half once the owner enrolled it with his authenticator code; a change it signs is his.
 * The demo has no fingerprint: an in-memory key, and a glass sheet stands in for the prompt.
 */
object SusPhoneKey {
  private const val ALIAS = "suslik-secure-v1"
  private var demoKey: KeyPair? = null

  private fun store(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

  /** The public key (SubjectPublicKeyInfo, base64), or null before one is made. */
  fun publicKey(): String? {
    if (SusDemo.isActive) return demoKey?.public?.encoded?.let { Base64.getEncoder().encodeToString(it) }
    val cert = runCatching { store().getCertificate(ALIAS) }.getOrNull() ?: return null
    return Base64.getEncoder().encodeToString(cert.publicKey.encoded)
  }

  /** The public key, made first when there is none. */
  fun ensure(): String {
    publicKey()?.let { return it }
    if (SusDemo.isActive) {
      demoKey = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
      return publicKey()!!
    }
    fun make(strongBox: Boolean) {
      val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setUserAuthenticationRequired(true)
        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) // every signature: a fresh check
        .setInvalidatedByBiometricEnrollment(true) // a fingerprint added later cannot use it
        .setIsStrongBoxBacked(strongBox)
        .build()
      KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }
    try {
      make(true)
    } catch (e: ProviderException) { // no StrongBox on this phone (StrongBoxUnavailableException): the TEE
      make(false)
    }
    return publicKey()!!
  }

  /** Drops the key (the host is told separately: device.forget). */
  fun forget() {
    demoKey = null
    if (!SusDemo.isActive) runCatching { store().deleteEntry(ALIAS) }
  }

  fun canSign(c: ViewController<*>): Boolean = SusDemo.isActive ||
    BiometricManager.from(c.context()).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

  /**
   * Signs [payload] after the owner's fingerprint (or face, where it counts as strong). [done] gets the signature
   * (DER, base64), or null when he cancelled or it failed (already said on screen).
   */
  fun sign(c: ViewController<*>, title: String, what: String, payload: String, done: (String?) -> Unit) {
    if (SusDemo.isActive) {
      val key = demoKey ?: run { ensure(); demoKey!! }
      // The demo's stand-in for the prompt: the app's own glass option sheet, tapped like the real one.
      c.showOptions("$title\n$what\n" + tr("Demo: no fingerprint on this device.", "Демо: на этом устройстве нет отпечатка."),
        intArrayOf(R.id.btn_suslikSecureTouch, R.id.btn_cancel),
        arrayOf(tr("Touch to confirm", "Подтвердить касанием"), c.context().getString(R.string.Cancel)),
        intArrayOf(ViewController.OptionColor.BLUE, ViewController.OptionColor.NORMAL),
        intArrayOf(R.drawable.baseline_fingerprint_24, R.drawable.baseline_cancel_24)) { _, id ->
        if (id == R.id.btn_suslikSecureTouch) {
          val s = Signature.getInstance("SHA256withECDSA").apply { initSign(key.private); update(payload.toByteArray()) }
          done(Base64.getEncoder().encodeToString(s.sign()))
        } else done(null)
        true
      }
      return
    }
    val activity = c.context() as? FragmentActivity ?: return done(null)
    val signature = try {
      Signature.getInstance("SHA256withECDSA").apply { initSign(store().getKey(ALIAS, null) as PrivateKey) }
    } catch (e: KeyPermanentlyInvalidatedException) { // fingerprints changed since: this key is gone for good
      forget()
      UI.showToast(tr("Your fingerprints changed: set this phone up again with your code.",
        "Отпечатки изменились: настройте телефон заново с кодом."), Toast.LENGTH_LONG)
      return done(null)
    } catch (e: Exception) {
      UI.showToast(tr("This phone's key cannot sign: ", "Ключ телефона не может подписать: ") + e.javaClass.simpleName, Toast.LENGTH_LONG)
      return done(null)
    }
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
      override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
        val s = result.cryptoObject?.signature ?: return done(null)
        done(runCatching { s.update(payload.toByteArray()); Base64.getEncoder().encodeToString(s.sign()) }.getOrNull())
      }

      override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_CANCELED) {
          UI.showToast(errString.toString(), Toast.LENGTH_LONG)
        }
        done(null)
      }
    })
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder()
      .setTitle(title)
      .setSubtitle(what)
      .setNegativeButtonText(c.context().getString(R.string.Cancel))
      .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
      .setConfirmationRequired(true)
      .build(), BiometricPrompt.CryptoObject(signature))
  }
}
