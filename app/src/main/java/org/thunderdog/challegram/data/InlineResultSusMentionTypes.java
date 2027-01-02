/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.thunderdog.challegram.data;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.component.inline.CustomResultView;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;

import java.util.ArrayList;
import java.util.List;

import me.jagajaga.suslik.core.Mentions;
import me.jagajaga.suslik.settings.SusListKt;

/**
 * The type chips over the @-mention picker (All · People · Meetings · Chats · Files · Notes · Folders · Inbox): a row
 * of pills that scrolls sideways when it does not fit; a tap picks the type (the picker asks again with it).
 */
public class InlineResultSusMentionTypes extends InlineResult<String> {
  public interface Listener {
    void onMentionTypePicked (String type);
  }

  private static final float TEXT_DP = 13f, PAD = 12f, GAP = 6f, HEIGHT = 30f;

  private final List<String> types = new ArrayList<>();
  private final String selected;
  private final Listener listener;
  private final List<RectF> chips = new ArrayList<>();
  private float scrollX, contentWidth, viewWidth;

  public InlineResultSusMentionTypes (BaseActivity context, Tdlib tdlib, List<String> available, String selected, float scrollX, Listener listener) {
    super(context, tdlib, TYPE_SUSLIK_MENTION_TYPES, "types", selected);
    types.add(null);
    types.addAll(available);
    this.selected = selected;
    this.scrollX = scrollX;
    this.listener = listener;
  }

  public float scrollX () {
    return scrollX;
  }

  static String title (String type) {
    if (type == null) return "All";
    switch (type) {
      case Mentions.PERSON: return "People";
      case Mentions.MEETING: return "Meetings";
      case Mentions.CHAT: return "Chats";
      case Mentions.FILE: return "Files";
      case Mentions.NOTE: return "Notes";
      case Mentions.FOLDER: return "Folders";
      default: return "Inbox";
    }
  }

  private static TextPaint paint (int color) {
    return Paints.getMediumTextPaint(TEXT_DP, color, false);
  }

  @Override
  protected void layoutInternal (int contentWidth) {
    chips.clear();
    float x = Screen.dp(14f);
    float top = Screen.dp(9f), bottom = top + Screen.dp(HEIGHT);
    for (String t : types) {
      float w = paint(0).measureText(title(t)) + Screen.dp(PAD) * 2;
      chips.add(new RectF(x, top, x + w, bottom));
      x += w + Screen.dp(GAP);
    }
    this.contentWidth = x - Screen.dp(GAP) + Screen.dp(14f);
    this.viewWidth = contentWidth;
    clampScroll();
  }

  private void clampScroll () {
    scrollX = Math.max(0, Math.min(scrollX, Math.max(0, contentWidth - viewWidth)));
  }

  @Override
  protected int getContentHeight () {
    return Screen.dp(HEIGHT) + Screen.dp(9f) * 2;
  }

  @Override
  public void requestContent (ComplexReceiver receiver, boolean isInvalidate) {
    receiver.clear();
  }

  @Override
  protected void drawInternal (CustomResultView view, Canvas c, ComplexReceiver receiver, int viewWidth, int viewHeight, int startY) {
    c.save();
    c.clipRect(0, startY, viewWidth, startY + getContentHeight());
    c.translate(-scrollX, startY);
    float r = Screen.dp(HEIGHT) / 2f;
    int accent = Theme.getColor(ColorId.textLink);
    for (int i = 0; i < types.size(); i++) {
      String t = types.get(i);
      RectF rect = chips.get(i);
      boolean on = t == null ? selected == null : t.equals(selected);
      if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) {
        me.jagajaga.suslik.ui.glass.Expressive.Roles roles = me.jagajaga.suslik.ui.glass.Expressive.roles();
        c.drawRoundRect(rect, r, r, Paints.fillingPaint(on ? roles.primary : roles.secondaryContainer));
      } else if (on) {
        c.drawRoundRect(rect, r, r, Paints.fillingPaint(accent));
      } else {
        c.drawRoundRect(rect, r, r, Paints.fillingPaint(Theme.getColor(ColorId.filling)));
        c.drawRoundRect(rect, r, r, Paints.strokeSmallPaint(Theme.separatorColor()));
      }
      TextPaint p = paint(me.jagajaga.suslik.ui.glass.DeepGlass.on() ? (on ? me.jagajaga.suslik.ui.glass.Expressive.roles().onPrimary : me.jagajaga.suslik.ui.glass.Expressive.roles().onSecondaryContainer) :
        on ? Theme.getColor(ColorId.fillingPositiveContent) : Theme.textAccentColor());
      String label = title(t);
      c.drawText(label, rect.centerX() - p.measureText(label) / 2f, rect.centerY() + Screen.dp(4.5f), p);
    }
    c.restore();
  }

  // Touch: sideways drags scroll the row, a tap picks a chip.

  private float downX, downY, downScroll;
  private boolean dragging;

  @Override
  public boolean onTouchEvent (View view, MotionEvent e) {
    switch (e.getAction()) {
      case MotionEvent.ACTION_DOWN:
        downX = e.getX();
        downY = e.getY();
        downScroll = scrollX;
        dragging = false;
        return true;
      case MotionEvent.ACTION_MOVE: {
        float dx = e.getX() - downX;
        int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY)) {
          dragging = true;
          ViewParent parent = view.getParent();
          if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
        }
        if (dragging) {
          scrollX = downScroll - dx;
          clampScroll();
          view.invalidate();
        }
        return true;
      }
      case MotionEvent.ACTION_UP: {
        if (!dragging) {
          float x = e.getX() + scrollX;
          float y = e.getY() - (view.getMeasuredHeight() - getContentHeight());
          for (int i = 0; i < chips.size(); i++) {
            RectF rect = chips.get(i);
            if (x >= rect.left - Screen.dp(GAP) / 2f && x <= rect.right + Screen.dp(GAP) / 2f && y >= 0 && y <= getContentHeight()) {
              String t = types.get(i);
              boolean same = t == null ? selected == null : t.equals(selected);
              if (!same && listener != null) listener.onMentionTypePicked(t);
              break;
            }
          }
        }
        dragging = false;
        return true;
      }
      case MotionEvent.ACTION_CANCEL:
        dragging = false;
        return true;
    }
    return false;
  }
}
