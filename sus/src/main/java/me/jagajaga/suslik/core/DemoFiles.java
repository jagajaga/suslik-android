/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * The demo's files, both ways, across its chats (the side menu's Files and a chat's files): PDFs, photos, a script and
 * a voice note on existing messages, their bytes generated here and served by {@link FakeBackend#download}; and
 * GET /api/v1/files answered as the gateway does (newest message first, filters by kind, name and chat).
 */
final class DemoFiles {
  private DemoFiles () { }

  static final String PREFIX = "demo-file-";

  /** [chat title, message index (0 = first), from bot?, name, mime] */
  static final String[][] FILES = {
    {"Trip to Varmond", "3", "1", "Puffair-XX-4417-boarding-pass.pdf", "application/pdf"},
    {"Trip to Varmond", "8", "1", "Casa-Exemplo-booking.pdf", "application/pdf"},
    {"Trip to Varmond", "10", "1", "varmond-tram-28-map.png", "image/png"},
    {"Code review", "0", "0", "resumable.py", "text/x-python"},
    {"Code review", "1", "1", "upload-flow.png", "image/png"},
    {"Chat A", "0", "0", "file-1.csv", "text/csv"},
    {"Chat A", "1", "1", "file-2.pdf", "application/pdf"},
    {"Week plan", "1", "1", "Week-46-plan.pdf", "application/pdf"},
    {"Meeting 1", "0", "0", "file-3.pdf", "application/pdf"},
    {"Meeting 1", "0", "0", "note-to-self.ogg", "audio/ogg"},
    {"Dinner on Thursday", "1", "1", "TableFinder-menu.jpg", "image/jpeg"},
    {"Reading demo", "1", "1", "Varmond-photos.zip", "application/zip"},
    {"Chat A", "1", "1", "Q4-budget.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
  };

  /**
   * The text inside some demo files, as the gateway indexes it for find (text files, and PDFs' text): Files finds the
   * boarding pass by "seat 12A" (smoke page "files").
   */
  static String text (String fileId) {
    if (fileId == null || !fileId.startsWith(PREFIX)) return "";
    switch (fileId.substring(PREFIX.length())) {
      case "0": return "Puffair boarding pass. Flight XX 4417 London Gatwick to Varmond. Gate 14, seat 12A, boarding closes 06:35.";
      case "1": return "Casa Exemplo booking confirmation. Terrace room, check-in from 15:00, breakfast included.";
      case "3": return "def upload_chunk(offset, data):\n    # PATCH with Upload-Offset; resume from the server's offset\n";
      case "5": return "name,contact,value\nCompany A,Blake Ito,1\nCompany B,Ana Ruiz,2\nCompany C,Ole Berg,3";
      case "6": return "File 2. Item 1: Company C (draft), Company B (call on Friday).";
      default: return "";
    }
  }

  static void seed (FakeBackend fb) {
    for (int i = 0; i < FILES.length; i++) {
      String[] f = FILES[i];
      SusModel.ChatInfo chat = null;
      for (SusModel.ChatInfo c : fb.chatsForDemo()) if (c.title.equals(f[0])) chat = c;
      if (chat == null) continue;
      List<SusModel.MessageInfo> list = fb.messagesOf(chat.id);
      int at = Math.min(Integer.parseInt(f[1]), list.size() - 1);
      SusModel.MessageInfo m = list.get(at);
      SusModel.AttachmentInfo a = new SusModel.AttachmentInfo();
      a.fileId = PREFIX + i;
      a.name = f[3];
      a.mimeType = f[4];
      byte[] b = bytes(a.fileId);
      a.size = b != null ? b.length : 0;
      if (f[4].startsWith("image/")) {
        a.width = FakeBackend.DEMO_PHOTO_W;
        a.height = FakeBackend.DEMO_PHOTO_H;
      }
      if (f[4].startsWith("audio/")) a.duration = 14;
      m.attachments.add(a);
    }
  }

  /** The file's bytes for the demo's download, or null when it is not a demo file. */
  static byte[] bytes (String fileId) {
    if (fileId == null || !fileId.startsWith(PREFIX)) return null;
    int i;
    try {
      i = Integer.parseInt(fileId.substring(PREFIX.length()));
    } catch (NumberFormatException e) {
      return null;
    }
    if (i < 0 || i >= FILES.length) return null;
    String name = FILES[i][3], mime = FILES[i][4];
    if (mime.startsWith("image/")) return FakeBackend.demoPhoto();
    if (mime.equals("application/pdf")) {
      String body = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
        + "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj\n"
        + "4 0 obj<</Length 60>>stream\nBT /F1 14 Tf 20 100 Td (" + name.replace("(", "").replace(")", "") + ") Tj ET\nendstream endobj\n"
        + "5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";
      return body.getBytes(StandardCharsets.US_ASCII);
    }
    if (mime.startsWith("audio/")) return ("OggS demo voice note " + name).getBytes(StandardCharsets.US_ASCII);
    return ("# " + name + "\n").getBytes(StandardCharsets.UTF_8);
  }

  private static String kindOf (String mime) {
    if (mime.startsWith("image/")) return "photo";
    if (mime.startsWith("video/")) return "video";
    if (mime.equals("audio/ogg") || mime.equals("audio/opus")) return "voice";
    if (mime.startsWith("audio/")) return "audio";
    return "document";
  }

  /** GET /api/v1/files?kind=&q=&chatId= in the demo, as the gateway (no paging: the demo has a dozen). */
  static String list (FakeBackend fb, String path) {
    String kind = query(path, "kind"), q = query(path, "q").toLowerCase(Locale.ROOT);
    long chatId = 0;
    try {
      chatId = Long.parseLong(query(path, "chatId"));
    } catch (NumberFormatException ignored) { }
    java.util.List<Object[]> rows = new java.util.ArrayList<>();
    for (SusModel.ChatInfo c : fb.chatsForDemo()) {
      if (chatId != 0 && c.id != chatId) continue;
      for (SusModel.MessageInfo m : fb.messagesOf(c.id)) {
        for (int i = 0; i < m.attachments.size(); i++) {
          SusModel.AttachmentInfo a = m.attachments.get(i);
          String k = kindOf(a.mimeType);
          if (!kind.isEmpty() && !(k.equals(kind) || (kind.equals("audio") && k.equals("voice")))) continue;
          if (!q.isEmpty() && !a.name.toLowerCase(Locale.ROOT).contains(q)) continue;
          rows.add(new Object[] {c, m, a, i, k});
        }
      }
    }
    rows.sort((x, y) -> {
      SusModel.MessageInfo a = (SusModel.MessageInfo) x[1], b = (SusModel.MessageInfo) y[1];
      if (a.date != b.date) return Long.compare(b.date, a.date);
      if (a.chatId != b.chatId) return Long.compare(b.chatId, a.chatId);
      if (a.id != b.id) return Long.compare(b.id, a.id);
      return Integer.compare((Integer) x[3], (Integer) y[3]);
    });
    org.json.JSONArray out = new org.json.JSONArray();
    try {
      for (Object[] r : rows) {
        SusModel.ChatInfo c = (SusModel.ChatInfo) r[0];
        SusModel.MessageInfo m = (SusModel.MessageInfo) r[1];
        SusModel.AttachmentInfo a = (SusModel.AttachmentInfo) r[2];
        out.put(new org.json.JSONObject().put("fileId", a.fileId).put("name", a.name).put("mimeType", a.mimeType).put("size", a.size)
          .put("kind", r[4]).put("width", a.width).put("height", a.height).put("duration", a.duration).put("missing", a.missing)
          .put("index", r[3]).put("chatId", c.id).put("chatTitle", c.title).put("messageId", m.id).put("date", m.date)
          .put("from", m.fromBot ? "bot" : "owner"));
      }
      return new org.json.JSONObject().put("files", out).put("next", org.json.JSONObject.NULL).toString();
    } catch (org.json.JSONException e) {
      return "{\"files\":[]}";
    }
  }

  private static String query (String path, String key) {
    int qm = path.indexOf('?');
    if (qm < 0) return "";
    for (String kv : path.substring(qm + 1).split("&")) {
      int eq = kv.indexOf('=');
      if (eq > 0 && kv.substring(0, eq).equals(key)) {
        try {
          return java.net.URLDecoder.decode(kv.substring(eq + 1), "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
          return "";
        }
      }
    }
    return "";
  }
}
