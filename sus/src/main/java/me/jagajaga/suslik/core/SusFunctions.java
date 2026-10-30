/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

/**
 * Suslik requests that have no TDLib equivalent. They travel through the same
 * {@code Client.send} pipe as regular TdApi functions, so UI code needs no new plumbing.
 */
public final class SusFunctions {
  private SusFunctions () { }

  /** Log in to suslik-gateway. Valid in authorizationStateWaitPhoneNumber. Returns Ok. */
  public static final class Login extends TdApi.Function<TdApi.Ok> {
    public static final int CONSTRUCTOR = 0x5a5a0001;
    public String serverUrl;
    public String password;
    public String totp;
    public String deviceName;

    public Login (String serverUrl, String password, String totp, String deviceName) {
      this.serverUrl = serverUrl;
      this.password = password;
      this.totp = totp;
      this.deviceName = deviceName;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }

    @Override
    public String toString () {
      return "SusLogin { serverUrl = " + serverUrl + " }"; // never log credentials
    }
  }

  /** Create a new conversation with the bot. Returns the new TdApi.Chat. */
  public static final class CreateChat extends TdApi.Function<TdApi.Chat> {
    public static final int CONSTRUCTOR = 0x5a5a0002;
    public String title;

    public CreateChat (String title) {
      this.title = title;
    }

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** Server URL the current session talks to, as TdApi.Text. */
  public static final class GetServerUrl extends TdApi.Function<TdApi.Text> {
    public static final int CONSTRUCTOR = 0x5a5a0003;

    @Override
    public int getConstructor () {
      return CONSTRUCTOR;
    }
  }

  /** Ok or a Suslik-specific error code; see {@link SusEngine}. */
  public static final int ERROR_UNSUPPORTED = 501;
  public static final String UNSUPPORTED_PREFIX = "SUSLIK_UNSUPPORTED";

  public static boolean isUnsupported (TdApi.Error error) {
    return error != null && error.code == ERROR_UNSUPPORTED;
  }
}
