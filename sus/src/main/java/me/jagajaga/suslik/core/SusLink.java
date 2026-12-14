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
 *   suslik://meeting/&lt;recordingId&gt;[?t=&lt;s&gt;]   a recording's page in Meetings (at &lt;s&gt; seconds: its transcript there)
 *   suslik://chat/new                       a new chat with the bot
 *   suslik://folder/&lt;id&gt; | folder/new        a chat folder's tab, or a new folder
 *   suslik://tidy/&lt;folderId&gt;                  Tidy up for a folder: its groups of similar chats to combine
 *   suslik://files | file/&lt;fileId&gt;           the Files page, or one file
 *   suslik://people[/voices]                 the People list, or its voices to name
 *   suslik://person/&lt;personId&gt;[?tab=&lt;tab&gt;]     a person's page (tab: info, meetings, chats, notes)
 *   suslik://notes                          the Notes page
 *   suslik://skill/&lt;name&gt;[?at=&lt;ms&gt;]           a learned skill and the change a notice posted at &lt;ms&gt; announced
 *   suslik://note/&lt;vault path&gt;               a note (path percent-encoded, '/' kept). Any path but an empty one
 *                                           goes to the gateway as it is: the bot also writes "../../../home/node/
 *                                           .openclaw/workspace/x.md" or "/home/…" for a file in its workspace, and
 *                                           the server, not the app, decides what that is (a workspace document)
 *   suslik://workspace/&lt;path&gt;               a document in the assistant's workspace (path relative to it, encoded as
 *                                           a note's)
 *   suslik://map[/person/&lt;id&gt;|/meeting/&lt;id&gt;]  the meetings map (one person's, or centred on a meeting)
 *   suslik://inbox[/&lt;id&gt;]                     the inbox, or one notification in it
 *   suslik://asks                           Asks: questions people asked his Suslik (circles; push kind asks)
 *   suslik://peer#&lt;code&gt;, ?c=&lt;code&gt;        another owner's invite to connect Susliks (also suslik-exp://)
 *   suslik://favourites                     the starred messages
 *   suslik://view/<table|code>?d=<base64url>  a table or code block at full width (Markdown.viewLink)
 *   suslik://settings[/&lt;page&gt;]                 Settings, or one of its pages
 *   suslik://graphs[/&lt;view&gt;[/&lt;person&gt;]]        Graphs (circles, pulse, meetings[?days=N]; person/&lt;id&gt;, intro/&lt;id&gt;)
 *   suslik://memory                         Memory: is it working, what it knows, what needs you, its sources (also
 *                                           graphs/health, Data health's old place, and settings/memory-import)
 *   suslik://memory/details                 Memory ▸ Details: how memory is filled, the AI limit, the numbers
 *   suslik://memory/review/<kind>           a review screen: duplicate, junk_person or bad_date
 *   suslik://memory/contours[/…]            Memory ▸ Contours; /proposal, /floors, /statements, /unsorted/review,
 *                                           /<contour id>[/review|/quote] open that screen over it
 *   suslik://pair?server=&lt;url&gt;&amp;code=&lt;code&gt;   pairing with a server (SusPairLink parses it; parse here returns null)
 *   https://&lt;server&gt;/pair?code=&lt;code&gt;          the pairing landing link (SusPairLink too; null here)
 * </pre>
 * Message ids are the gateway's (per chat, from 1), not TdApi ids.
 */
public final class SusLink {
  public static final String SCHEME = "suslik";

  public enum Kind { CHATS, CHAT, MEETING, PEOPLE, PERSON, NOTE, WORKSPACE, INBOX, SETTINGS, MAP, FAVOURITES, VIEW, SKILL, NEW_CHAT, FOLDER, NEW_FOLDER, FILES, FILE, GRAPHS, LIVE, MEMORY, TIDY, ASKS, PEER }

  public final Kind kind;
  /** CHAT: the chat; 0 otherwise. */
  public final long chatId;
  /** CHAT: the gateway message id to show, 0 for none (the first unread / the end). */
  public final long messageId;
  /** MEETING/PERSON/INBOX: the id; NOTE: the vault path (as the link has it, maybe not a clean one); WORKSPACE: the path in the assistant's workspace; SKILL: the skill's name; PEOPLE/SETTINGS: the page; MAP: "person:&lt;id&gt;" or "meeting:&lt;id&gt;"; null otherwise (and for the lists). */
  public final String id;
  /** MEETING: the recording's tab (summary, transcript, people, notes, naming); PERSON: the tab to open on; SKILL: the notice's time (ms); FILE: the file's name when the link names it; null for the default. */
  public final String tab;
  /** MEETING: seconds into the recording to open at (its transcript there), 0 for none. */
  public final long seconds;

  private SusLink (Kind kind, long chatId, long messageId, String id) {
    this(kind, chatId, messageId, id, null);
  }

  private SusLink (Kind kind, long chatId, long messageId, String id, String tab) {
    this(kind, chatId, messageId, id, tab, 0);
  }

  private SusLink (Kind kind, long chatId, long messageId, String id, String tab, long seconds) {
    this.kind = kind;
    this.chatId = chatId;
    this.messageId = messageId;
    this.id = id;
    this.tab = tab;
    this.seconds = Math.max(0, seconds);
  }

  public static SusLink meetingAt (String id, double seconds) {
    long s = (long) Math.floor(Math.max(0, seconds));
    return new SusLink(Kind.MEETING, 0, 0, id, s > 0 ? "transcript" : null, s);
  }
  public static SusLink newChat () { return new SusLink(Kind.NEW_CHAT, 0, 0, null); }
  public static SusLink newFolder () { return new SusLink(Kind.NEW_FOLDER, 0, 0, null); }
  /** A chat folder (TDLib's chatFolderId is the gateway's folder id). */
  public static SusLink folder (int folderId) { return new SusLink(Kind.FOLDER, 0, 0, Integer.toString(folderId)); }
  public static SusLink files () { return new SusLink(Kind.FILES, 0, 0, null); }
  public static SusLink file (String fileId) { return new SusLink(Kind.FILE, 0, 0, fileId); }
  /** A file with its name (a mention's link: the name finds the file's message to open it). */
  public static SusLink file (String fileId, String name) { return new SusLink(Kind.FILE, 0, 0, fileId, name == null || name.isEmpty() ? null : name); }
  /** Tidy up for a folder (feature chats.folders.tidy). */
  public static SusLink tidy (int folderId) { return new SusLink(Kind.TIDY, 0, 0, Integer.toString(folderId)); }
  /** FOLDER, TIDY: the folder id; 0 otherwise. */
  public int folderId () {
    if ((kind != Kind.FOLDER && kind != Kind.TIDY) || id == null) return 0;
    try { return Integer.parseInt(id); } catch (NumberFormatException e) { return 0; }
  }

  public static SusLink settings (String page) { return new SusLink(Kind.SETTINGS, 0, 0, page); }
  public static SusLink chats () { return new SusLink(Kind.CHATS, 0, 0, null); }
  public static SusLink chat (long chatId, long messageId) { return new SusLink(Kind.CHAT, chatId, Math.max(0, messageId), null); }
  /** A recording; null id = the Meetings list. */
  public static SusLink meeting (String id) { return new SusLink(Kind.MEETING, 0, 0, id); }
  public static SusLink meeting (String id, String tab) { return new SusLink(Kind.MEETING, 0, 0, id, tab); }
  public static SusLink meetings () { return new SusLink(Kind.MEETING, 0, 0, null); }
  public static SusLink person (String id) { return new SusLink(Kind.PERSON, 0, 0, id); }
  public static SusLink person (String id, String tab) { return new SusLink(Kind.PERSON, 0, 0, id, tab != null && !tab.isEmpty() ? tab : null); }
  public static SusLink people (String page) { return new SusLink(Kind.PEOPLE, 0, 0, page != null && !page.isEmpty() ? page : null); }
  public static SusLink note (String path) { return new SusLink(Kind.NOTE, 0, 0, path); }
  public static SusLink notes () { return new SusLink(Kind.NOTE, 0, 0, null); }
  /** A document in the assistant's workspace (the gateway's /api/v1/notes/workspace). */
  public static SusLink workspace (String path) { return new SusLink(Kind.WORKSPACE, 0, 0, path); }
  /** A learned skill (suslik://skill/<name>), with the time of the notice that named it (ms, 0 = the latest change). */
  public static SusLink skill (String name, long atMs) { return new SusLink(Kind.SKILL, 0, 0, name, atMs > 0 ? Long.toString(atMs) : null); }
  public static boolean isSkillName (String s) { return s != null && s.matches("[a-z0-9][a-z0-9._-]{0,99}"); }
  public static SusLink map () { return new SusLink(Kind.MAP, 0, 0, null); }
  public static SusLink mapOfPerson (String personId) { return new SusLink(Kind.MAP, 0, 0, "person:" + personId); }
  public static SusLink mapAtMeeting (String recordingId) { return new SusLink(Kind.MAP, 0, 0, "meeting:" + recordingId); }

  /** MAP: the person whose meetings it shows, or null. */
  public String mapPerson () { return kind == Kind.MAP && id != null && id.startsWith("person:") ? id.substring(7) : null; }

  /** MAP: the meeting it is centred on, or null. */
  public String mapMeeting () { return kind == Kind.MAP && id != null && id.startsWith("meeting:") ? id.substring(8) : null; }
  public static SusLink inbox (String id) { return new SusLink(Kind.INBOX, 0, 0, id); }
  public static SusLink favourites () { return new SusLink(Kind.FAVOURITES, 0, 0, null); }
  public static SusLink memory () { return new SusLink(Kind.MEMORY, 0, 0, null); }

  public static SusLink asks () { return new SusLink(Kind.ASKS, 0, 0, null); }

  /** Another owner's Suslik invite (circles phase 4): its code, which stays in the fragment. */
  public static SusLink peer (String code) { return new SusLink(Kind.PEER, 0, 0, code); }
  /** A part of Memory: "details", or "review/<kind>" (a review screen, {@link MemoryHome#REVIEW_KINDS}). */
  public static SusLink memory (String part) { return new SusLink(Kind.MEMORY, 0, 0, part); }
  /**
   * The Graphs section: [view] (circles, person, intro, pulse, meetings; null = the section as it was) and its
   * subject (person and intro: the person; meetings: the days).
   */
  public static SusLink graphs (String view, String subject) {
    return new SusLink(Kind.GRAPHS, 0, 0, view != null && !view.isEmpty() ? view : null, subject != null && !subject.isEmpty() ? subject : null);
  }
  /** The live meeting screen; [action] "start" starts listening to the room (the quick-settings tile), null opens it. */
  public static SusLink live () { return new SusLink(Kind.LIVE, 0, 0, null); }
  public static SusLink live (String action) { return new SusLink(Kind.LIVE, 0, 0, null, "start".equals(action) ? action : null); }
  /** VIEW: id is the kind (table, code), tab the base64url payload. */
  public static SusLink view (String kind, String data) { return new SusLink(Kind.VIEW, 0, 0, kind, data); }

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
      case MEETING: return id == null || id.isEmpty() ? SCHEME + "://meetings"
        : SCHEME + "://meeting/" + enc(id, false) + (seconds > 0 ? "?t=" + seconds : tab != null && !tab.isEmpty() ? "?tab=" + enc(tab, false) : "");
      case NEW_CHAT: return SCHEME + "://chat/new";
      case NEW_FOLDER: return SCHEME + "://folder/new";
      case FOLDER: return SCHEME + "://folder/" + id;
      case TIDY: return SCHEME + "://tidy/" + id;
      case ASKS: return SCHEME + "://asks";
      case PEER: return SCHEME + "://peer#" + id;
      case FILES: return SCHEME + "://files";
      case FILE: return SCHEME + "://file/" + enc(id, false);
      case PEOPLE: return SCHEME + "://people" + (id != null ? "/" + enc(id, false) : "");
      case PERSON: return SCHEME + "://person/" + enc(id, false) + (tab != null ? "?tab=" + enc(tab, false) : "");
      case NOTE: return id == null || id.isEmpty() ? SCHEME + "://notes" : SCHEME + "://note/" + enc(id, true);
      case WORKSPACE: return SCHEME + "://workspace/" + enc(id, true);
      case MAP: {
        if (id == null) return SCHEME + "://map";
        int colon = id.indexOf(':');
        return SCHEME + "://map/" + id.substring(0, colon) + "/" + enc(id.substring(colon + 1), false);
      }
      case INBOX: return SCHEME + "://inbox" + (id != null && !id.isEmpty() ? "/" + enc(id, false) : "");
      case FAVOURITES: return SCHEME + "://favourites";
      case VIEW: return SCHEME + "://view/" + id + "?d=" + tab;
      case SKILL: return SCHEME + "://skill/" + id + (tab != null ? "?at=" + tab : "");
      case LIVE: return SCHEME + "://live" + (tab != null ? "?do=" + tab : "");
      case MEMORY: return SCHEME + "://memory" + (id != null ? "/" + id : "");
      case SETTINGS: return SCHEME + "://settings" + (id != null && !id.isEmpty() ? "/" + enc(id, false) : "");
      case GRAPHS: {
        if (id == null) return SCHEME + "://graphs";
        if (tab == null) return SCHEME + "://graphs/" + id;
        return "meetings".equals(id) ? SCHEME + "://graphs/meetings?days=" + tab : SCHEME + "://graphs/" + id + "/" + enc(tab, false);
      }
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

  /** A note's or workspace document's path from a link: decoded, null when empty, malformed or with a NUL. */
  private static String documentPath (String encoded) {
    String p = dec(encoded);
    return p == null || p.isEmpty() || p.indexOf('\0') >= 0 ? null : p;
  }

  /** Parses a suslik:// link; null for anything else or anything malformed. */
  public static SusLink parse (String uri) {
    if (uri == null) return null;
    // An invite to connect another owner's Suslik: suslik://peer#<code> (iPhone, Mac), suslik://peer?c=<code> (the
    // landing page's Android intent), or Suslik Exp's suslik-exp:// (me.jagajaga.suslik.core.circles.Peers.codeOf).
    if (uri.regionMatches(true, 0, SCHEME + "://peer", 0, SCHEME.length() + 7) || uri.regionMatches(true, 0, "suslik-exp://peer", 0, 17)) {
      String code = me.jagajaga.suslik.core.circles.Peers.codeOf(uri);
      return code == null ? null : peer(code);
    }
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
        if ("new".equals(path)) return newChat();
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
      case "meetings":
        return path.isEmpty() ? meetings() : null;
      case "meeting": {
        String tab = null;
        long t = 0;
        for (String kv : query.split("&")) {
          if (kv.startsWith("tab=")) tab = dec(kv.substring(4));
          if (kv.startsWith("t=")) t = Math.max(0, parseLong(kv.substring(2)));
        }
        if (path.isEmpty() || path.contains("/")) return null;
        String id = dec(path);
        if (id == null || id.isEmpty()) return null;
        return t > 0 ? meetingAt(id, t) : meeting(id, tab);
      }
      case "person": {
        if (path.isEmpty() || path.contains("/")) return null;
        String id = dec(path);
        if (id == null || id.isEmpty()) return null;
        String tab = null;
        for (String kv : query.split("&")) {
          if (kv.startsWith("tab=")) tab = dec(kv.substring("tab=".length()));
        }
        return person(id, tab);
      }
      // The server is the authority on a path (it also maps the bot's "../" and absolute paths into its workspace):
      // only what no server can open is refused here.
      case "note": {
        String p = documentPath(path);
        return p == null ? null : note(p);
      }
      case "workspace": {
        String p = documentPath(path);
        return p == null ? null : workspace(p);
      }
      case "notes":
        return path.isEmpty() ? notes() : null;
      // A proposed connector's approval sheet (the Inbox item "Approve the … connector?"): a Settings page.
      case "connector-proposal":
        return Connect.proposalIdOk(path) ? settings("connector-proposal-" + path) : null;
      case "skill": {
        if (!isSkillName(path)) return null;
        long at = 0;
        for (String kv : query.split("&")) {
          if (kv.startsWith("at=")) at = parseLong(kv.substring("at=".length()));
        }
        return skill(path, at);
      }
      case "map": {
        if (path.isEmpty()) return map();
        int at = path.indexOf('/');
        if (at <= 0 || path.indexOf('/', at + 1) >= 0) return null;
        String what = path.substring(0, at);
        String id = dec(path.substring(at + 1));
        if (id == null || id.isEmpty()) return null;
        return "person".equals(what) ? mapOfPerson(id) : "meeting".equals(what) ? mapAtMeeting(id) : null;
      }
      case "settings": {
        if (path.isEmpty()) return settings(null);
        if (path.contains("/")) return null;
        String page = dec(path);
        return page == null || page.isEmpty() ? null : settings(page);
      }
      case "people": {
        if (path.isEmpty()) return people(null);
        if (path.contains("/")) return null;
        String page = dec(path);
        return page == null || page.isEmpty() ? null : people(page);
      }
      case "asks":
        return path.isEmpty() ? asks() : null;
      case "favourites":
        return path.isEmpty() ? favourites() : null;
      case "memory": {
        if (path.isEmpty()) return memory();
        if ("details".equals(path)) return memory(path);
        if (path.startsWith("review/") && MemoryHome.REVIEW_KINDS.contains(path.substring(7))) return memory(path);
        if (path.matches("contours(/(proposal|floors|statements|unsorted/review|ct_[a-z2-7]{8}(/(review|quote))?))?")) return memory(path);
        return null;
      }
      case "live": {
        if (!path.isEmpty()) return null;
        for (String kv : query.split("&")) if (kv.equals("do=start")) return live("start");
        return live();
      }
      case "graphs": {
        if (path.isEmpty()) return graphs(null, null);
        int at = path.indexOf('/');
        String view = (at < 0 ? path : path.substring(0, at)).toLowerCase(java.util.Locale.ROOT);
        // Data health moved to the Memory page: its old link goes there.
        if ("health".equals(view) && at < 0) return memory();
        if (!view.matches("circles|person|intro|pulse|meetings")) return null;
        if (at >= 0) {
          if (!"person".equals(view) && !"intro".equals(view)) return null;
          String who = path.substring(at + 1);
          if (who.contains("/")) return null;
          who = dec(who);
          return who == null || who.isEmpty() ? null : graphs(view, who);
        }
        if ("meetings".equals(view)) {
          for (String kv : query.split("&")) {
            if (kv.startsWith("days=")) {
              long d = parseLong(kv.substring(5));
              if (d > 0 && d <= 730) return graphs(view, Long.toString(d));
            }
          }
        }
        return graphs(view, null);
      }
      case "folder": {
        if ("new".equals(path)) return newFolder();
        long f = parseLong(path);
        return f > 0 && f <= Integer.MAX_VALUE ? folder((int) f) : null;
      }
      case "tidy": {
        long f = parseLong(path);
        return f > 0 && f <= Integer.MAX_VALUE ? tidy((int) f) : null;
      }
      case "files":
        return path.isEmpty() ? files() : null;
      case "file": {
        if (path.isEmpty() || path.contains("/")) return null;
        String id = dec(path);
        String name = null;
        for (String kv : query.split("&")) {
          if (kv.startsWith("name=")) name = dec(kv.substring("name=".length()));
        }
        return id == null || id.isEmpty() ? null : file(id, name);
      }
      case "view": {
        if (!"table".equals(path) && !"code".equals(path)) return null;
        for (String kv : query.split("&")) {
          if (kv.startsWith("d=") && kv.length() > 2 && kv.substring(2).matches("[A-Za-z0-9_-]+")) return view(path, kv.substring(2));
        }
        return null;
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
    return kind == l.kind && chatId == l.chatId && messageId == l.messageId && java.util.Objects.equals(id, l.id) && java.util.Objects.equals(tab, l.tab) && seconds == l.seconds;
  }

  @Override
  public int hashCode () {
    return java.util.Objects.hash(kind, chatId, messageId, id, tab, seconds);
  }
}
