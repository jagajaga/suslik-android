/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.legacy;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountAuthenticatorResponse;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import org.thunderdog.challegram.BuildConfig;

/**
 * Removes the "Telegram" system account that Telegram X's sync adapter added (versions up to 2.1.69).
 *
 * <p>Only the app that declares an account type's authenticator may remove its accounts, and an update without the
 * declaration leaves them in Android's database (hidden from Settings, measured on Android 14). So {@link Service}
 * stays declared, adds nothing and answers nothing, until installs have run {@link #remove} once after updating
 * ({@code SusBootReceiver}, on MY_PACKAGE_REPLACED); then it and {@code res/xml/legacy_account.xml} go.
 */
public final class LegacyAccount {
  private static final String TAG = "Suslik";
  /** The type Telegram X registered: {@code <applicationId>.sync.account}. */
  public static final String TYPE = BuildConfig.APPLICATION_ID + ".sync.account";

  private LegacyAccount () { }

  /** Removes every account of {@link #TYPE}; a no-op once there is none. */
  public static void remove (Context context) {
    try {
      AccountManager am = AccountManager.get(context.getApplicationContext());
      for (Account a : am.getAccountsByType(TYPE)) {
        boolean removed = am.removeAccountExplicitly(a);
        Log.i(TAG, "legacy system account removed: " + removed);
      }
    } catch (RuntimeException e) {
      Log.w(TAG, "legacy system account: " + e);
    }
  }

  /** The declaration that lets {@link #remove} work: refuses every request. */
  public static final class Service extends android.app.Service {
    private Authenticator authenticator;

    @Override
    public void onCreate () {
      super.onCreate();
      authenticator = new Authenticator(this);
    }

    @Override
    public IBinder onBind (Intent intent) {
      return authenticator.getIBinder();
    }
  }

  private static final class Authenticator extends AbstractAccountAuthenticator {
    Authenticator (Context context) {
      super(context);
    }

    @Override public Bundle editProperties (AccountAuthenticatorResponse r, String type) { return null; }
    @Override public Bundle addAccount (AccountAuthenticatorResponse r, String type, String tokenType, String[] features, Bundle options) { return null; }
    @Override public Bundle confirmCredentials (AccountAuthenticatorResponse r, Account a, Bundle options) { return null; }
    @Override public Bundle getAuthToken (AccountAuthenticatorResponse r, Account a, String tokenType, Bundle options) { return null; }
    @Override public String getAuthTokenLabel (String tokenType) { return null; }
    @Override public Bundle updateCredentials (AccountAuthenticatorResponse r, Account a, String tokenType, Bundle options) { return null; }
    @Override public Bundle hasFeatures (AccountAuthenticatorResponse r, Account a, String[] features) { return null; }
  }
}
