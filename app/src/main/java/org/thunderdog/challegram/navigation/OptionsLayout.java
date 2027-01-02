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
 * File created on 26/03/2016 at 23:51
 */
package org.thunderdog.challegram.navigation;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeDelegate;
import org.thunderdog.challegram.theme.ThemeListenerList;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Fonts;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.util.text.TextEntity;
import org.thunderdog.challegram.widget.CustomTextView;
import org.thunderdog.challegram.widget.EmojiTextView;
import org.thunderdog.challegram.widget.RootFrameLayout;

import me.vkryl.android.ViewUtils;
import me.vkryl.android.animator.Animated;
import me.vkryl.core.StringUtils;

public class OptionsLayout extends LinearLayout implements Animated, RootFrameLayout.MarginModifier {
  private final CustomTextView textView;
  private final CustomTextView headerView;
  /**
   * Suslik: a Suslik sheet's text (a question, a rule, a warning) in Android's own text view, wrapped at the sheet's
   * width with no-break spaces honoured, so no screen width or font size can break a sentence mid-way; Telegram X's
   * [CustomTextView] broke even at no-break spaces, which had the text pre-cut into lines by character count.
   */
  private @Nullable TextView suslikProse;
  private final ViewController<?> parent;
  private final @Nullable ThemeDelegate forcedTheme;

  /** Suslik: a glass card (decided once, when the sheet opens; forced themes, e.g. the media viewer's, stay opaque). */
  private final boolean suslikGlass;
  private me.jagajaga.suslik.ui.glass.GlassDrawable suslikGlassCard;

  public boolean isSuslikGlass () {
    return suslikGlass;
  }

  public OptionsLayout (Context context, ViewController<?> parent, @Nullable ThemeDelegate forcedTheme) {
    super(context);
    this.suslikGlass = forcedTheme == null && me.jagajaga.suslik.ui.glass.Glass.on();
    me.jagajaga.suslik.ui.glass.SheetWidth.cap(this); // Suslik: at most the circles column wide on a wide screen
    this.parent = parent;
    this.forcedTheme = forcedTheme;

    setOrientation(LinearLayout.VERTICAL);

    headerView = new CustomTextView(context, parent.tdlib());
    headerView.setTextSize(18f);
    headerView.setPadding(Screen.dp(16f), Screen.dp(13f), Screen.dp(16f), Screen.dp(4f));
    headerView.setTextColorId(ColorId.text);
    headerView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    headerView.setMaxLineCount(1);
    headerView.setVisibility(View.GONE);
    addView(headerView);

    textView = new CustomTextView(context, parent.tdlib());
    textView.setPadding(Screen.dp(16f), Screen.dp(12f), Screen.dp(16f), Screen.dp(6f));
    textView.setTextColorId(ColorId.textLight);
    textView.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    addView(textView);

    if (suslikGlass) {
      // Suslik (design/mockups/liquid): a floating glass card, inset from the edges, rows clipped to its corners.
      suslikGlassCard = new me.jagajaga.suslik.ui.glass.GlassDrawable(me.jagajaga.suslik.ui.glass.GlassDrawable.SHAPE_ROUND,
        me.jagajaga.suslik.ui.glass.Glass.STYLE_DENSE, ColorId.filling, 0f, me.jagajaga.suslik.ui.glass.Glass.getSHEET_RADIUS_DP());
      // Over the screen it opened on, with no blur behind the popup: near-opaque, or its rows read through the chat list
      // under it (owner's folders dropdown in light mode, 2026-11-11).
      suslikGlassCard.overContent = true;
      suslikGlassCard.solid = !me.jagajaga.suslik.ui.glass.Glass.blurs();
      ViewUtils.setBackground(this, suslikGlassCard);
      setClipToOutline(true);
    } else ViewUtils.setBackground(this, new Drawable() {
      @Override
      public void draw (@NonNull Canvas c) {
        View view = getChildAt(0);
        int height = view != null ? view.getMeasuredHeight() : 0;
        if (height > 0)
          c.drawRect(0, height, getMeasuredWidth(), getMeasuredHeight(), Paints.fillingPaint(forcedTheme != null ? forcedTheme.getColor(ColorId.filling) : Theme.getColor(ColorId.filling)));
      }

      @Override
      public void setAlpha (int alpha) { }

      @Override
      public void setColorFilter (@Nullable ColorFilter colorFilter) { }

      @Override
      @SuppressWarnings("deprecation")
      public int getOpacity () {
        return PixelFormat.UNKNOWN;
      }
    });

    if (forcedTheme != null) {
      textView.setForcedTheme(forcedTheme);
      headerView.setForcedTheme(forcedTheme);
    } else {
      // parent.addThemeTextColorListener(textView, ColorId.textLight);
      parent.addThemeInvalidateListener(textView);
      parent.addThemeInvalidateListener(headerView);
      parent.addThemeInvalidateListener(this);
    }
  }

  @Override
  public void onApplyMarginInsets (View child, FrameLayout.LayoutParams params, Rect legacyInsets, Rect insets, Rect insetsWithoutIme) {
    if (suslikGlass) {
      int m = Screen.dp(me.jagajaga.suslik.ui.glass.Glass.SHEET_MARGIN_DP);
      Views.setMargins(params, insets.left + m, 0, insets.right + m, insetsWithoutIme.bottom + m);
      Views.setPaddingBottom(this, 0);
      return;
    }
    Views.setMargins(params, insets.left, 0, insets.right, 0);
    Views.setPaddingBottom(this, insetsWithoutIme.bottom);
  }

  @Override
  public void onViewAdded (View child) {
    super.onViewAdded(child);
    if (suslikGlass && child instanceof org.thunderdog.challegram.widget.ShadowView) {
      // Suslik: no paper shadows on glass; a separator stays as a gap inside the card.
      child.setVisibility(View.INVISIBLE);
    }
  }

  private void suslikLayoutCard () {
    if (suslikGlass && suslikGlassCard != null) {
      View first = getChildAt(0);
      int top = first instanceof org.thunderdog.challegram.widget.ShadowView ? first.getMeasuredHeight() : 0;
      if (suslikGlassCard.inset.top != top) {
        suslikGlassCard.inset.top = top;
        invalidateOutline();
        invalidate();
      }
    }
  }

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    super.onMeasure(widthMeasureSpec, heightMeasureSpec);

    int currentHeight = getMeasuredHeight();
    int actualHeight = 0;
    for (int i = 0; i < getChildCount(); i++) {
      View view = getChildAt(i);
      if (view != null) {
        actualHeight += view.getMeasuredHeight();
      }
    }
    int diff = Math.min(0, currentHeight - actualHeight);
    for (int i = 0; i < getChildCount(); i++) {
      View view = getChildAt(i);
      if (view != null) {
        view.setTranslationY(diff);
      }
    }
  }

  public static @ColorId int getOptionColorId (@ViewController.OptionColor int color) {
    switch (color) {
      case ViewController.OptionColor.NORMAL:
        return ColorId.text;
      case ViewController.OptionColor.LIGHT:
        return ColorId.textLight;
      case ViewController.OptionColor.INACTIVE:
        return ColorId.controlInactive;
      case ViewController.OptionColor.RED:
        return ColorId.textNegative;
      case ViewController.OptionColor.BLUE:
        return ColorId.textNeutral;
      case ViewController.OptionColor.GREEN:
        return ColorId.iconPositive;
    }
    throw new IllegalArgumentException("color == " + color);
  }

  public static TextView genOptionView (Context context, int id, CharSequence string, @ViewController.OptionColor int textColor, int icon, @ViewController.OptionColor int iconColor, OnClickListener onClickListener, @Nullable ThemeListenerList themeProvider, @Nullable ThemeDelegate forcedTheme) {
    EmojiTextView text = new EmojiTextView(context);
    text.setScrollDisabled(true);

    text.setId(id);
    text.setTypeface(Fonts.getRobotoRegular());
    text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, me.jagajaga.suslik.ui.glass.Expressive.TITLE_SP);
    final int textColorId = getOptionColorId(textColor);
    if (forcedTheme != null) {
      text.setTextColor(forcedTheme.getColor(textColorId));
    } else {
      text.setTextColor(Theme.getColor(textColorId));
      if (themeProvider != null)
        themeProvider.addThemeColorListener(text, textColorId);
    }
    text.setOnClickListener(onClickListener);
    text.setSingleLine(true);
    text.setEllipsize(TextUtils.TruncateAt.END);
    text.setGravity(Lang.rtl() ? Gravity.RIGHT | Gravity.CENTER_VERTICAL : Gravity.LEFT | Gravity.CENTER_VERTICAL);
    text.setPadding(Screen.dp(16f), 0, Screen.dp(16f), 0);
    text.setCompoundDrawablePadding(Screen.dp(14f));
    if (icon != 0) {
      Drawable drawable = Drawables.get(context.getResources(), icon);
      if (drawable != null) {
        final int drawableColorId;
        if (iconColor == ViewController.OptionColor.NORMAL) {
          drawableColorId = ColorId.icon;
        } else if (iconColor == ViewController.OptionColor.INACTIVE) {
          drawableColorId = ColorId.controlInactive;
        } else {
          drawableColorId = getOptionColorId(iconColor);
        }
        drawable.setColorFilter(Paints.getColorFilter(forcedTheme != null ? forcedTheme.getColor(drawableColorId) : Theme.getColor(drawableColorId)));
        if (themeProvider != null) {
          themeProvider.addThemeFilterListener(drawable, drawableColorId);
        }
        if (Drawables.needMirror(icon)) {
          // TODO
        }
        if (Lang.rtl()) {
          text.setCompoundDrawablesWithIntrinsicBounds(null, null, drawable, null);
        } else {
          text.setCompoundDrawablesWithIntrinsicBounds(drawable, null, null, null);
        }
      }
    }
    Views.setClickable(text);
    if (!StringUtils.isEmpty(string)) {
      text.setText(string);
    }

    return text;
  }

  public void setHeader (CharSequence text) {
    if (!StringUtils.isEmpty(text)) {
      headerView.setBoldText(text, null, false);
      headerView.setVisibility(View.VISIBLE);
    } else {
      headerView.setVisibility(View.GONE);
    }
  }

  public static void updateSubtitle (EmojiTextView text, CharSequence name, @DrawableRes int icon, int color, @Nullable ThemeDelegate forcedTheme, @Nullable ViewController<?> themeProvider) {
    updateSubtitle(text, name, icon, color, color, forcedTheme, themeProvider);
  }

  public static void updateSubtitle (EmojiTextView text, CharSequence name, @DrawableRes int icon, int textColor, int iconColor, @Nullable ThemeDelegate forcedTheme, @Nullable ViewController<?> themeProvider) {
    final int textColorId = getOptionColorId(textColor);
    if (forcedTheme != null) {
      text.setTextColor(forcedTheme.getColor(textColorId));
    } else {
      text.setTextColor(Theme.getColor(textColorId));
      if (themeProvider != null) {
        themeProvider.addThemeTextColorListener(text, textColorId);
      }
    }
    final int iconColorId = getOptionColorId(iconColor);
    if (icon != 0) {
      Drawable drawable = Drawables.get(text.getContext().getResources(), icon);
      if (drawable != null) {
        final int drawableColorId = iconColor == ViewController.OptionColor.NORMAL ? ColorId.icon : iconColorId;
        drawable.setColorFilter(Paints.getColorFilter(forcedTheme != null ? forcedTheme.getColor(drawableColorId) : Theme.getColor(drawableColorId)));
        if (themeProvider != null) {
          themeProvider.addThemeFilterListener(drawable, drawableColorId);
        }
        if (Drawables.needMirror(icon)) {
          // TODO
        }
        if (Lang.rtl()) {
          text.setCompoundDrawablesWithIntrinsicBounds(null, null, drawable, null);
        } else {
          text.setCompoundDrawablesWithIntrinsicBounds(drawable, null, null, null);
        }
      }
    }
    if (!StringUtils.isEmpty(name)) {
      text.setText(name);
    }
  }

  public static EmojiTextView genSubtitle (Context context) {
    EmojiTextView text = new EmojiTextView(context);
    text.setScrollDisabled(true);
    text.setMinHeight(Screen.dp(40f));
    text.setTypeface(Fonts.getRobotoRegular());
    text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
    text.setGravity(Lang.rtl() ? Gravity.RIGHT | Gravity.CENTER_VERTICAL : Gravity.LEFT | Gravity.CENTER_VERTICAL);
    text.setPadding(Screen.dp(16f), Screen.dp(4f), Screen.dp(16f), 0);
    text.setCompoundDrawablePadding(Screen.dp(8f));
    text.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    return text;
  }

  public void setSubtitle (ViewController.OptionItem item) {
    setSubtitle(item.name, item.icon, item.textColor, item.iconColor);
  }

  public void setSubtitle (CharSequence name, @DrawableRes int icon, int textColor, int iconColor) {
    EmojiTextView text = genSubtitle(getContext());
    updateSubtitle(text, name, icon, textColor, iconColor, forcedTheme, parent);
    addView(text, 1);
  }

  public void setInfo (ViewController<?> context, Tdlib tdlib, CharSequence info, boolean isTitle, int maxLineCount) {
    if (!StringUtils.isEmpty(info)) {
      String str = info.toString();
      TextEntity[] parsed = TD.collectAllEntities(context, tdlib, info, false, null);
      setInfo(str, parsed, isTitle, maxLineCount);
    } else {
      textView.setVisibility(View.GONE);
    }
  }

  /**
   * Suslik: each paragraph's last two words joined by a no-break space (Android's text view honours it), so no short
   * word is left alone on the last line at any width.
   */
  private static String suslikKeepLastWords (String text) {
    String[] paras = text.split("\n", -1);
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < paras.length; i++) {
      if (i > 0) out.append('\n');
      String p = paras[i];
      int cut = p.lastIndexOf(' ');
      if (cut > 0 && p.length() - cut - 1 <= 12 && p.substring(0, cut).trim().indexOf(' ') > 0) p = p.substring(0, cut) + '\u00a0' + p.substring(cut + 1);
      out.append(p);
    }
    return out.toString();
  }

  /** Suslik: whether this sheet belongs to a Suslik screen (its prose goes in [suslikProse]). */
  private boolean isSuslikSheet () {
    return parent.getClass().getName().startsWith("me.jagajaga.suslik.");
  }

  private TextView suslikProse () {
    if (suslikProse == null) {
      suslikProse = new TextView(getContext());
      suslikProse.setTypeface(Fonts.getRobotoRegular());
      suslikProse.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
      suslikProse.setLineSpacing(Screen.dp(2f), 1f);
      suslikProse.setPadding(Screen.dp(16f), Screen.dp(14f), Screen.dp(16f), Screen.dp(6f));
      suslikProse.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);
      suslikProse.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
      suslikProse.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      addView(suslikProse, indexOfChild(textView) + 1);
    }
    return suslikProse;
  }

  public void setInfo (String text, TextEntity[] entities, boolean isTitle, int maxLineCount) {
    if (suslikProse != null) suslikProse.setVisibility(View.GONE);
    if (!StringUtils.isEmpty(text) && !isTitle && isSuslikSheet()) {
      textView.setVisibility(View.GONE);
      TextView prose = suslikProse();
      prose.setVisibility(View.VISIBLE);
      prose.setText(suslikKeepLastWords(text));
      prose.setTextColor(forcedTheme != null ? forcedTheme.getColor(ColorId.textLight) : Theme.getColor(ColorId.textLight));
      prose.setMaxLines(maxLineCount > 0 ? maxLineCount : Integer.MAX_VALUE);
      return;
    }
    if (!StringUtils.isEmpty(text)) {
      textView.setVisibility(View.VISIBLE);
      textView.setMaxLineCount(maxLineCount);
      if (isTitle) {
        textView.setBoldText(text, entities, false);
        textView.setTextSize(19f);
        textView.setTextColorId(ColorId.text);
      } else {
        textView.setText(text, entities, false);
        textView.setTextSize(15f);
        textView.setTextColorId(ColorId.textLight);
      }
    } else {
      textView.setVisibility(View.GONE);
    }
  }

  /** Suslik (demo checks only): the info text's lines as laid out ([CustomTextView#suslikLines]). */
  public java.util.List<String> suslikInfoLines () {
    if (suslikProse != null && suslikProse.getVisibility() == View.VISIBLE) {
      java.util.List<String> out = new java.util.ArrayList<>();
      android.text.Layout layout = suslikProse.getLayout();
      CharSequence t = suslikProse.getText();
      if (layout != null) for (int i = 0; i < layout.getLineCount(); i++) out.add(t.subSequence(layout.getLineStart(i), layout.getLineEnd(i)).toString().replace('\u00a0', ' ').trim());
      return out;
    }
    return textView.getVisibility() == View.VISIBLE ? textView.suslikLines() : java.util.Collections.emptyList();
  }

  public int getTextHeight () {
    if (suslikProse != null && suslikProse.getVisibility() == View.VISIBLE) {
      int width = UI.getContext(getContext()).getControllerWidth(this);
      if (getMeasuredWidth() == 0) {
        width = me.jagajaga.suslik.ui.glass.SheetWidth.content(width); // the capped sheet's width, before it is laid out
        if (suslikGlass && !me.jagajaga.suslik.ui.glass.SheetWidth.caps(UI.getContext(getContext()).getControllerWidth(this))) width -= 2 * Screen.dp(me.jagajaga.suslik.ui.glass.Glass.SHEET_MARGIN_DP);
      }
      suslikProse.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
      return suslikProse.getMeasuredHeight();
    }
    if (textView.getVisibility() == View.VISIBLE) {
      return textView.getCurrentHeight(me.jagajaga.suslik.ui.glass.SheetWidth.content(UI.getContext(getContext()).getControllerWidth(textView)));
    } else {
      return 0;
    }
  }

  @Override
  public boolean onTouchEvent (MotionEvent event) {
    super.onTouchEvent(event);
    return true;
  }

  private Runnable pendingAction;

  @Override
  public void runOnceViewBecomesReady (View view, Runnable action) {
    pendingAction = action;
  }

  @Override
  protected void onLayout (boolean changed, int l, int t, int r, int b) {
    super.onLayout(changed, l, t, r, b);
    suslikLayoutCard();
    if (pendingAction != null) {
      pendingAction.run();
      pendingAction = null;
    }
  }
}
