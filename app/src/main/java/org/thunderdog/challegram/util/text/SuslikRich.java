/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.thunderdog.challegram.util.text;

import android.os.SystemClock;
import android.util.SparseBooleanArray;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import me.jagajaga.suslik.core.RichText;

/** What a {@link Text} has beside its letters (core RichText), and where it stands in the message when it is a part of one. */
public final class SuslikRich {
  static final SuslikRich NONE = new SuslikRich(Collections.emptyList(), null, 0, 0);

  final List<RichText.Mark> marks;
  /** Which details are open. Null where nothing can be opened. */
  final @Nullable Details details;
  /** Where this text starts in the message's. */
  final int base;
  /** A page of its own for a table: it is as wide as its columns want to be. */
  final boolean wide;
  /** How many boxes it is in. */
  final int depth;

  SuslikRich (List<RichText.Mark> marks, @Nullable Details details, int base, int depth) {
    this(marks, details, base, depth, false);
  }

  SuslikRich (List<RichText.Mark> marks, @Nullable Details details, int base, int depth, boolean wide) {
    this.marks = marks;
    this.details = details;
    this.base = base;
    this.depth = depth;
    this.wide = wide;
  }

  /** Which details of a message are open. It lives as long as the message does: a text is made anew with every word that comes. */
  public static final class Details {
    public interface Listener {
      /** One was opened or closed: the text is to be laid out again. */
      void onDetailsChanged (View view);
    }

    private static final long SHOW_MS = 180;

    private final Listener listener;
    private final SparseBooleanArray open = new SparseBooleanArray();
    private int shownLast = -1;
    private long shownAt;

    public Details (Listener listener) {
      this.listener = listener;
    }

    boolean isOpen (int at, boolean byDefault) {
      return open.get(at, byDefault);
    }

    void toggle (View view, int at, boolean byDefault) {
      final boolean now = !isOpen(at, byDefault);
      open.put(at, now);
      shownLast = at;
      shownAt = SystemClock.uptimeMillis();
      listener.onDetailsChanged(view);
    }

    /** How far the change of the details at {@code at} has come, 0 to 1. */
    float shown (int at) {
      return at != shownLast ? 1f : Math.min(1f, (SystemClock.uptimeMillis() - shownAt) / (float) SHOW_MS);
    }
  }
}
