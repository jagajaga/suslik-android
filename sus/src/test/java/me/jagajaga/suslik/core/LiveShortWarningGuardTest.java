package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the live meeting says about meetings with very few written words: they may not be saved. Read from the
 * sources (run from sus/, as CI does): each text in its own branch and the replaced promises gone. Also the Stop
 * labels and calls on the screen and the notification, and the phase conditions listed here, as they were. Texts that
 * stay, such as the Stop buttons, can still sound like a promise. The mutants cover the changed texts and today's
 * listening text, not every check. It does not prove that a text fits: only pictures do.
 */
public class LiveShortWarningGuardTest {
  static final String WARNING = "If very few words are written down, they may not be saved.";
  static final String START = "When you stop, Suslik tries to make a Meetings entry with the summary, decisions and action items if enough was written down. ";
  static final String SAVING = "Suslik is finishing this meeting. If enough was written down, it tries to make a Meetings entry. ";
  static final String OFFLINE = "No connection to your server right now. Suslik will try to send what was written down when the server answers. If enough was written down, it then tries to make a Meetings entry. ";
  static final String DISCARDED = "No new meeting was made. ";
  static final String EARLIER = " If this meeting was interrupted, check Meetings for an earlier part.";
  static final String CONFIRM = "Your Mac is listening to a call. Starting here ends that one.";
  static final String CONFIRM_WARNING = " If very few words were written down there, they may not be saved.";
  static final String LISTENING = "Tell the others you are transcribing. Only text is kept.";
  static final String TITLE = "Finishing meeting…";
  static final String CHECK = "Open Suslik to check if it was saved";
  static final String ROW = "live.saving -> \"Finishing…\"";

  static final String OLD_SAVING = "Saving the meeting: the summary, decisions and action items are being written…";
  static final String OLD_OFFLINE = "Every word is kept on this phone and goes to the server as soon as it answers; the meeting is made then.";
  static final String OLD_TITLE = "Saving the meeting…";
  static final String OLD_TEXT = "Summary, decisions and action items are being written";
  static final String OFFLINE_TEXT = "Kept on this phone until the server is back";

  /** The three files. */
  static class Src {
    final String screen, service, meetings;

    Src (String screen, String service, String meetings) {
      this.screen = screen;
      this.service = service;
      this.meetings = meetings;
    }
  }

  static Src src () {
    return new Src(LiveNoAudioGuardTest.read(LiveNoAudioGuardTest.LIVE.resolve("SusLiveController.kt")),
      LiveNoAudioGuardTest.read(LiveNoAudioGuardTest.LIVE.resolve("SusLiveService.kt")),
      LiveNoAudioGuardTest.read(LiveNoAudioGuardTest.SUSLIK.resolve("meetings/SusMeetingsController.kt")));
  }

  static void has (List<String> out, String name, String source, String code) {
    if (!source.contains(code)) out.add(name);
  }

  static void gone (List<String> out, String source, String... old) {
    for (String o : old) if (source.contains(o)) out.add("back: " + o);
  }

  static int count (String source, String s) {
    int n = 0;
    for (int i = source.indexOf(s); i >= 0; i = source.indexOf(s, i + s.length())) n++;
    return n;
  }

  static List<String> problems (Src s) {
    List<String> out = new ArrayList<>();
    // ---- the screen
    has(out, "start note", s.screen,
      "Ask by typing or by holding the mic row. " + START + WARNING + "\")\n      header(\"packs\"");
    has(out, "listening note", s.screen,
      "      if (room.phase() == LiveSession.Phase.OPEN || room.phase() == LiveSession.Phase.CONNECTING || (room.phase() == LiveSession.Phase.IDLE && SusLive.listening)) {\n"
        + "        note(\"consent\", consent() + \" " + WARNING + "\" + gaps())\n");
    has(out, "consent text", s.screen,
      "private fun consent() = \"Tell the others that you are transcribing this meeting. Only the words are kept: no sound is recorded or sent.\"");
    has(out, "saving, connected", s.screen,
      "        LiveSession.Phase.SAVING -> {\n"
        + "          if (room.connected()) multi(\"status\", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, \"Stopped\",\n"
        + "            \"" + SAVING + WARNING + "\")\n");
    has(out, "saving, offline", s.screen,
      "          else multi(\"status\", R.id.btn_suslikLiveSaving, R.drawable.baseline_sync_24, \"Saving… (kept on this phone until the server is back)\",\n"
        + "            \"" + OFFLINE + WARNING + "\")\n"
        + "        }\n"
        + "        LiveSession.Phase.FAILED -> if (room.serverHasAll()) {\n");
    has(out, "discarded", s.screen,
      "        LiveSession.Phase.DISCARDED, LiveSession.Phase.CLOSED -> {\n"
        + "          val why = when {\n"
        + "            st == LiveSession.Phase.DISCARDED -> \"" + DISCARDED + WARNING + EARLIER + "\"\n"
        + "            room.error() == \"owner only\" -> \"Only the owner's account can use the live assistant.\"\n"
        + "            room.error() == \"not set up\" -> \"Your server has no live assistant yet.\"\n"
        + "            else -> \"The meeting could not be saved\" + (room.error()?.takeIf { !me.jagajaga.suslik.core.PlainReason.isRaw(it) }?.let { \": $it\" } ?: \".\")\n"
        + "          }\n"
        + "          multi(\"status\", R.id.btn_suslikLiveProblem, R.drawable.baseline_error_24, \"Not saved\", why, TONE_RED)\n");
    has(out, "Mac confirm", s.screen,
      "      SusLive.macLive -> confirm(\"" + CONFIRM + CONFIRM_WARNING + "\", \"Start here\", R.drawable.baseline_mic_24) { go() }\n");
    has(out, "screen's Stop", s.screen,
      "action(\"stop\", R.id.btn_suslikLiveStop, R.drawable.baseline_stop_24, \"Stop and save the meeting\", red = true)");
    has(out, "screen's Stop call", s.screen, "R.id.btn_suslikLiveStop -> SusLive.stop(ctx)\n");
    // The phase conditions not in the blocks above.
    has(out, "phase condition", s.screen, "LiveSession.Phase.SAVED -> {\n");
    has(out, "phase condition", s.screen, "if (ph == LiveSession.Phase.OPEN) {\n");
    has(out, "phase condition", s.screen, "} else if (ph == LiveSession.Phase.SAVED) {\n");
    has(out, "phase condition", s.screen, "if (ph == LiveSession.Phase.OPEN) note(\"consent\"");
    has(out, "phase condition", s.screen, "if (s.phase() == LiveSession.Phase.OPEN || s.phase() == LiveSession.Phase.CONNECTING) {\n");
    // "Your Mac" follows the server's saving state and keeps its text; no other row has it.
    has(out, "Your Mac's row", s.screen, "if (ph == LiveSession.Phase.SAVING) \"" + OLD_TITLE + "\" else \"Not saved\")");
    if (count(s.screen, "\"" + OLD_TITLE + "\"") != 1) out.add("\"" + OLD_TITLE + "\" outside Your Mac's row");
    gone(out, s.screen, OLD_SAVING, OLD_OFFLINE, "Stop makes a Meetings entry", "Almost nothing was said", "No meeting was made",
      "Starting here ends and saves that one.");
    // ---- the notification
    has(out, "notification, offline saving", s.service,
      "    if (SusLive.saving && SusLive.reconnecting) {\n"
        + "      b.setContentTitle(\"Saving…\")\n"
        + "        .setContentText(\"" + OFFLINE_TEXT + "\")\n"
        + "    } else if (SusLive.saving) {\n");
    has(out, "notification, saving title", s.service,
      "    } else if (SusLive.saving) {\n      b.setContentTitle(\"" + TITLE + "\")\n");
    has(out, "notification, saving text", s.service,
      "        .setContentText(\"" + CHECK + "\")\n    } else {\n");
    has(out, "notification, listening", s.service,
      "    } else {\n"
        + "      b.setContentTitle(if (SusLive.reconnecting) \"Listening · reconnecting…\" else \"Listening to the meeting\")\n"
        + "        .setContentText(if (SusLive.reconnecting) \"No connection to your server: the words are kept on this phone meanwhile.\"\n"
        + "          else \"" + LISTENING + "\")\n"
        + "        .setUsesChronometer(true)\n");
    has(out, "notification's Stop", s.service,
      "        .addAction(Notification.Action.Builder(null, \"Stop and save\",\n"
        + "          PendingIntent.getService(this, 1, Intent(this, SusLiveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)).build())\n");
    has(out, "notification's Stop call", s.service,
      "    if (intent?.action == ACTION_STOP) {\n"
        + "      Log.i(\"Suslik\", \"live: Stop from the notification\")\n"
        + "      SusLive.stop(this)\n");
    if (s.service.contains("setStyle(")) out.add("notification style");
    gone(out, s.service, OLD_TITLE, OLD_TEXT, "Finishing the meeting…");
    // ---- Meetings
    has(out, "Meetings row", s.meetings,
      "        row.setSubtitle(when {\n          " + ROW + "\n          mac -> \"Follow it and ask from this phone\"\n");
    gone(out, s.meetings, OLD_TITLE);
    return out;
  }

  @Test
  public void eachTextIsInItsBranchAndTheOldPromisesAreGone () {
    assertEquals(Collections.emptyList(), problems(src()));
  }

  /** [from] (once in its file) replaced by [to] must be found as [problem], on sources with no other problem. */
  static void caught (String problem, char file, String from, String to) {
    Src s = src();
    assertEquals("the sources themselves", Collections.emptyList(), problems(s));
    String in = file == 'c' ? s.screen : file == 's' ? s.service : s.meetings;
    assertEquals("once: " + from, 1, count(in, from));
    String changed = in.replace(from, to);
    assertNotEquals(in, changed);
    List<String> found = problems(new Src(file == 'c' ? changed : s.screen, file == 's' ? changed : s.service, file == 'm' ? changed : s.meetings));
    assertTrue("not caught as \"" + problem + "\": " + found, found.contains(problem));
  }

  @Test
  public void mutantListeningTextChanged () {
    caught("notification, listening", 's', LISTENING, "Tell the others you are transcribing. Suslik keeps no sound.");
    caught("notification, listening", 's', LISTENING, "Tell the others you are transcribing.");
  }

  @Test
  public void mutantEachOldSavingTextBack () {
    caught("back: " + OLD_SAVING, 'c', SAVING + WARNING, OLD_SAVING); // :106
    caught("back: " + OLD_OFFLINE, 'c', OFFLINE + WARNING, "No connection to your server right now. " + OLD_OFFLINE); // :108
    caught("back: " + OLD_TITLE, 's', TITLE, OLD_TITLE); // :99
    caught("back: " + OLD_TEXT, 's', CHECK, OLD_TEXT); // :100
    caught("back: " + OLD_TITLE, 'm', ROW, "live.saving -> \"" + OLD_TITLE + "\""); // :123
  }

  @Test
  public void mutantSection3TitleBack () {
    caught("back: Finishing the meeting…", 's', TITLE, "Finishing the meeting…");
  }

  @Test
  public void mutantCheckTextMovedToOfflineSaving () {
    String offline = "        .setContentText(\"" + OFFLINE_TEXT + "\")\n    } else if (SusLive.saving) {\n      b.setContentTitle(\"" + TITLE
      + "\")\n        .setContentText(\"" + CHECK + "\")\n";
    String moved = offline.replace(CHECK, "").replace(OFFLINE_TEXT, CHECK);
    caught("notification, offline saving", 's', offline, moved);
    caught("notification, saving text", 's', offline, moved);
  }

  @Test
  public void mutantWarningMissingFromEachPlace () {
    caught("start note", 'c', START + WARNING, START.trim());
    caught("listening note", 'c', "consent() + \" " + WARNING + "\" + gaps()", "consent() + gaps()");
    caught("saving, connected", 'c', SAVING + WARNING, SAVING.trim());
    caught("saving, offline", 'c', OFFLINE + WARNING, OFFLINE.trim());
    caught("discarded", 'c', DISCARDED + WARNING + EARLIER, DISCARDED.trim() + EARLIER);
    caught("Mac confirm", 'c', CONFIRM + CONFIRM_WARNING, CONFIRM);
  }

  @Test
  public void mutantNoMeetingWasMadeBack () {
    caught("back: No meeting was made", 'c', DISCARDED, "No meeting was made. ");
  }
}
