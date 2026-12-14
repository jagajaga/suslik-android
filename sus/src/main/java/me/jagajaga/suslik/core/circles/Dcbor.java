/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The front desk's deterministic CBOR (jagajaga/suslik frontdesk/PROTOCOL.md §1, the port of proto.dcbor): RFC 8949
 * §4.2.1 deterministic CBOR of a JSON value. A value is a {@code Map<String, Object>}, a {@code List<Object>}, a
 * {@code String}, a {@code Long} (|n| < 2^53), a {@code Boolean} or {@code null}: no floats and no byte strings.
 * {@link #decode} refuses anything {@link #encode} would not have written. {@link #fromJson} reads the wire JSON into
 * such a value and refuses floats, big integers and duplicate keys; {@link #toJson} writes it back.
 */
public final class Dcbor {
  private Dcbor () { }

  public static final long MAX_INT = (1L << 53) - 1;

  // ------------------------------------------------------------------------------------------ encode

  public static byte[] encode (Object v) {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    write(out, v);
    return out.toByteArray();
  }

  private static void head (ByteArrayOutputStream out, int major, long n) {
    int m = major << 5;
    if (n < 24) {
      out.write(m | (int) n);
    } else if (n < 0x100) {
      out.write(m | 24);
      out.write((int) n);
    } else if (n < 0x10000) {
      out.write(m | 25);
      for (int i = 1; i >= 0; i--) out.write((int) (n >>> (8 * i)) & 0xff);
    } else if (n < 0x100000000L) {
      out.write(m | 26);
      for (int i = 3; i >= 0; i--) out.write((int) (n >>> (8 * i)) & 0xff);
    } else {
      out.write(m | 27);
      for (int i = 7; i >= 0; i--) out.write((int) (n >>> (8 * i)) & 0xff);
    }
  }

  @SuppressWarnings("unchecked")
  private static void write (ByteArrayOutputStream out, Object v) {
    if (v == null || v == JSONObject.NULL) {
      out.write(0xf6);
    } else if (v instanceof Boolean) {
      out.write((Boolean) v ? 0xf5 : 0xf4);
    } else if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) {
      long n = ((Number) v).longValue();
      if (Math.abs(n) > MAX_INT) throw new ProtoException("integer out of range");
      if (n >= 0) head(out, 0, n);
      else head(out, 1, -1 - n);
    } else if (v instanceof String) {
      byte[] b = utf8((String) v);
      head(out, 3, b.length);
      out.write(b, 0, b.length);
    } else if (v instanceof List) {
      List<Object> l = (List<Object>) v;
      head(out, 4, l.size());
      for (Object x : l) write(out, x);
    } else if (v instanceof Map) {
      Map<Object, Object> m = (Map<Object, Object>) v;
      List<byte[][]> items = new ArrayList<>(m.size());
      for (Map.Entry<Object, Object> e : m.entrySet()) {
        if (!(e.getKey() instanceof String)) throw new ProtoException("map key is not text");
        items.add(new byte[][] {encode(e.getKey()), encode(e.getValue())});
      }
      items.sort((a, b) -> Arrays.compareUnsigned(a[0], b[0]));
      for (int i = 1; i < items.size(); i++) {
        if (Arrays.equals(items.get(i - 1)[0], items.get(i)[0])) throw new ProtoException("duplicate map key");
      }
      head(out, 5, items.size());
      for (byte[][] kv : items) {
        out.write(kv[0], 0, kv[0].length);
        out.write(kv[1], 0, kv[1].length);
      }
    } else {
      throw new ProtoException("not a JSON value: " + v.getClass().getSimpleName());
    }
  }

  /** Strict UTF-8: a lone surrogate is not text. */
  static byte[] utf8 (String s) {
    try {
      java.nio.ByteBuffer bb = StandardCharsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .encode(java.nio.CharBuffer.wrap(s));
      byte[] b = new byte[bb.remaining()];
      bb.get(b);
      return b;
    } catch (CharacterCodingException e) {
      throw new ProtoException("text is not valid Unicode");
    }
  }

  // ------------------------------------------------------------------------------------------ decode

  public static Object decode (byte[] b) {
    int[] pos = {0};
    Object v = dec(b, pos, 0);
    if (pos[0] != b.length) throw new ProtoException("trailing bytes");
    if (!Arrays.equals(encode(v), b)) throw new ProtoException("not deterministic CBOR");
    return v;
  }

  private static Object dec (byte[] b, int[] pos, int depth) {
    if (depth > 64) throw new ProtoException("nested too deep");
    int i = pos[0];
    if (i >= b.length) throw new ProtoException("truncated");
    int ib = b[i] & 0xff;
    int major = ib >>> 5, info = ib & 31;
    i++;
    if (major == 7) {
      pos[0] = i;
      if (info == 20) return Boolean.FALSE;
      if (info == 21) return Boolean.TRUE;
      if (info == 22) return null;
      throw new ProtoException("unsupported simple value");
    }
    long n;
    if (info < 24) {
      n = info;
    } else if (info >= 24 && info <= 27) {
      int size = 1 << (info - 24);
      if (i + size > b.length) throw new ProtoException("truncated");
      n = 0;
      for (int k = 0; k < size; k++) n = (n << 8) | (b[i + k] & 0xff);
      if (size == 8 && n < 0) throw new ProtoException("integer out of range");
      i += size;
    } else {
      throw new ProtoException("indefinite length");
    }
    switch (major) {
      case 0:
        pos[0] = i;
        if (n > MAX_INT) throw new ProtoException("integer out of range");
        return n;
      case 1:
        pos[0] = i;
        if (n >= MAX_INT) throw new ProtoException("integer out of range");
        return -1 - n;
      case 3: {
        if (n > b.length - i) throw new ProtoException("truncated");
        String s;
        try {
          s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(b, i, (int) n)).toString();
        } catch (CharacterCodingException e) {
          throw new ProtoException("bad UTF-8");
        }
        pos[0] = i + (int) n;
        return s;
      }
      case 4: {
        if (n > b.length) throw new ProtoException("truncated");
        List<Object> out = new ArrayList<>((int) n);
        pos[0] = i;
        for (long k = 0; k < n; k++) out.add(dec(b, pos, depth + 1));
        return out;
      }
      case 5: {
        if (n > b.length) throw new ProtoException("truncated");
        Map<String, Object> out = new LinkedHashMap<>();
        pos[0] = i;
        for (long k = 0; k < n; k++) {
          Object key = dec(b, pos, depth + 1);
          if (!(key instanceof String) || out.containsKey(key)) throw new ProtoException("bad map key");
          out.put((String) key, dec(b, pos, depth + 1));
        }
        return out;
      }
      default:
        throw new ProtoException("byte strings and tags are not used");
    }
  }

  // ------------------------------------------------------------------------------------------ JSON

  /** The wire JSON text as a value; floats, integers past 2^53 and duplicate keys are refused. */
  public static Object fromJson (String text) {
    try {
      Object v = new JSONTokener(text).nextValue();
      return fromJsonValue(v);
    } catch (JSONException e) {
      throw new ProtoException("not JSON: " + e.getMessage());
    }
  }

  /** An org.json value (JSONObject, JSONArray, String, number, Boolean, NULL) as a value. */
  public static Object fromJsonValue (Object v) {
    if (v == null || v == JSONObject.NULL) return null;
    if (v instanceof Boolean || v instanceof String) return v;
    if (v instanceof Integer || v instanceof Long) {
      long n = ((Number) v).longValue();
      if (Math.abs(n) > MAX_INT) throw new ProtoException("integer out of range");
      return n;
    }
    if (v instanceof JSONObject) {
      JSONObject o = (JSONObject) v;
      Map<String, Object> m = new LinkedHashMap<>();
      for (Iterator<String> it = o.keys(); it.hasNext(); ) {
        String k = it.next();
        m.put(k, fromJsonValue(o.opt(k)));
      }
      return m;
    }
    if (v instanceof JSONArray) {
      JSONArray a = (JSONArray) v;
      List<Object> l = new ArrayList<>(a.length());
      for (int i = 0; i < a.length(); i++) l.add(fromJsonValue(a.opt(i)));
      return l;
    }
    if (v instanceof Map) {
      Map<String, Object> m = new LinkedHashMap<>();
      for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
        if (!(e.getKey() instanceof String)) throw new ProtoException("map key is not text");
        m.put((String) e.getKey(), fromJsonValue(e.getValue()));
      }
      return m;
    }
    if (v instanceof List) {
      List<Object> l = new ArrayList<>();
      for (Object x : (List<?>) v) l.add(fromJsonValue(x));
      return l;
    }
    throw new ProtoException("not a value of the JSON subset (" + v.getClass().getSimpleName() + ")");
  }

  /** A value as org.json (for request bodies). */
  @SuppressWarnings("unchecked")
  public static Object toJson (Object v) {
    if (v == null) return JSONObject.NULL;
    if (v instanceof Map) {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
        try {
          o.put(e.getKey(), toJson(e.getValue()));
        } catch (JSONException ex) {
          throw new ProtoException(ex.getMessage());
        }
      }
      return o;
    }
    if (v instanceof List) {
      JSONArray a = new JSONArray();
      for (Object x : (List<Object>) v) a.put(toJson(x));
      return a;
    }
    return v;
  }

  // ------------------------------------------------------------------------------------------ typed access

  @SuppressWarnings("unchecked")
  public static Map<String, Object> map (Object v, String what) {
    if (!(v instanceof Map)) throw new ProtoException(what + " is not an object");
    return (Map<String, Object>) v;
  }

  @SuppressWarnings("unchecked")
  public static List<Object> list (Object v, String what) {
    if (!(v instanceof List)) throw new ProtoException(what + " is not a list");
    return (List<Object>) v;
  }

  public static String str (Object v, String what) {
    if (!(v instanceof String)) throw new ProtoException(what + " is not text");
    return (String) v;
  }

  public static long num (Object v, String what) {
    if (!(v instanceof Long) && !(v instanceof Integer)) throw new ProtoException(what + " is not an integer");
    return ((Number) v).longValue();
  }

  /** A shallow copy, so a caller can change one key of a value without touching the original. */
  public static Map<String, Object> copy (Map<String, Object> m) {
    return new LinkedHashMap<>(m);
  }
}
