/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

/**
 * Read aloud under a bot answer: what a tap does, and which voice speaks. One answer at a time: starting another stops
 * the one playing. ElevenLabs through the gateway first (when chosen); if it fails before any audio — offline, the
 * gateway or its key or quota — the phone's own voice reads it instead and the app says so. A failure once audio was
 * playing just stops. Pure logic; the app supplies the players and redraws [Key]'s row on every change.
 */
public final class ReadAloud {
  public enum Phase { IDLE, LOADING, PLAYING, PAUSED }

  public enum Engine { ELEVEN, PHONE, DEMO }

  /** An answer: its chat and its last message (gateway ids). */
  public static final class Key {
    public final long chatId;
    public final long messageId;

    public Key (long chatId, long messageId) {
      this.chatId = chatId;
      this.messageId = messageId;
    }

    @Override public boolean equals (Object o) {
      return o instanceof Key && ((Key) o).chatId == chatId && ((Key) o).messageId == messageId;
    }

    @Override public int hashCode () {
      return Long.hashCode(chatId) * 31 + Long.hashCode(messageId);
    }

    @Override public String toString () {
      return chatId + "/" + messageId;
    }
  }

  /** What the app must do after a call. */
  public enum Action { NONE, START, PAUSE, RESUME, STOP, STOP_AND_START, FALLBACK }

  private Key key;
  private Phase phase = Phase.IDLE;
  private Engine engine = Engine.ELEVEN;
  private boolean heardAudio;
  private float progress;

  public Key key () { return key; }
  public Phase phase () { return phase; }
  public Engine engine () { return engine; }
  /** 0..1 of the answer played; 0 while unknown. */
  public float progress () { return progress; }

  public Phase phaseOf (Key k) {
    return k != null && k.equals(key) ? phase : Phase.IDLE;
  }

  /**
   * A tap on [k]'s read button. [preferred]: the voice in Settings; [online]: whether the phone has a network now
   * (offline goes straight to the phone voice).
   */
  public Action tap (Key k, Engine preferred, boolean online) {
    if (k.equals(key)) {
      switch (phase) {
        case PLAYING: phase = Phase.PAUSED; return Action.PAUSE;
        case PAUSED: phase = Phase.PLAYING; return Action.RESUME;
        case LOADING: reset(); return Action.STOP; // a second tap before any sound: never mind
        default: break;
      }
    }
    boolean other = key != null && phase != Phase.IDLE;
    key = k;
    engine = preferred == Engine.ELEVEN && !online ? Engine.PHONE : preferred;
    phase = Phase.LOADING;
    heardAudio = false;
    progress = 0;
    return other ? Action.STOP_AND_START : Action.START;
  }

  /** A long press: stop [k] if it is the one reading. */
  public Action stop (Key k) {
    if (k == null || !k.equals(key) || phase == Phase.IDLE) return Action.NONE;
    reset();
    return Action.STOP;
  }

  /** Something else wants the speaker (another player, a call): pause, resumable. */
  public Action interrupted () {
    if (phase != Phase.PLAYING) return Action.NONE;
    phase = Phase.PAUSED;
    return Action.PAUSE;
  }

  /** Sound is coming out for [k]. */
  public void playing (Key k) {
    if (!k.equals(key) || phase == Phase.IDLE) return;
    heardAudio = true;
    // From PAUSED too: a player that resumes by itself (audio focus back after a short interruption).
    phase = Phase.PLAYING;
  }

  public void progress (Key k, float p) {
    if (k.equals(key)) progress = Math.max(0f, Math.min(1f, p));
  }

  /** [k] finished reading. */
  public boolean done (Key k) {
    if (!k.equals(key) || phase == Phase.IDLE) return false;
    reset();
    return true;
  }

  /**
   * [k]'s player failed. Before any audio from ElevenLabs: FALLBACK (start again with the phone voice; the app shows
   * a toast); otherwise STOP. Late errors of a player already replaced are ignored (NONE).
   */
  public Action failed (Key k, Engine from) {
    if (!k.equals(key) || phase == Phase.IDLE || from != engine) return Action.NONE;
    if (engine == Engine.ELEVEN && !heardAudio) {
      engine = Engine.PHONE;
      phase = Phase.LOADING;
      progress = 0;
      return Action.FALLBACK;
    }
    reset();
    return Action.STOP;
  }

  private void reset () {
    phase = Phase.IDLE;
    heardAudio = false;
    progress = 0;
  }

  /** The demo's answer to GET /api/v1/tts/voices: the gateway's voices, as on the server. */
  public static final String DEMO_VOICES =
    "{\"available\":true,\"model\":\"eleven_v4_turbo\",\"format\":\"mp3_44100_64\",\"defaultVoice\":\"EXAVITQu4vr4xnSDxMaL\",\"voices\":[" +
    "{\"id\":\"EXAVITQu4vr4xnSDxMaL\",\"name\":\"Sarah\",\"gender\":\"female\",\"description\":\"Warm, calm, clear\",\"descriptionRu\":\"Тёплый, спокойный, чёткий\"}," +
    "{\"id\":\"Xb7hH8MSUJpSbSDYk0k2\",\"name\":\"Alice\",\"gender\":\"female\",\"description\":\"Confident, British\",\"descriptionRu\":\"Уверенный, британский\"}," +
    "{\"id\":\"pFZP5JQG7iQjIQuC4Bku\",\"name\":\"Lily\",\"gender\":\"female\",\"description\":\"Soft, velvety\",\"descriptionRu\":\"Мягкий, бархатный\"}," +
    "{\"id\":\"nPczCjzI2devNBz1zQrb\",\"name\":\"Brian\",\"gender\":\"male\",\"description\":\"Deep, steady\",\"descriptionRu\":\"Низкий, ровный\"}," +
    "{\"id\":\"onwK4e9ZLuTAKqWW03F9\",\"name\":\"Daniel\",\"gender\":\"male\",\"description\":\"Measured, newsreader\",\"descriptionRu\":\"Размеренный, дикторский\"}]," +
    "\"limits\":{\"perRequest\":5000,\"perDay\":40000},\"usedToday\":3120}";

  /** The gateway's error code (JSON "code") → whether it is worth telling the owner which limit he hit. */
  public static boolean isLimit (String code) {
    return "tts_day_limit".equals(code) || "tts_quota".equals(code);
  }
}
