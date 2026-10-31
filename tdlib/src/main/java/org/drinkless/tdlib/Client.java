/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.drinkless.tdlib;

/**
 * Drop-in replacement for TDLib's JNI {@code Client}, with the same public surface.
 * There is no native library: every request is served by a {@link Provider}, which in the
 * app is {@code me.jagajaga.suslik.core.SusProvider} (talks to suslik-gateway). It lives
 * in another module, so it is looked up by name the first time a client is needed.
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

    public ExecutionException (TdApi.Error error) {
      super(error.code + ": " + error.message);
      this.error = error;
    }
  }

  /** One running client instance. */
  public interface Engine {
    void send (TdApi.Function<?> query, ResultHandler resultHandler, ExceptionHandler exceptionHandler);
  }

  /** Creates engines and answers synchronous requests. */
  public interface Provider {
    Engine create (ResultHandler updateHandler, ExceptionHandler updateExceptionHandler, ExceptionHandler defaultExceptionHandler);

    TdApi.Object execute (TdApi.Function<?> query);
  }

  public static final String DEFAULT_PROVIDER = "me.jagajaga.suslik.core.SusProvider";

  private static volatile Provider provider;

  public static void setProvider (Provider p) {
    provider = p;
  }

  private static Provider provider () {
    Provider p = provider;
    if (p == null) {
      synchronized (Client.class) {
        p = provider;
        if (p == null) {
          try {
            p = (Provider) Class.forName(DEFAULT_PROVIDER).getDeclaredConstructor().newInstance();
          } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("No TdApi provider: " + DEFAULT_PROVIDER, e);
          }
          provider = p;
        }
      }
    }
    return p;
  }

  private final Engine engine;

  private Client (Engine engine) {
    this.engine = engine;
  }

  public void send (TdApi.Function<?> query, ResultHandler resultHandler, ExceptionHandler exceptionHandler) {
    engine.send(query, resultHandler, exceptionHandler);
  }

  public void send (TdApi.Function<?> query, ResultHandler resultHandler) {
    send(query, resultHandler, null);
  }

  @SuppressWarnings("unchecked")
  public static <T extends TdApi.Object> T execute (TdApi.Function<T> query) throws ExecutionException {
    TdApi.Object object = provider().execute(query);
    if (object instanceof TdApi.Error) {
      throw new ExecutionException((TdApi.Error) object);
    }
    return (T) object;
  }

  public static Client create (ResultHandler updateHandler, ExceptionHandler updateExceptionHandler, ExceptionHandler defaultExceptionHandler) {
    return new Client(provider().create(updateHandler, updateExceptionHandler, defaultExceptionHandler));
  }

  public static void setLogMessageHandler (int maxVerbosityLevel, LogMessageHandler logMessageHandler) {
    // No native log stream.
  }

  /** Engine behind this client, for calls that have no TdApi equivalent. */
  public Engine engine () {
    return engine;
  }
}
