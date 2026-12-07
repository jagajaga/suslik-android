/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The server's strict JSON shape of an extension (test resources connect/extension.schema.json, a copy of the server's
 * tests/fixtures/extensions/api/extension.schema.json made by scripts/sync-catalog.sh; never edited here), checked by
 * the same small validator the server's tests use (the subset of JSON Schema the shape uses: $ref, anyOf, type, enum,
 * pattern, maxLength, minimum, required, additionalProperties false).
 */
final class ExtensionShape {
  private ExtensionShape () { }

  static final JSONObject SHAPE = new JSONObject(resource("/connect/extension.schema.json"));

  static String resource (String path) {
    try (InputStream in = ExtensionShape.class.getResourceAsStream(path)) {
      if (in == null) throw new AssertionError("no resource " + path);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new AssertionError(path, e);
    }
  }

  /** What of [value] is not one extension as the server answers it; empty when it is. */
  static List<String> extension (Object value) {
    return problems(value, SHAPE, "$");
  }

  /** What GET /api/v1/connect adds ({extensions, accounts, destinations, backup}), taken out of [answer]. */
  static List<String> overview (JSONObject answer) {
    JSONObject part = new JSONObject();
    for (String k : new String[] {"extensions", "accounts", "destinations", "backup"}) if (answer.has(k)) part.put(k, answer.get(k));
    return problems(part, def("overview"), "$");
  }

  static JSONObject def (String name) {
    return SHAPE.getJSONObject("$defs").getJSONObject(name);
  }

  static List<String> problems (Object value, JSONObject schema, String where) {
    if (schema.has("$ref")) {
      String ref = schema.getString("$ref");
      return problems(value, "#".equals(ref) ? SHAPE : def(ref.substring(ref.lastIndexOf('/') + 1)), where);
    }
    if (schema.has("anyOf")) {
      JSONArray any = schema.getJSONArray("anyOf");
      List<String> best = null;
      for (int i = 0; i < any.length(); i++) {
        List<String> found = problems(value, any.getJSONObject(i), where);
        if (found.isEmpty()) return found;
        if (best == null || found.size() < best.size()) best = found;
      }
      return best == null ? new ArrayList<>() : best;
    }
    List<String> out = new ArrayList<>();
    String t = schema.optString("type", "");
    boolean ok;
    switch (t) {
      case "object": ok = value instanceof JSONObject; break;
      case "array": ok = value instanceof JSONArray; break;
      case "string": ok = value instanceof String; break;
      case "boolean": ok = value instanceof Boolean; break;
      case "null": ok = value == null || JSONObject.NULL.equals(value); break;
      case "integer": ok = value instanceof Integer || value instanceof Long; break;
      default: ok = true;
    }
    if (!ok) {
      out.add(where + ": " + value + " is not " + t);
      return out;
    }
    if (schema.has("enum")) {
      boolean in = false;
      JSONArray e = schema.getJSONArray("enum");
      for (int i = 0; i < e.length(); i++) in |= e.get(i).equals(value);
      if (!in) out.add(where + ": " + value + " is not one of " + e);
    }
    if (schema.has("pattern") && !Pattern.compile(schema.getString("pattern")).matcher((String) value).find()) {
      out.add(where + ": " + value + " does not match " + schema.getString("pattern"));
    }
    if (schema.has("maxLength") && ((String) value).codePointCount(0, ((String) value).length()) > schema.getInt("maxLength")) {
      out.add(where + ": " + value + " is longer than " + schema.get("maxLength"));
    }
    if (schema.has("minimum") && ((Number) value).longValue() < schema.getLong("minimum")) out.add(where + ": " + value + " < " + schema.get("minimum"));
    if ("object".equals(t)) {
      JSONObject o = (JSONObject) value;
      JSONArray req = schema.optJSONArray("required");
      for (int i = 0; req != null && i < req.length(); i++) if (!o.has(req.getString(i))) out.add(where + ": " + req.getString(i) + " is missing");
      JSONObject props = schema.optJSONObject("properties");
      for (String k : o.keySet()) {
        if (props != null && props.has(k)) out.addAll(problems(o.isNull(k) ? null : o.get(k), props.getJSONObject(k), where + "." + k));
        else if (schema.has("additionalProperties") && !schema.getBoolean("additionalProperties")) out.add(where + ": " + k + " is not in the shape");
      }
    }
    if ("array".equals(t)) {
      JSONArray a = (JSONArray) value;
      for (int i = 0; i < a.length(); i++) out.addAll(problems(a.isNull(i) ? null : a.get(i), schema.getJSONObject("items"), where + "[" + i + "]"));
    }
    return out;
  }
}
