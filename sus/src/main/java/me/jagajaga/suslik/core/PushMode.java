package me.jagajaga.suslik.core;

/**
 * How replies reach a phone that is not looking at the app. Google push only when the server
 * says it has it (the owner's own install carries the Firebase key; a user's server never does)
 * and this phone has Play services; otherwise the app fetches in the background (contract §9).
 */
// feature: notify.push
public final class PushMode {
  public enum Mode { FCM, BACKGROUND_FETCH }

  private PushMode () { }

  public static Mode choose (boolean serverHasFcm, boolean deviceHasPlayServices) {
    return serverHasFcm && deviceHasPlayServices ? Mode.FCM : Mode.BACKGROUND_FETCH;
  }
}
