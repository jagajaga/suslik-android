package me.jagajaga.suslik.core;

/**
 * One-tap asks on the live screen (owner, 2026-11-24, after Fireflies' "Live Assist"): each sends a predefined ask
 * over the live socket (`live.ask` with `action`; gateway docs/API.md "Live meeting assistant"), and its answer streams
 * into the usual answer card. The gateway writes the prompt and, for {@link #CATCHUP}, cuts the last minute out of the
 * transcript by its timestamps; the phone only names the action and the card's label in its own language.
 */
// feature: live.quick
public enum LiveQuick {
  QUESTIONS("questions", "Suggest questions", "Подсказать вопросы", "Suggest questions", "Что спросить", null, null),
  CATCHUP("catchup", "Catch up (last 1 min)", "Что я пропустил (последняя минута)", "Catch up", "Что я пропустил", "1 min", "1 мин"),
  SUMMARY("summary", "Summarize so far", "Итоги на сейчас", "Summarize so far", "Итоги на сейчас", null, null),
  ACTIONS("actions", "Action items", "Задачи", "Action items", "Задачи", null, null);

  /** The `action` the gateway knows. */
  public final String wire;
  private final String en, ru, chipEn, chipRu, hintEn, hintRu;

  LiveQuick (String wire, String en, String ru, String chipEn, String chipRu, String hintEn, String hintRu) {
    this.wire = wire;
    this.en = en;
    this.ru = ru;
    this.chipEn = chipEn;
    this.chipRu = chipRu;
    this.hintEn = hintEn;
    this.hintRu = hintRu;
  }

  /** The answer card's title, also sent as the ask's `question` (what his other devices show). */
  public String label (boolean ru) { return ru ? this.ru : en; }

  /** The chip's text (shorter where the card's title would not fit on a chip). */
  public String chip (boolean ru) { return ru ? chipRu : chipEn; }

  /** A quieter word after the chip's text ("1 min" after "Catch up"), or null. */
  public String chipHint (boolean ru) { return ru ? hintRu : hintEn; }

  /** The action named on the wire, or null for anything else (an older or newer gateway's word). */
  public static LiveQuick of (String wire) {
    if (wire == null) return null;
    for (LiveQuick q : values()) if (q.wire.equals(wire)) return q;
    return null;
  }
}
