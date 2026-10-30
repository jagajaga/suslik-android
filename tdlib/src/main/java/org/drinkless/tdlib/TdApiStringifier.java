/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.drinkless.tdlib;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Pure-Java replacement for TDLib's native {@code TdApi.Object#toString()}.
 * Produces the same "ClassName {\n  field = value\n}" shape TDLib prints, which the
 * app only uses for logs and debugging.
 */
final class TdApiStringifier {
  private TdApiStringifier () { }

  static String stringify (Object object) {
    StringBuilder b = new StringBuilder();
    append(b, object, 0);
    return b.toString();
  }

  private static void indent (StringBuilder b, int depth) {
    for (int i = 0; i < depth; i++) {
      b.append("  ");
    }
  }

  private static void append (StringBuilder b, Object value, int depth) {
    if (value == null) {
      b.append("null");
      return;
    }
    if (depth > 32) {
      b.append("...");
      return;
    }
    Class<?> type = value.getClass();
    if (value instanceof String) {
      b.append('"').append(value).append('"');
    } else if (type.isArray()) {
      int length = Array.getLength(value);
      if (value instanceof byte[]) {
        b.append("bytes [").append(length).append(']');
        return;
      }
      b.append("vector[").append(length).append("] {\n");
      for (int i = 0; i < length; i++) {
        indent(b, depth + 1);
        append(b, Array.get(value, i), depth + 1);
        b.append('\n');
      }
      indent(b, depth);
      b.append('}');
    } else if (value instanceof TdApi.Object || value instanceof TdApi.Function) {
      b.append(type.getSimpleName()).append(" {\n");
      for (Class<?> c = type; c != null && c != java.lang.Object.class; c = c.getSuperclass()) {
        for (Field field : c.getDeclaredFields()) {
          int mod = field.getModifiers();
          if (Modifier.isStatic(mod)) {
            continue;
          }
          try {
            field.setAccessible(true);
            indent(b, depth + 1);
            b.append(field.getName()).append(" = ");
            append(b, field.get(value), depth + 1);
            b.append('\n');
          } catch (IllegalAccessException | RuntimeException ignored) {
            // Fields are public in TdApi; nothing to do for the rare inaccessible one.
          }
        }
      }
      indent(b, depth);
      b.append('}');
    } else {
      b.append(value);
    }
  }
}
