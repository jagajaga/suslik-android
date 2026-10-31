/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;

/** Plugs {@link SusEngine} into {@link Client} (looked up by name, see Client.DEFAULT_PROVIDER). */
public final class SusProvider implements Client.Provider {
  @Override
  public Client.Engine create (Client.ResultHandler updateHandler, Client.ExceptionHandler updateExceptionHandler, Client.ExceptionHandler defaultExceptionHandler) {
    return new SusEngine(updateHandler, updateExceptionHandler, defaultExceptionHandler);
  }

  @Override
  public TdApi.Object execute (TdApi.Function<?> query) {
    return SyncFunctions.execute(query);
  }
}
