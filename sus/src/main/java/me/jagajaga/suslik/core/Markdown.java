/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts the Markdown the bot writes (CommonMark-ish, as LLMs produce it) into TdApi text with
 * entities: headings, bold, italic, strikethrough, inline code, fenced code blocks, links,
 * block quotes, bullet lists and pipe tables (shown monospaced). Offsets are UTF-16 code units,
 * which is what Java string indices already are.
 */
public final class Markdown {
  private Markdown () { }

  public static TdApi.FormattedText parse (String source) {
    if (source == null) {
      source = "";
    }
    StringBuilder out = new StringBuilder(source.length());
    List<TdApi.TextEntity> entities = new ArrayList<>();
    String[] lines = source.replace("\r\n", "\n").split("\n", -1);
    int i = 0;
    while (i < lines.length) {
      String line = lines[i];
      String trimmed = line.trim();
      if (trimmed.startsWith("```")) {
        String language = trimmed.substring(3).trim();
        StringBuilder code = new StringBuilder();
        i++;
        while (i < lines.length && !lines[i].trim().startsWith("```")) {
          if (code.length() > 0) code.append('\n');
          code.append(lines[i]);
          i++;
        }
        i++; // closing fence (or end)
        appendBlock(out, entities, code.toString(), language.isEmpty() ? new TdApi.TextEntityTypePre() : new TdApi.TextEntityTypePreCode(language));
        continue;
      }
      if (isTableLine(trimmed)) {
        StringBuilder table = new StringBuilder();
        while (i < lines.length && isTableLine(lines[i].trim())) {
          String row = lines[i].trim();
          if (!row.replaceAll("[|:\\-\\s]", "").isEmpty()) { // skip |---|---| separators
            if (table.length() > 0) table.append('\n');
            table.append(row);
          }
          i++;
        }
        appendBlock(out, entities, table.toString(), new TdApi.TextEntityTypePre());
        continue;
      }
      if (trimmed.startsWith(">")) {
        newLine(out);
        int start = out.length();
        boolean first = true;
        while (i < lines.length && lines[i].trim().startsWith(">")) {
          String q = lines[i].trim().substring(1);
          if (q.startsWith(" ")) q = q.substring(1);
          if (!first) out.append('\n');
          inline(q, out, entities);
          first = false;
          i++;
        }
        if (out.length() > start) {
          entities.add(new TdApi.TextEntity(start, out.length() - start, new TdApi.TextEntityTypeBlockQuote()));
        }
        continue;
      }
      newLine(out);
      int hashes = headingLevel(trimmed);
      if (hashes > 0) {
        int start = out.length();
        inline(trimmed.substring(hashes).trim(), out, entities);
        if (out.length() > start) {
          entities.add(new TdApi.TextEntity(start, out.length() - start, new TdApi.TextEntityTypeBold()));
        }
      } else if (isRule(trimmed)) {
        out.append("———");
      } else {
        int indent = 0;
        while (indent < line.length() && line.charAt(indent) == ' ') indent++;
        String rest = line.substring(indent);
        if ((rest.startsWith("- ") || rest.startsWith("* ") || rest.startsWith("+ ")) && rest.length() > 2) {
          for (int k = 0; k < indent / 2; k++) out.append("  ");
          out.append("• ");
          inline(rest.substring(2), out, entities);
        } else {
          inline(line, out, entities);
        }
      }
      i++;
    }
    String text = out.toString();
    // Strip leading/trailing blank lines, shifting entities accordingly.
    int lead = 0;
    while (lead < text.length() && text.charAt(lead) == '\n') lead++;
    int end = text.length();
    while (end > lead && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == ' ')) end--;
    text = text.substring(lead, end);
    List<TdApi.TextEntity> fixed = new ArrayList<>();
    for (TdApi.TextEntity e : entities) {
      int s = Math.max(0, e.offset - lead);
      int eEnd = Math.min(text.length(), e.offset + e.length - lead);
      if (eEnd > s) {
        fixed.add(new TdApi.TextEntity(s, eEnd - s, e.type));
      }
    }
    addBareLinks(text, fixed);
    fixed.sort((a, b) -> a.offset != b.offset ? Integer.compare(a.offset, b.offset) : Integer.compare(b.length, a.length));
    return new TdApi.FormattedText(text, fixed.toArray(new TdApi.TextEntity[0]));
  }

  private static boolean isTableLine (String trimmed) {
    return trimmed.length() > 1 && trimmed.startsWith("|") && trimmed.indexOf('|', 1) > 0;
  }

  private static boolean isRule (String trimmed) {
    return trimmed.length() >= 3 && (trimmed.matches("-{3,}") || trimmed.matches("\\*{3,}") || trimmed.matches("_{3,}"));
  }

  private static int headingLevel (String trimmed) {
    int n = 0;
    while (n < trimmed.length() && n < 6 && trimmed.charAt(n) == '#') n++;
    return n > 0 && n < trimmed.length() && trimmed.charAt(n) == ' ' ? n : 0;
  }

  private static void newLine (StringBuilder out) {
    if (out.length() > 0) {
      out.append('\n');
    }
  }

  private static void appendBlock (StringBuilder out, List<TdApi.TextEntity> entities, String body, TdApi.TextEntityType type) {
    newLine(out);
    int start = out.length();
    out.append(body.isEmpty() ? " " : body);
    entities.add(new TdApi.TextEntity(start, out.length() - start, type));
  }

  private static void addBareLinks (String text, List<TdApi.TextEntity> entities) {
    for (TdApi.TextEntity link : SyncFunctions.findEntities(text)) {
      boolean covered = false;
      for (TdApi.TextEntity e : entities) {
        boolean blocking = e.type instanceof TdApi.TextEntityTypeCode || e.type instanceof TdApi.TextEntityTypePre
          || e.type instanceof TdApi.TextEntityTypePreCode || e.type instanceof TdApi.TextEntityTypeTextUrl;
        if (blocking && link.offset < e.offset + e.length && e.offset < link.offset + link.length) {
          covered = true;
          break;
        }
      }
      if (!covered) {
        entities.add(link);
      }
    }
  }

  /** Inline spans of one line. */
  static void inline (String s, StringBuilder out, List<TdApi.TextEntity> entities) {
    int i = 0;
    int n = s.length();
    while (i < n) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < n && isPunct(s.charAt(i + 1))) {
        out.append(s.charAt(i + 1));
        i += 2;
        continue;
      }
      if (c == '`') {
        int close = s.indexOf('`', i + 1);
        if (close > i + 1) {
          int start = out.length();
          out.append(s, i + 1, close);
          entities.add(new TdApi.TextEntity(start, close - i - 1, new TdApi.TextEntityTypeCode()));
          i = close + 1;
          continue;
        }
      }
      if ((c == '*' || c == '_') && i + 1 < n && s.charAt(i + 1) == c) {
        String marker = s.substring(i, i + 2);
        int close = findClose(s, marker, i + 2);
        if (close > i + 2 && (c == '*' || leftBoundary(s, i))) {
          span(s.substring(i + 2, close), out, entities, new TdApi.TextEntityTypeBold());
          i = close + 2;
          continue;
        }
      }
      if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
        int close = findClose(s, "~~", i + 2);
        if (close > i + 2) {
          span(s.substring(i + 2, close), out, entities, new TdApi.TextEntityTypeStrikethrough());
          i = close + 2;
          continue;
        }
      }
      if ((c == '*' || c == '_') && i + 1 < n && s.charAt(i + 1) != ' ' && s.charAt(i + 1) != c && (c == '*' || leftBoundary(s, i))) {
        int close = findClose(s, String.valueOf(c), i + 1);
        if (close > i + 1 && s.charAt(close - 1) != ' ' && (c == '*' || rightBoundary(s, close + 1))) {
          span(s.substring(i + 1, close), out, entities, new TdApi.TextEntityTypeItalic());
          i = close + 1;
          continue;
        }
      }
      if (c == '[') {
        int closeText = s.indexOf("](", i + 1);
        if (closeText > i) {
          int closeUrl = s.indexOf(')', closeText + 2);
          if (closeUrl > closeText + 2) {
            String url = s.substring(closeText + 2, closeUrl).trim();
            if (!url.contains(" ")) {
              span(s.substring(i + 1, closeText), out, entities, new TdApi.TextEntityTypeTextUrl(url));
              i = closeUrl + 1;
              continue;
            }
          }
        }
      }
      out.append(c);
      i++;
    }
  }

  private static void span (String inner, StringBuilder out, List<TdApi.TextEntity> entities, TdApi.TextEntityType type) {
    int start = out.length();
    inline(inner, out, entities);
    if (out.length() > start) {
      entities.add(new TdApi.TextEntity(start, out.length() - start, type));
    }
  }

  private static int findClose (String s, String marker, int from) {
    int idx = s.indexOf(marker, from);
    while (idx >= 0) {
      if (marker.length() == 1) {
        char m = marker.charAt(0);
        boolean doubled = (idx + 1 < s.length() && s.charAt(idx + 1) == m) || (idx > 0 && s.charAt(idx - 1) == m && idx - 1 >= from);
        if (!doubled) {
          return idx;
        }
        idx = s.indexOf(marker, idx + 2);
        continue;
      }
      return idx;
    }
    return -1;
  }

  private static boolean leftBoundary (String s, int i) {
    return i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1));
  }

  private static boolean rightBoundary (String s, int i) {
    return i >= s.length() || !Character.isLetterOrDigit(s.charAt(i));
  }

  private static boolean isPunct (char c) {
    return "\\`*_{}[]()#+-.!|~>".indexOf(c) >= 0;
  }
}
