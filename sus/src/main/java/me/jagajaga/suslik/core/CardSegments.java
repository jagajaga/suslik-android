package me.jagajaga.suslik.core;

/** The widths of a card's few short options drawn as connected buttons: the picked one is a bit wider than the others. */
public final class CardSegments {
  private CardSegments () { }

  /** How much wider the picked button is, as a part of a button's width. */
  public static final float PICKED_WIDER = .2f;

  /** Left and right of each of {@code count} buttons between {@code left} and {@code right}; {@code picked}: -1 for none. */
  public static float[] edges (int count, int picked, float left, float right, float gap) {
    boolean any = picked >= 0 && picked < count;
    float unit = (right - left - gap * (count - 1)) / (count + (any ? PICKED_WIDER : 0f));
    float[] out = new float[count * 2];
    float x = left;
    for (int i = 0; i < count; i++) {
      out[i * 2] = x;
      x += any && i == picked ? unit * (1f + PICKED_WIDER) : unit;
      out[i * 2 + 1] = x;
      x += gap;
    }
    return out;
  }
}
