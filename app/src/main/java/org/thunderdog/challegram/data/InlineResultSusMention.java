/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package org.thunderdog.challegram.data;

import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;

import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.component.inline.CustomResultView;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;

import me.jagajaga.suslik.core.Mentions;

/**
 * One row of the @-mention picker (gateway docs/MENTIONS.md), in Telegram X's mention list: a round type badge (or the
 * thing's emoji), the title with the matched part in the accent colour, and one line of detail (when, who, which chat,
 * the transcript moment). A tap inserts the token ({@link org.thunderdog.challegram.component.chat.InputView}).
 */
public class InlineResultSusMention extends InlineResult<Mentions.Item> {
  private static final float BADGE = 18f, TITLE_DP = 15f, DETAIL_DP = 13f;

  private String trimmedTitle, trimmedDetail;
  private int matchStart = -1, matchEnd = -1;

  public InlineResultSusMention (BaseActivity context, Tdlib tdlib, Mentions.Item item) {
    super(context, tdlib, TYPE_SUSLIK_MENTION, item.ref, item);
  }

  public Mentions.Item item () {
    return data;
  }

  /** The type word shown before the detail ("Meeting · …"). */
  static String kind (String type) {
    switch (type) {
      case Mentions.PERSON: return "Person";
      case Mentions.MEETING: return "Meeting";
      case Mentions.CHAT: return "Chat";
      case Mentions.FILE: return "File";
      case Mentions.NOTE: return "Note";
      case Mentions.FOLDER: return "Folder";
      default: return "Inbox";
    }
  }

  static int icon (String type) {
    switch (type) {
      case Mentions.PERSON: return org.thunderdog.challegram.R.drawable.baseline_person_24;
      case Mentions.MEETING: return org.thunderdog.challegram.R.drawable.baseline_mic_24;
      case Mentions.CHAT: return org.thunderdog.challegram.R.drawable.baseline_chat_bubble_24;
      case Mentions.FILE: return org.thunderdog.challegram.R.drawable.baseline_insert_drive_file_24;
      case Mentions.NOTE: return org.thunderdog.challegram.R.drawable.baseline_description_24;
      case Mentions.FOLDER: return org.thunderdog.challegram.R.drawable.baseline_folder_24;
      default: return org.thunderdog.challegram.R.drawable.baseline_notifications_24;
    }
  }

  static int badgeColor (String type) {
    switch (type) {
      case Mentions.PERSON: return Theme.getColor(ColorId.avatarBlue);
      case Mentions.MEETING: return Theme.getColor(ColorId.avatarViolet);
      case Mentions.CHAT: return Theme.getColor(ColorId.avatarCyan);
      case Mentions.FILE: return Theme.getColor(ColorId.avatarOrange);
      case Mentions.NOTE: return Theme.getColor(ColorId.avatarYellow);
      case Mentions.FOLDER: return Theme.getColor(ColorId.avatarGreen);
      default: return Theme.getColor(ColorId.avatarRed);
    }
  }

  private String detailText () {
    Mentions.Item it = data;
    StringBuilder b = new StringBuilder(kind(it.type));
    if (it.t > 0) b.append(" · ").append(clock(it.t));
    String d = it.detail();
    if (!d.isEmpty()) b.append(" · ").append(d.replace('\n', ' '));
    return b.toString();
  }

  static String clock (long s) {
    long h = s / 3600, m = (s / 60) % 60, x = s % 60;
    return h > 0 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, x) : String.format(java.util.Locale.ROOT, "%d:%02d", m, x);
  }

  /** In the Deep themes: the row of every other list (ExpressiveRows). */
  private static boolean rows () {
    return me.jagajaga.suslik.ui.glass.ExpressiveRows.on();
  }

  private int textLeft () {
    if (rows()) return Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.TEXT_START);
    return Screen.dp(14f) + Screen.dp(BADGE) * 2 + Screen.dp(12f);
  }

  @Override
  protected void layoutInternal (int contentWidth) {
    int width = Math.max(0, contentWidth - textLeft() - Screen.dp(14f));
    TextPaint title = Paints.getMediumTextPaint(TITLE_DP, false);
    trimmedTitle = TextUtils.ellipsize(data.title.isEmpty() ? data.label : data.title, title, width, TextUtils.TruncateAt.END).toString();
    matchStart = matchEnd = -1;
    if (data.titleHighlights.length > 0) {
      int s = data.titleHighlights[0][0], e = data.titleHighlights[0][1];
      if (s >= 0 && e <= trimmedTitle.length() && s < e) {
        matchStart = s;
        matchEnd = e;
      }
    }
    trimmedDetail = TextUtils.ellipsize(detailText(), Paints.getRegularTextPaint(DETAIL_DP), width, TextUtils.TruncateAt.END).toString();
  }

  @Override
  protected int getContentHeight () {
    return Screen.dp(rows() ? me.jagajaga.suslik.ui.glass.ExpressiveRows.HEIGHT : 56f);
  }

  @Override
  public void requestContent (ComplexReceiver receiver, boolean isInvalidate) {
    receiver.clear();
  }

  @Override
  protected void drawInternal (CustomResultView view, Canvas c, ComplexReceiver receiver, int viewWidth, int viewHeight, int startY) {
    int h = getContentHeight();
    float cx = Screen.dp(14f) + Screen.dp(BADGE), cy = startY + h / 2f;
    if (rows()) {
      float radius = Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ICON) / 2f;
      cx = Screen.dp(me.jagajaga.suslik.ui.glass.Expressive.ROW_PAD) + radius;
      int icon = icon(data.type);
      if (data.emoji.isEmpty()) {
        me.jagajaga.suslik.ui.glass.ExpressiveRows.drawIcon(c, Drawables.get(context.getResources(), icon), icon, cx, cy, radius, 0, 0, 1f);
      } else {
        me.jagajaga.suslik.ui.glass.Expressive.drawShape(c, me.jagajaga.suslik.ui.glass.Expressive.shapeOf(data.ref.hashCode()), cx, cy, radius, me.jagajaga.suslik.ui.glass.Expressive.roles().surfaceContainerHighest);
        TextPaint p = Paints.getRegularTextPaint(17f, Theme.textAccentColor());
        c.drawText(data.emoji, cx - p.measureText(data.emoji) / 2f, cy + Screen.dp(6f), p);
      }
    } else {
      c.drawCircle(cx, cy, Screen.dp(BADGE), Paints.fillingPaint(badgeColor(data.type)));
    }
    if (rows()) {
      // its icon is drawn
    } else if (!data.emoji.isEmpty()) {
      TextPaint p = Paints.getRegularTextPaint(17f, 0xffffffff);
      float w = p.measureText(data.emoji);
      c.drawText(data.emoji, cx - w / 2f, cy + Screen.dp(6f), p);
    } else {
      Drawable d = Drawables.get(context.getResources(), icon(data.type));
      c.save();
      c.scale(0.8f, 0.8f, cx, cy);
      Drawables.drawCentered(c, d, cx, cy, Paints.getPorterDuffPaint(0xffffffff));
      c.restore();
    }
    int x = textLeft();
    float titleY = startY + Screen.dp(rows() ? me.jagajaga.suslik.ui.glass.ExpressiveRows.TITLE_Y : 24f);
    if (trimmedTitle != null) {
      int textColor = Theme.textAccentColor();
      if (matchStart >= 0) {
        TextPaint plain = Paints.getMediumTextPaint(TITLE_DP, textColor, false);
        String a = trimmedTitle.substring(0, matchStart), m = trimmedTitle.substring(matchStart, matchEnd), z = trimmedTitle.substring(matchEnd);
        float at = x;
        c.drawText(a, at, titleY, plain);
        at += plain.measureText(a);
        TextPaint hit = Paints.getMediumTextPaint(TITLE_DP, Theme.getColor(ColorId.textLink), false);
        c.drawText(m, at, titleY, hit);
        at += hit.measureText(m);
        c.drawText(z, at, titleY, Paints.getMediumTextPaint(TITLE_DP, textColor, false));
      } else {
        c.drawText(trimmedTitle, x, titleY, Paints.getMediumTextPaint(TITLE_DP, textColor, false));
      }
    }
    if (trimmedDetail != null) {
      c.drawText(trimmedDetail, x, startY + Screen.dp(rows() ? me.jagajaga.suslik.ui.glass.ExpressiveRows.LINE_Y : 44f), Paints.getRegularTextPaint(DETAIL_DP, Theme.textDecentColor()));
    }
  }
}
