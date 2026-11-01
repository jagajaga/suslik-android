/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.net.URLDecoder;
import java.net.URLEncoder;

/**
 * Suslik's deep links, one scheme for notifications, share targets and in-app links:
 * <pre>
 *   suslik://chats                          the chat list
 *   suslik://chat/&lt;chatId&gt;[?message=&lt;id&gt;]   a chat, scrolled to (and highlighting) a message
 *   suslik://meeting/&lt;recordingId&gt;           a recording's page in Meetings
 *   suslik://person/&lt;personId&gt;               a person's page
 *   suslik://note/&lt;vault path&gt;               a note (path percent-encoded, '/' kept)
 *   suslik://inbox[/&lt;id&gt;]                     the inbox, or one notification in it
 *   suslik://settings[/&lt;page&gt;]                 Settings, or one of its pages
 * </pre>
 * Message ids are the gateway's (per chat, from 1), not TdApi ids.
 */
public final class SusLink {
  public static final String SCHEME = "suslik";

  public enum Kind { CHATS, CHAT, MEETING, PERSON, NOTE, INBOX, SETTINGS }

  public final Kind kind;
  /** CHAT: the chat; 0 otherwise. */
  public final long chatId;
  /** CHAT: the gateway message id to show, 0 for none (the first unread / the end). */
  public final long messageId;
  /** MEETING/PERSON/INBOX: the id; NOTE: the vault path; null otherwise (and for the inbox list). */
  public final String id;

  private SusLink (Kind kind, long chatId, long messageId, String id) {
    this.kind = kind;
    this.chatId = chatId;
    this.messageId = messageId;
    this.id = id;
  }

  public static SusLink settings (String page) { return new SusLink(Kind.SETTINGS, 0, 0, page); }
  public static SusLink chats () { return new SusLink(Kind.CHATS, 0, 0, null); }
  public static SusLink chat (long chatId, long messageId) { return new SusLink(Kind.CHAT, chatId, Math.max(0, messageId), null); }
  public static SusLink meeting (String id) { return new SusLink(Kind.MEETING, 0, 0, id); }
  public static SusLink person (String id) { return new SusLink(Kind.PERSON, 0, 0, id); }
  public static SusLink note (String path) { return new SusLink(Kind.NOTE, 0, 0, path); }
  public static SusLink inbox (String id) { return new SusLink(Kind.INBOX, 0, 0, id); }

  private static String enc (String s, boolean keepSlash) {
    String e;
    try {
      e = URLEncoder.encode(s, "UTF-8").replace("+", "%20"); // the Charset overloads need Android 13
    } catch (java.io.UnsupportedEncodingException x) {
      throw new IllegalStateException(x);
    }
    return keepSlash ? e.replace("%2F", "/") : e;
  }

  private static String dec (String s) {
    try {
      return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
    } catch (IllegalArgumentException | java.io.UnsupportedEncodingException e) {
      return null;
    }
  }

  public String toUri () {
    switch (kind) {
      case CHATS: return SCHEME + "://chats";
      case CHAT: return SCHEME + "://chat/" + chatId + (messageId > 0 ? "?message=" + messageId : "");
      case MEETING: return SCHEME + "://meeting/" + enc(id, false);
      case PERSON: return SCHEME + "://person/" + enc(id, false);
      case NOTE: return SCHEME + "://note/" + enc(id, true);
      case INBOX: return SCHEME + "://inbox" + (id != null && !id.isEmpty() ? "/" + enc(id, false) : "");
      case SETTINGS: return SCHEME + "://settings" + (id != null && !id.isEmpty() ? "/" + enc(id, false) : "");
      default: throw new IllegalStateException();
    }
  }

  @Override
  public String toString () {
    return toUri();
  }

  private static long parseLong (String s) {
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  /** Parses a suslik:// link; null for anything else or anything malformed. */
  public static SusLink parse (String uri) {
    if (uri == null) return null;
    String prefix = SCHEME + "://";
    if (!uri.regionMatches(true, 0, prefix, 0, prefix.length())) return null;
    String rest = uri.substring(prefix.length());
    String query = "";
    int q = rest.indexOf('?');
    if (q >= 0) {
      query = rest.substring(q + 1);
      rest = rest.substring(0, q);
    }
    int hash = rest.indexOf('#');
    if (hash >= 0) rest = rest.substring(0, hash);
    while (rest.endsWith("/")) rest = rest.substring(0, rest.length() - 1);
    int slash = rest.indexOf('/');
    String host = (slash >= 0 ? rest.substring(0, slash) : rest).toLowerCase(java.util.Locale.ROOT);
    String path = slash >= 0 ? rest.substring(slash + 1) : "";
    switch (host) {
      case "chats":
        return path.isEmpty() ? chats() : null;
      case "chat": {
        long chatId = parseLong(path);
        if (chatId <= 0) return null;
        long message = 0;
        for (String kv : query.split("&")) {
          if (kv.startsWith("message=")) {
            message = parseLong(kv.substring("message=".length()));
            if (message < 0) return null;
          }
        }
        return chat(chatId, message);
      }
      case "meeting":
      case "person": {
        if (path.isEmpty() || path.contains("/")) return null;
        String id = dec(path);
        if (id == null || id.isEmpty()) return null;
        return "meeting".equals(host) ? meeting(id) : person(id);
      }
      case "note": {
        String p = dec(path);
        if (p == null || p.isEmpty() || p.startsWith("/") || p.contains("\\") || ("/" + p + "/").contains("/../")) return null;
        return note(p);
      }
      case "settings": {
        if (path.isEmpty()) return settings(null);
        if (path.contains("/")) return null;
        String page = dec(path);
        return page == null || page.isEmpty() ? null : settings(page);
      }
      case "inbox": {
        if (path.isEmpty()) return inbox(null);
        if (path.contains("/")) return null;
        String id = dec(path);
        return id == null || id.isEmpty() ? null : inbox(id);
      }
      default:
        return null;
    }
  }

  @Override
  public boolean equals (Object o) {
    if (!(o instanceof SusLink)) return false;
    SusLink l = (SusLink) o;
    return kind == l.kind && chatId == l.chatId && messageId == l.messageId && java.util.Objects.equals(id, l.id);
  }

  @Override
  public int hashCode () {
    return java.util.Objects.hash(kind, chatId, messageId, id);
  }
}
