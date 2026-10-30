/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.drinkless.tdlib;

import me.jagajaga.suslik.core.SusEngine;
import me.jagajaga.suslik.core.SyncFunctions;

/**
 * Drop-in replacement for TDLib's JNI {@code Client}. Same public surface, but every request
 * is served by {@link SusEngine}, which talks to suslik-gateway instead of Telegram.
 * Results and updates are delivered on the engine's own thread, as TDLib does.
 */
public final class Client {
  public interface ResultHandler {
    void onResult (TdApi.Object object);
  }

  public interface ExceptionHandler {
    void onException (Throwable e);
  }

  public interface LogMessageHandler {
    void onLogMessage (int verbosityLevel, String message);
  }

  public static class ExecutionException extends Exception {
    public final TdApi.Error error;

    ExecutionException (TdApi.Error error) {
      super(error.code + ": " + error.message);
      this.error = error;
    }
  }

  private final SusEngine engine;

  private Client (ResultHandler updateHandler, ExceptionHandler updateExceptionHandler, ExceptionHandler defaultExceptionHandler) {
    this.engine = new SusEngine(updateHandler, updateExceptionHandler, defaultExceptionHandler);
  }

  public void send (TdApi.Function<?> query, ResultHandler resultHandler, ExceptionHandler exceptionHandler) {
    engine.send(query, resultHandler, exceptionHandler);
  }

  public void send (TdApi.Function<?> query, ResultHandler resultHandler) {
    send(query, resultHandler, null);
  }

  @SuppressWarnings("unchecked")
  public static <T extends TdApi.Object> T execute (TdApi.Function<T> query) throws ExecutionException {
    TdApi.Object object = SyncFunctions.execute(query);
    if (object instanceof TdApi.Error) {
      throw new ExecutionException((TdApi.Error) object);
    }
    return (T) object;
  }

  public static Client create (ResultHandler updateHandler, ExceptionHandler updateExceptionHandler, ExceptionHandler defaultExceptionHandler) {
    return new Client(updateHandler, updateExceptionHandler, defaultExceptionHandler);
  }

  public static void setLogMessageHandler (int maxVerbosityLevel, LogMessageHandler logMessageHandler) {
    // Suslik has no native log stream.
  }

  /** Engine behind this client, for Suslik-specific calls that have no TdApi equivalent. */
  public SusEngine engine () {
    return engine;
  }
}
