package me.jagajaga.suslik.core;

/**
 * One-tap asks on the live screen (owner, 2026-11-24, after Fireflies' "Live Assist"): each sends a predefined ask
 * over the live socket (`live.ask` with `action`; gateway docs/API.md "Live meeting assistant"), and its answer streams
 * into the usual answer card. The gateway writes the prompt and, for {@link #CATCHUP}, cuts the last minute out of the
 * transcript by its timestamps; the phone only names the action and the card's label.
 */
// feature: live.quick
public enum LiveQuick {
  QUESTIONS("questions", "Suggest questions", "Suggest questions", null),
  CATCHUP("catchup", "Catch up (last 1 min)", "Catch up", "1 min"),
  SUMMARY("summary", "Summarize so far", "Summarize so far", null),
  ACTIONS("actions", "Action items", "Action items", null);

  /** The `action` the gateway knows. */
  public final String wire;
  private final String label, chip, hint;

  LiveQuick (String wire, String label, String chip, String hint) {
    this.wire = wire;
    this.label = label;
    this.chip = chip;
    this.hint = hint;
  }

  /** The answer card's title, also sent as the ask's `question` (what his other devices show). */
  public String label () { return label; }

  /** The chip's text (shorter where the card's title would not fit on a chip). */
  public String chip () { return chip; }

  /** A quieter word after the chip's text ("1 min" after "Catch up"), or null. */
  public String chipHint () { return hint; }

  /** The action named on the wire, or null for anything else (an older or newer gateway's word). */
  public static LiveQuick of (String wire) {
    if (wire == null) return null;
    for (LiveQuick q : values()) if (q.wire.equals(wire)) return q;
    return null;
  }
}
