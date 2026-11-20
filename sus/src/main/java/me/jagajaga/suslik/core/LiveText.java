package me.jagajaga.suslik.core;

/** Small text pieces of the live meeting screen, shared by the app and the demo (JVM-tested). */
public final class LiveText {
  private LiveText () {}

  /** "mm:ss", or "h:mm:ss" past an hour (the gateway's clock()). */
  public static String clock (double sec) {
    long s = (long) Math.max(0, Math.floor(sec));
    long h = s / 3600, m = (s % 3600) / 60, ss = s % 60;
    return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, ss) : String.format(java.util.Locale.ROOT, "%02d:%02d", m, ss);
  }

  /**
   * Who said a line, as the screen names it: "me" is him, "them" the other side of a call; "room" (in person, one
   * microphone) names nobody, since nobody was told apart.
   */
  public static String speaker (String speaker, boolean ru) {
    if ("me".equals(speaker)) return ru ? "Вы" : "You";
    if ("them".equals(speaker)) return ru ? "Собеседник" : "Them";
    return "";
  }

  /** "03:12 · Them", or just "03:12" for the room. */
  public static String label (double t0, String speaker, boolean ru) {
    String who = speaker(speaker, ru);
    return who.isEmpty() ? clock(t0) : clock(t0) + " · " + who;
  }

  /** The answer without the [mm:ss] citations (the quotes under it show those moments). */
  public static String answerText (String text) {
    if (text == null) return "";
    return text.replaceAll("\\s*\\[\\d{1,2}:\\d{2}(?::\\d{2})?\\]", "").replaceAll(" +([.,;:!?])", "$1").trim();
  }
}
