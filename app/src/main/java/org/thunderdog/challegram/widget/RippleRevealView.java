/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 *
 * File created on 28/10/2017
 */
package org.thunderdog.challegram.widget;

import android.content.Context;

import androidx.annotation.Nullable;
import android.graphics.Canvas;
import android.view.View;

import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.Paints;

import me.vkryl.core.ColorUtils;

public class RippleRevealView extends View {
  private @ColorId int colorId = ColorId.filling;
  private float revealFactor;

  public RippleRevealView (Context context) {
    super(context);
  }

  public void setRevealFactor (float factor) {
    if (this.revealFactor != factor) {
      this.revealFactor = factor;
      invalidate();
    }
  }

  // Suslik (design/mockups/liquid): the chat's search controls as a glass capsule like the composer's.
  private @Nullable me.jagajaga.suslik.ui.glass.GlassDrawable suslikGlass;

  public void setSuslikGlass (@Nullable me.jagajaga.suslik.ui.glass.GlassDrawable glass) {
    this.suslikGlass = glass;
    invalidate();
  }

  @Override
  protected void onDraw (Canvas c) {
    if (revealFactor > 0f && suslikGlass != null && me.jagajaga.suslik.ui.glass.Glass.on()) {
      suslikGlass.setBounds(0, getPaddingTop(), getMeasuredWidth(), getMeasuredHeight() - getPaddingBottom());
      suslikGlass.alphaFactor = revealFactor;
      suslikGlass.draw(c);
      return;
    }
    if (revealFactor > 0f) {
      final int color = Theme.getColor(colorId);
      c.drawColor(ColorUtils.alphaColor(revealFactor, color));

      float width = getMeasuredWidth();
      float height = getMeasuredHeight() - getPaddingBottom() - getPaddingTop();
      float radius = (float) Math.sqrt(width * width + height * height) * .5f;
      c.drawCircle(width / 2f, getPaddingTop() + height / 2f, radius * revealFactor, Paints.fillingPaint(color));
    }
  }
}
