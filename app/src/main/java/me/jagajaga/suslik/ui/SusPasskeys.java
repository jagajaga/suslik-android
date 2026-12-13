/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.app.Activity;
import android.os.Build;
import android.os.CancellationSignal;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.credentials.CreateCredentialResponse;
import androidx.credentials.CreatePublicKeyCredentialRequest;
import androidx.credentials.CreatePublicKeyCredentialResponse;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.GetPublicKeyCredentialOption;
import androidx.credentials.PublicKeyCredential;
import androidx.credentials.exceptions.CreateCredentialException;
import androidx.credentials.exceptions.GetCredentialException;

import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.tool.UI;

import java.util.concurrent.Executor;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Passkeys (WebAuthn) through Android Credential Manager: register one after signing in with
 * password + TOTP, then use it as a backup way to sign in. The relying party is the server's domain,
 * which lists this app in /.well-known/assetlinks.json.
 */
// feature: auth.passkeys
public final class SusPasskeys {
  private SusPasskeys () { }

  private static final Executor MAIN = UI::post;

  public interface Done {
    void onDone (boolean ok);
  }

  private static String deviceName () {
    return Build.MANUFACTURER + " " + Build.MODEL;
  }

  private static void fail (String message) {
    UI.showToast(SusStrings.get(SusStrings.PASSKEY_FAILED) + message, Toast.LENGTH_LONG);
  }

  /** Creates a passkey for the signed-in account. */
  // feature: auth.passkeys.add
  public static void register (ViewController<?> c) {
    register(c, null);
  }

  /** Creates a passkey; {@code onAdded} runs on the UI thread once the server has it. */
  public static void register (ViewController<?> c, Runnable onAdded) {
    Activity activity = c.context();
    c.tdlib().client().send(new SusFunctions.Passkey(SusFunctions.Passkey.REGISTER_OPTIONS, null, null, null, null), result -> {
      if (!(result instanceof TdApi.Text)) {
        fail(result instanceof TdApi.Error ? me.jagajaga.suslik.core.PlainReason.of(result, null) : me.jagajaga.suslik.core.PlainReason.REFUSED);
        return;
      }
      try {
        JSONObject j = new JSONObject(((TdApi.Text) result).text);
        String requestId = j.getString("requestId");
        String options = j.getJSONObject("options").toString();
        UI.post(() -> CredentialManager.create(activity).createCredentialAsync(activity, new CreatePublicKeyCredentialRequest(options),
          new CancellationSignal(), MAIN, new CredentialManagerCallback<CreateCredentialResponse, CreateCredentialException>() {
            @Override
            public void onResult (CreateCredentialResponse response) {
              if (!(response instanceof CreatePublicKeyCredentialResponse)) {
                fail("unexpected response");
                return;
              }
              String json = ((CreatePublicKeyCredentialResponse) response).getRegistrationResponseJson();
              c.tdlib().client().send(new SusFunctions.Passkey(SusFunctions.Passkey.REGISTER_VERIFY, null, requestId, json, deviceName()), r -> {
                if (r instanceof TdApi.Ok) {
                  UI.showToast(SusStrings.get(SusStrings.PASSKEY_ADDED), Toast.LENGTH_LONG);
                  if (onAdded != null) UI.post(onAdded);
                } else fail(r instanceof TdApi.Error ? me.jagajaga.suslik.core.PlainReason.of(r, null) : me.jagajaga.suslik.core.PlainReason.REFUSED);
              });
            }

            @Override
            public void onError (@NonNull CreateCredentialException e) {
              fail(e.getMessage() != null ? e.getMessage() : e.getType());
            }
          }));
      } catch (Exception e) {
        fail(e.getMessage());
      }
    });
  }

  /** Signs in with a passkey on the sign-in screen. */
  // feature: auth.passkey_sign_in
  public static void signIn (ViewController<?> c, String serverUrl, Done done) {
    Activity activity = c.context();
    c.tdlib().client().send(new SusFunctions.Passkey(SusFunctions.Passkey.LOGIN_OPTIONS, serverUrl, null, null, null), result -> {
      if (!(result instanceof TdApi.Text)) {
        fail(result instanceof TdApi.Error ? me.jagajaga.suslik.core.PlainReason.of(result, null) : me.jagajaga.suslik.core.PlainReason.REFUSED);
        UI.post(() -> done.onDone(false));
        return;
      }
      try {
        JSONObject j = new JSONObject(((TdApi.Text) result).text);
        String requestId = j.getString("requestId");
        String options = j.getJSONObject("options").toString();
        GetCredentialRequest request = new GetCredentialRequest.Builder()
          .addCredentialOption(new GetPublicKeyCredentialOption(options))
          .build();
        UI.post(() -> CredentialManager.create(activity).getCredentialAsync(activity, request, new CancellationSignal(), MAIN,
          new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
            @Override
            public void onResult (GetCredentialResponse response) {
              if (!(response.getCredential() instanceof PublicKeyCredential)) {
                fail("unexpected credential");
                done.onDone(false);
                return;
              }
              String json = ((PublicKeyCredential) response.getCredential()).getAuthenticationResponseJson();
              c.tdlib().client().send(new SusFunctions.Passkey(SusFunctions.Passkey.LOGIN_VERIFY, serverUrl, requestId, json, deviceName()), r -> UI.post(() -> {
                if (!(r instanceof TdApi.Ok)) fail(r instanceof TdApi.Error ? me.jagajaga.suslik.core.PlainReason.of(r, null) : me.jagajaga.suslik.core.PlainReason.REFUSED);
                done.onDone(r instanceof TdApi.Ok);
              }));
            }

            @Override
            public void onError (@NonNull GetCredentialException e) {
              fail(e.getMessage() != null ? e.getMessage() : e.getType());
              done.onDone(false);
            }
          }));
      } catch (Exception e) {
        fail(e.getMessage());
        UI.post(() -> done.onDone(false));
      }
    });
  }
}
