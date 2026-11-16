/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The assistant's "💾 Learned: updated `community-people-scouting` (…). Say "undo" …" notices (OpenClaw's skill
 * workshop). The owner taps a skill's name to see it and what the change did (owner, 2026-11-15: "I want to be able to
 * click and see it"): each named skill becomes a suslik://skill/&lt;name&gt;?at=&lt;the notice's time&gt; link.
 */
// feature: chat.skill_notices
public final class SkillNotice {
  private SkillNotice () { }

  public static final String PREFIX = "💾 Learned:";
  private static final Pattern NAMED = Pattern.compile("\\b(created|updated|archived|restored) `([a-z0-9][a-z0-9._-]{0,99})`");

  /** The notice's markdown with its skill names as links; any other text as it is. {@code dateSec}: when it was posted. */
  public static String linkify (String text, long dateSec) {
    if (text == null || !text.startsWith(PREFIX)) return text;
    Matcher m = NAMED.matcher(text);
    StringBuilder out = new StringBuilder(text.length() + 64);
    int last = 0;
    while (m.find()) {
      String name = m.group(2);
      out.append(text, last, m.start()).append(m.group(1)).append(" [").append(name).append("](")
        .append(SusLink.skill(name, dateSec > 0 ? dateSec * 1000L : 0).toUri()).append(')');
      last = m.end();
    }
    return last == 0 ? text : out.append(text, last, text.length()).toString();
  }
}
