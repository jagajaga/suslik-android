/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Where an inline chip of reading text goes when it meets the end of a line (Telegram X's {@code Text} lays the chips
 * out; this is its arithmetic, pure Java). Two kinds of chip are drawn as a pill in a bot's text: inline code, and
 * source links ({@code suslik://note|meeting|inbox|person|workspace|chat/...}), whose pill starts with a coloured disc.
 *
 * <ul>
 *   <li>A chip is never split while it fits a line: it moves whole, with the text glued to its end (the "." of
 *   "see [Note]."), to the next line.</li>
 *   <li>Only a chip wider than a whole line breaks. Its disc is on its first part only, so the parts it wrapped onto
 *   start at the line's left edge with a pill's padding, not a disc's room. A disc's room there was an empty
 *   icon-wide gap before the wrapped words (owner, 2026-11-25).</li>
 * </ul>
 * Widths are in pixels.
 */
// feature: chat.sources
public final class ChipWrap {
  private ChipWrap () { }

  /**
   * Room left of a chip part's text: {@code sourceRoom} (the disc and its gaps) on a source chip's first part,
   * {@code chipRoom} (the pill's padding) on any other part.
   */
  public static int leftRoom (boolean source, boolean firstPart, int chipRoom, int sourceRoom) {
    return source && firstPart ? sourceRoom : chipRoom;
  }

  /**
   * Whether a chip about to start at {@code x} goes to the next line instead: the chip ({@code width}: its rooms, its
   * text and the text glued to it) does not fit the rest of this line, and it fits a whole line (so something is
   * already on this one: a chip at a line's start never moves). A chip wider than a line stays and breaks: moving it
   * would only leave this line short.
   */
  public static boolean breakBefore (float x, float width, float lineWidth) {
    return x + width > lineWidth && width <= lineWidth;
  }

  /**
   * End of the text glued to a chip that ends at {@code end}: up to the next whitespace (punctuation, a suffix), which
   * the line breaker would not part from the chip anyway.
   */
  public static int gluedEnd (CharSequence text, int end) {
    int i = Math.max(0, end);
    while (i < text.length() && !Character.isWhitespace(text.charAt(i))) {
      i++;
    }
    return i;
  }
}
