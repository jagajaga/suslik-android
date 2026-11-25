/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;

/**
 * The assistant's workspace in the offline demo, answered as the gateway does (/api/v1/notes/workspace[/file] and the
 * workspace documents behind a note link the bot got wrong): a Markdown report, a PDF, and a chat whose answer links
 * them the ways the bot writes it, including chat 123's message 456 ("suslik://note/../../../home/node/.openclaw/
 * workspace/…", which the server maps to the workspace) and a document that is gone (404 file_gone).
 */
// feature: notes
final class DemoWorkspace {
  private DemoWorkspace () { }

  static final String CHAT = "Mutual connections";
  static final String REPORT = "research/supplier-intros-2026-03-14.md";
  static final String GRAPH = "research/supplier-intros-graph.pdf";
  static final String GONE = "research/old-intro-draft.md";
  /** The vault note the report's [[wiki-link]] resolves to (NotesDemo's). */
  private static final String BLAKE = "People/Blake Ito.md";
  private static final String ROOT = "/home/node/.openclaw/workspace/";
  private static final long MTIME = 1795542528L;

  private static final String REPORT_MD = "# Mutual connections: bakery suppliers\n"
    + "Who can introduce you to the owners on your list, strongest path first.\n\n"
    + "## Strongest paths\n"
    + "- **Owner A** (Bakery 1): 3 mutuals. [[Blake Ito]] worked with her for two years.\n"
    + "- **Owner B** (Bakery 2): 2 mutuals, both from Event 1.\n"
    + "- **Owner C** (Bakery 3): 1 mutual, met once.\n\n"
    + "## Next steps\n"
    + "- [ ] Ask [[Blake Ito]] for the intro to Owner A this week\n"
    + "- [ ] Send Owner B the floor plan after the call\n\n"
    + "> Warm intros convert about three times better than cold email.\n";

  static final String ANSWER = "I put the mutual connections in a [mutual connections report]"
    + "(suslik://note/../../../home/node/.openclaw/workspace/" + REPORT + "), strongest path first.\n\n"
    + "The graph of who knows whom is a PDF: [supplier-intros-graph.pdf](suslik://workspace/" + GRAPH + "). "
    + "Last week's [intro draft](suslik://workspace/" + GONE + ") was cleaned up since.";

  static void seed (FakeBackend fb, long now) {
    fb.addChat(CHAT, now - 7 * 86400L, "Who in my network can introduce me to the bakery suppliers on my list?", ANSWER);
  }

  private static String query (String path, String key) {
    int q = path.indexOf('?');
    if (q < 0) return null;
    for (String kv : path.substring(q + 1).split("&")) {
      if (!kv.startsWith(key + "=")) continue;
      try {
        return java.net.URLDecoder.decode(kv.substring(key.length() + 1).replace("+", "%2B"), "UTF-8");
      } catch (Exception e) {
        return null;
      }
    }
    return null;
  }

  /** A path the bot got wrong ("../../../home/node/.openclaw/workspace/x.md", "/home/…/workspace/x.md"): its place in the workspace, or null. */
  private static String inWorkspace (String p) {
    int at = p.indexOf(ROOT.substring(1));
    String rel = at >= 0 ? p.substring(at + ROOT.length() - 1) : p;
    return rel.isEmpty() || rel.startsWith("/") || ("/" + rel + "/").contains("/../") ? null : rel;
  }

  private static boolean clean (String p) {
    return !p.startsWith("/") && !("/" + p + "/").contains("/../");
  }

  private static SusException error (int status, String message, String code) {
    SusException e = new SusException(status, message);
    try {
      JSONObject o = new JSONObject().put("error", message);
      if (code != null) o.put("code", code);
      e.body = o.toString();
    } catch (JSONException x) {
      throw new IllegalStateException(x);
    }
    return e;
  }

  private static SusException gone () {
    return error(404, "This file is no longer in the assistant's workspace.", "file_gone");
  }

  private static boolean isDoc (String rel) {
    return REPORT.equals(rel) || GRAPH.equals(rel);
  }

  /** The workspace part of a request: [Object] is the answer's JSON text or a SusException; null when not ours. */
  static Object answer (String method, String path) {
    if (path == null || !"GET".equals(method == null ? "GET" : method)) return null;
    String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
    String p = query(path, "path");
    if (route.equals("/api/v1/notes/note")) {
      // A clean vault path is the vault's (NotesDemo answered the notes it has): no such note.
      if (p == null || p.isEmpty()) return error(400, "bad note path", "bad_path");
      if (clean(p)) return error(404, "no such note", null);
    } else if (!route.equals("/api/v1/notes/workspace")) {
      return null;
    }
    String rel = p == null ? null : inWorkspace(p);
    if (rel == null) return error(400, "bad note path", "bad_path");
    return isDoc(rel) ? document(rel) : gone();
  }

  /** /api/v1/notes/workspace/file?path=: the bytes, or the failure; null for other paths. */
  static Object file (String path) {
    if (path == null || !path.startsWith("/api/v1/notes/workspace/file?")) return null;
    String p = query(path, "path");
    String rel = p == null ? null : inWorkspace(p);
    if (rel == null) return error(400, "bad note path", "bad_path");
    if (!isDoc(rel)) return gone();
    return GRAPH.equals(rel) ? pdf() : REPORT_MD.getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] pdf () {
    String body = "%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj\n"
      + "3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 300 200]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>endobj\n"
      + "4 0 obj<</Length 52>>stream\nBT /F1 14 Tf 20 100 Td (Mutual connections) Tj ET\nendstream endobj\n"
      + "5 0 obj<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n";
    return body.getBytes(StandardCharsets.US_ASCII);
  }

  private static String document (String rel) {
    boolean file = GRAPH.equals(rel);
    String name = rel.substring(rel.lastIndexOf('/') + 1);
    try {
      return new JSONObject()
        .put("source", "workspace").put("path", rel).put("name", name)
        .put("title", name.endsWith(".md") ? name.substring(0, name.length() - 3) : name)
        .put("kind", file ? "file" : "markdown").put("markdown", file ? "" : REPORT_MD)
        .put("mtime", MTIME).put("size", file ? pdf().length : REPORT_MD.getBytes(StandardCharsets.UTF_8).length)
        .put("contentType", file ? "application/pdf" : "text/markdown; charset=utf-8")
        .put("links", file ? new JSONObject() : new JSONObject().put("Blake Ito", BLAKE))
        .put("backlinks", new JSONArray()).put("personId", JSONObject.NULL).put("meetingId", JSONObject.NULL)
        .put("date", JSONObject.NULL).put("aliases", new JSONArray())
        .toString();
    } catch (JSONException e) {
      throw new IllegalStateException(e);
    }
  }
}
