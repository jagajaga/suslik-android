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
 * File created on 06/03/2017
 */
package org.thunderdog.challegram.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiThread;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.U;
import org.thunderdog.challegram.component.dialogs.ChatView;
import org.thunderdog.challegram.component.user.RemoveHelper;
import org.thunderdog.challegram.config.Config;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.AvatarPlaceholder;
import org.thunderdog.challegram.data.CallItem;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.data.TGFoundChat;
import org.thunderdog.challegram.data.TGFoundMessage;
import org.thunderdog.challegram.loader.AvatarReceiver;
import org.thunderdog.challegram.loader.ComplexReceiver;
import org.thunderdog.challegram.loader.ImageFile;
import org.thunderdog.challegram.navigation.TooltipOverlayView;
import org.thunderdog.challegram.telegram.ChatListener;
import org.thunderdog.challegram.telegram.NotificationSettingsListener;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibCache;
import org.thunderdog.challegram.telegram.TdlibMessageViewer;
import org.thunderdog.challegram.telegram.TdlibUi;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.DrawAlgorithms;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Icons;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.PorterDuffPaint;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.util.DrawableProvider;
import org.thunderdog.challegram.util.EmojiStatusHelper;
import org.thunderdog.challegram.util.text.Counter;
import org.thunderdog.challegram.util.text.FormattedText;
import org.thunderdog.challegram.util.text.Highlight;
import org.thunderdog.challegram.util.text.Text;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.util.text.TextColorSetOverride;
import org.thunderdog.challegram.util.text.TextColorSets;

import java.util.concurrent.TimeUnit;

import me.vkryl.android.util.SingleViewProvider;
import me.vkryl.core.BitwiseUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.lambda.Destroyable;
import tgx.td.ChatId;
import tgx.td.MessageId;
import tgx.td.Td;

public class BetterChatView extends BaseView implements Destroyable, RemoveHelper.RemoveDelegate, ChatListener, TdlibCache.UserDataChangeListener, TdlibCache.SupergroupDataChangeListener, TdlibCache.BasicGroupDataChangeListener, NotificationSettingsListener, TdlibCache.UserStatusChangeListener, DrawableProvider, TooltipOverlayView.LocationProvider, TdlibUi.MessageProvider {
  private static final int FLAG_FAKE_TITLE = 1;
  private static final int FLAG_SECRET = 1 << 1;
  private static final int FLAG_ONLINE = 1 << 2;
  private static final int FLAG_SELF_CHAT = 1 << 3;
  private static final int FLAG_NO_SUBTITLE = 1 << 4;

  // Suslik: a compact row (ui/glass/Expressive): 48 dp, a 36 dp picture, a 15 dp title over a 13 dp line
  private static final float ROW = me.jagajaga.suslik.ui.glass.Expressive.ROW_HEIGHT;
  private static final float AVATAR = me.jagajaga.suslik.ui.glass.Expressive.ICON;
  private static final float AVATAR_LEFT = me.jagajaga.suslik.ui.glass.Expressive.ROW_PAD;
  private static final float AVATAR_TOP = (ROW - AVATAR) / 2f;
  private static final float TEXT_LEFT = me.jagajaga.suslik.ui.glass.Expressive.TEXT_START;
  private static final float PAD_RIGHT = me.jagajaga.suslik.ui.glass.ExpressiveRows.END;
  private static final float TITLE_TOP = 6f, SUBTITLE_TOP = 25f;

  private int flags;

  private final AvatarReceiver avatarReceiver;
  private final ComplexReceiver subtitleMediaReceiver;
  private final EmojiStatusHelper emojiStatusHelper;
  private @Nullable SimplestCheckBoxHelper checkBoxHelper;

  private FormattedText title;
  private Highlight titleHighlight;
  private Text displayTitle;

  private FormattedText subtitle;
  private Highlight subtitleHighlight;
  private Text displaySubtitle;

  private String time;
  private float timeWidth;

  private final Counter counter = new Counter.Builder().callback((counter, sizeChanged) -> {
    if (sizeChanged) {
      setTrimmedTitle();
      setTrimmedSubtitle();
    }
    invalidate();
  }).build();

  private int subtitleIcon;
  private Drawable subtitleIconDrawable;
  private @ColorId
  int subtitleIconColorId;

  public BetterChatView (Context context, Tdlib tdlib) {
    super(context, tdlib);
    this.avatarReceiver = new AvatarReceiver(this);
    this.subtitleMediaReceiver = new ComplexReceiver(this, Config.MAX_ANIMATED_EMOJI_REFRESH_RATE);
    this.emojiStatusHelper = new EmojiStatusHelper(tdlib, this, null);
    avatarReceiver.setBounds(Screen.dp(AVATAR_LEFT), Screen.dp(AVATAR_TOP), Screen.dp(AVATAR_LEFT) + Screen.dp(AVATAR), Screen.dp(AVATAR_TOP) + Screen.dp(AVATAR));
  }

  public void attach () {
    avatarReceiver.attach();
    subtitleMediaReceiver.attach();
    emojiStatusHelper.attach();
  }

  public void detach () {
    avatarReceiver.detach();
    subtitleMediaReceiver.detach();
    emojiStatusHelper.detach();
  }

  @Override
  public void performDestroy () {
    avatarReceiver.destroy();
    subtitleMediaReceiver.performDestroy();
    emojiStatusHelper.performDestroy();
    setChatImpl(null);
    setMessageImpl(null);
  }

  public void setIsChecked (boolean isChecked, boolean animated) {
    if (isChecked != (checkBoxHelper != null && checkBoxHelper.isChecked())) {
      if (checkBoxHelper == null) {
        checkBoxHelper = new SimplestCheckBoxHelper(this);
      }
      checkBoxHelper.setIsChecked(isChecked, animated);
    }
  }

  @SuppressWarnings("WrongConstant")
  public void setCallItem (CallItem item) {
    long userId = item.getUserId();
    TdApi.User user = tdlib.cache().user(userId);

    setPreviewChatId(null, item.getChatId(), null, new MessageId(item.getChatId(), item.getLatestMessageId()), null);

    setTime(Lang.time(item.getDate(), TimeUnit.SECONDS));
    setTitle(TD.getUserName(userId, user), null);
    setEmojiStatus(user);
    setSubtitleIcon(item.getSubtitleIcon(), item.getSubtitleIconColorId());
    setSubtitle(item.getSubtitle());
    avatarReceiver.requestUser(tdlib, userId, AvatarReceiver.Options.SHOW_ONLINE);
    invalidate();
  }

  private int lastWidth;

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    int width = getMeasuredWidth();
    if (lastWidth != width) {
      lastWidth = width;

      setTrimmedTitle();
      setTrimmedSubtitle();
    }
    if (subtitleGrows) setMeasuredDimension(width, grownHeight()); // Suslik
    layoutReceiver(width);
  }

  // Suslik: a row whose subtitle wraps onto as many lines as it needs (up to setSubtitleLines) and grows to fit them,
  // so nothing in it is cut (a folder suggestion's reason). Its height is the standard row plus a line per extra line.

  private boolean subtitleGrows;

  public void setSubtitleGrows (boolean grows) {
    if (this.subtitleGrows != grows) {
      this.subtitleGrows = grows;
      requestLayout();
    }
  }

  private int subtitleLineHeight () {
    int lines = displaySubtitle != null ? displaySubtitle.getLineCount() : 0;
    return lines > 0 ? displaySubtitle.getHeight() / lines : Screen.dp(17f);
  }

  private int grownHeight () {
    int lines = displaySubtitle != null ? displaySubtitle.getLineCount() : 1;
    return Screen.dp(ROW) + Math.max(0, lines - 1) * subtitleLineHeight();
  }

  /** Lines the subtitle takes now (the demo's checks). */
  public int subtitleLineCount () {
    return displaySubtitle != null ? displaySubtitle.getLineCount() : 0;
  }

  /** Whether the subtitle had to be cut to fit (the demo's checks: a folder suggestion's reason never is). */
  public boolean isSubtitleCut () {
    return displaySubtitle != null && displaySubtitle.isEllipsized();
  }

  private void layoutReceiver (int width) {
    int top = Screen.dp(AVATAR_TOP) + rowDy();
    int size = Screen.dp(AVATAR);
    int left = Lang.rtl() ? width - Screen.dp(AVATAR_LEFT) - size : Screen.dp(AVATAR_LEFT);
    avatarReceiver.setBounds(left, top, left + size, top + size);
  }

  // Suslik: rows taller than the standard one keep their content centered, and may have a two-line subtitle and a dot.

  private int subtitleLines = 1;
  private boolean hasDot;

  public void setSubtitleLines (int lines) {
    if (this.subtitleLines != lines) {
      this.subtitleLines = lines;
      setTrimmedSubtitle();
    }
  }

  private boolean subtitleKeepsNewLines;

  /** Suslik: a line break in the subtitle starts its second line (a folder suggestion's reason under its folder). */
  public void setSubtitleKeepsNewLines (boolean keep) {
    if (this.subtitleKeepsNewLines != keep) {
      this.subtitleKeepsNewLines = keep;
      setTrimmedSubtitle();
    }
  }

  private TextColorSet titleColorSet = TextColorSets.Regular.NORMAL;

  /** A title in another theme colour (e.g. TextColorSets.Regular.NEUTRAL for an entry row). */
  public void setTitleColorSet (TextColorSet colorSet) {
    if (this.titleColorSet != colorSet) {
      this.titleColorSet = colorSet;
      setTrimmedTitle();
      invalidate();
    }
  }

  public void setHasDot (boolean hasDot) {
    if (this.hasDot != hasDot) {
      this.hasDot = hasDot;
      setTrimmedSubtitle();
      invalidate();
    }
  }

  private String sideText;
  private float sideTextWidth;

  /** Suslik: a short label at the right of the subtitle (a recording's length), in the time's style. */
  public void setSideText (@Nullable String text) {
    if (!StringUtils.equalsOrBothEmpty(this.sideText, text)) {
      this.sideText = StringUtils.isEmpty(text) ? null : text;
      this.sideTextWidth = this.sideText != null ? U.measureText(this.sideText, ChatView.getTimePaint()) : 0f;
      setTrimmedSubtitle();
      invalidate();
    }
  }

  private int[] suslikBars;

  /** Suslik: a small bar chart at the right of the subtitle (Graphs → Pulse: active days per month), or null. */
  public void setSuslikBars (@Nullable int[] bars) {
    if (java.util.Arrays.equals(this.suslikBars, bars)) return;
    this.suslikBars = bars != null && bars.length > 0 ? bars : null;
    setTrimmedSubtitle();
    invalidate();
  }

  private int suslikBarsRoom () {
    return suslikBars != null ? me.jagajaga.suslik.graphs.SusSparkline.width(suslikBars.length) + Screen.dp(12f) : 0;
  }

  private ProgressComponent suslikProgress;

  /** Suslik: Telegram X's progress circle before the subtitle (where a sending message's clock sits), e.g. a voice being named. */
  public void setSuslikProgress (boolean show) {
    if ((suslikProgress != null) == show) return;
    if (show) {
      suslikProgress = new ProgressComponent(org.thunderdog.challegram.tool.UI.getContext(getContext()), Screen.dp(6f));
      suslikProgress.setUseLargerPaint(Screen.dp(1.5f));
      suslikProgress.attachToView(this);
    } else {
      suslikProgress.detachFromView(this);
      suslikProgress.performDestroy();
      suslikProgress = null;
    }
    setTrimmedTitle();
    setTrimmedSubtitle();
    invalidate();
  }

  private int suslikProgressRoom () {
    return suslikProgress != null ? Screen.dp(20f) : 0;
  }

  /** Avatar offset from the standard layout. */
  private int rowDy () {
    int height = getMeasuredHeight();
    return height > Screen.dp(ROW) ? (height - Screen.dp(ROW)) / 2 : 0;
  }

  /** Text offset: a second subtitle line takes space from above and below. */
  private int textDy () {
    int dy = rowDy();
    if (subtitleGrows && displaySubtitle != null) { // Suslik: the text block centred, however many lines it has
      return dy - (displaySubtitle.getLineCount() - 1) * subtitleLineHeight() / 2;
    }
    if (displaySubtitle != null && displaySubtitle.getLineCount() > 1) {
      dy -= (displaySubtitle.getLineCount() - 1) * subtitleLineHeight() / 2;
    }
    return dy;
  }

  public void setTime (String time) {
    if (!StringUtils.equalsOrBothEmpty(this.time, time)) {
      this.time = time;
      float newTimeWidth = U.measureText(time, ChatView.getTimePaint());
      if (this.timeWidth != newTimeWidth) {
        this.timeWidth = newTimeWidth;
        setTrimmedTitle();
      }
    }
  }

  public void setUnreadCount (int unreadCount, boolean muted, boolean animated) {
    counter.setCount(unreadCount, muted, animated);
  }

  public void setSubtitleIcon (int icon, @ColorId int color) {
    if (this.subtitleIcon != icon || this.subtitleIconColorId != color) {
      this.subtitleIconColorId = color;
      if (this.subtitleIcon != icon) {
        boolean prevHadIcon = subtitleIcon != 0;
        this.subtitleIcon = icon;
        this.subtitleIconDrawable = getSparseDrawable(icon, ColorId.NONE);
        boolean nowHasIcon = icon != 0;
        if (prevHadIcon != nowHasIcon) {
          setTrimmedSubtitle();
        }
      }
      invalidate();
    }
  }

  public void setIsOnline (boolean isOnline) {
    int flags = BitwiseUtils.setFlag(this.flags, FLAG_ONLINE, isOnline);
    if (this.flags != flags) {
      this.flags = flags;
      invalidate();
    }
  }

  public void setIsSecret (boolean isSecret) {
    int flags = BitwiseUtils.setFlag(this.flags, FLAG_SECRET, isSecret);
    if (this.flags != flags) {
      this.flags = flags;
      setTrimmedTitle();
      invalidate();
    }
  }

  public void setNoSubtitle (boolean noSubtitle) {
    int flags = BitwiseUtils.setFlag(this.flags, FLAG_NO_SUBTITLE, noSubtitle);
    if (this.flags != flags) {
      this.flags = flags;
      invalidate();
    }
  }

  public void setAvatar (ImageFile avatar, AvatarPlaceholder.Metadata avatarPlaceholderMetadata) {
    if (avatar != null) {
      avatarReceiver.requestSpecific(tdlib, avatar, AvatarReceiver.Options.NONE);
    } else {
      avatarReceiver.requestPlaceholder(tdlib, avatarPlaceholderMetadata, AvatarReceiver.Options.NONE);
    }
  }

  public void setEmojiStatus (@Nullable TdApi.User user) {
    emojiStatusHelper.updateEmoji(user, new TextColorSetOverride(TextColorSets.Regular.NORMAL) {
      @Override
      public long mediaTextComplexColor () {
        return Theme.newComplexColor(true, ColorId.iconActive);
      }
    });
    setTrimmedTitle();
  }

  public void setTitle (CharSequence title) {
    setTitle(title, null);
  }

  public void setTitle (CharSequence title, @Nullable Highlight titleHighlight) {
    setTitle(FormattedText.valueOf(this, title, null), titleHighlight);
  }

  public void setTitle (FormattedText title, @Nullable Highlight titleHighlight) {
    if (!FormattedText.equals(this.title, title) || !Highlight.equals(this.titleHighlight, titleHighlight)) {
      this.title = title;
      this.titleHighlight = titleHighlight;
      this.flags = BitwiseUtils.setFlag(flags, FLAG_FAKE_TITLE, title != null && Text.needFakeBold(title.toString()));
      setTrimmedTitle();
    }
  }

  private void setTrimmedTitle () {
    int width = getMeasuredWidth();
    float avail = width - Screen.dp(TEXT_LEFT) - Screen.dp(PAD_RIGHT);
    if (timeWidth != 0) {
      avail -= timeWidth + ChatView.getTimePaddingLeft();
    }
    if ((flags & FLAG_SECRET) != 0) {
      avail -= Screen.dp(15f);
    }
    avail -= counter.getScaledWidth(Screen.dp(8f) + Screen.dp(23f));
    if (emojiStatusHelper.needDrawEmojiStatus()) {
      avail -= emojiStatusHelper.getWidth() + Screen.dp(6);
    }
    if (avail <= 0 || title == null || title.isEmpty()) {
      displayTitle = null;
      return;
    }
    this.displayTitle = new Text.Builder(
      title,
      (int) avail,
      Paints.robotoStyleProvider(me.jagajaga.suslik.ui.glass.Expressive.TITLE_SP),
      titleColorSet,
      null
    ).singleLine()
     .highlight(titleHighlight)
     .allBold()
     .ignoreNewLines()
     .ignoreContinuousNewLines()
     .viewProvider(new SingleViewProvider(this))
     .noClickable()
     .build();
  }

  public void setSubtitle (FormattedText subtitle, @Nullable Highlight subtitleHighlight) {
    if (!FormattedText.equals(this.subtitle, subtitle) || !Highlight.equals(this.subtitleHighlight, subtitleHighlight)) {
      this.subtitle = subtitle;
      this.subtitleHighlight = subtitleHighlight;
      setTrimmedSubtitle();
      if (subtitleGrows) requestLayout();
    }
  }

  public void setSubtitle (TdApi.FormattedText subtitle, @Nullable Highlight highlight) {
    setSubtitle(FormattedText.valueOf(this, subtitle, null), highlight);
  }

  public void setSubtitle (CharSequence subtitle) {
    setSubtitle(subtitle, null);
  }

  public void setSubtitle (CharSequence subtitle, @Nullable Highlight subtitleHighlight) {
    setSubtitle(FormattedText.valueOf(this, subtitle, null), subtitleHighlight);
  }

  private void setTrimmedSubtitle () {
    int width = getMeasuredWidth();
    float avail = width - Screen.dp(TEXT_LEFT) - Screen.dp(PAD_RIGHT);
    if (subtitleIcon != 0) {
      avail -= Screen.dp(18f);
    }
    avail -= counter.getScaledWidth(Screen.dp(8f) + Screen.dp(23f));
    avail -= suslikProgressRoom(); // Suslik
    if (hasDot) {
      avail -= Screen.dp(20f);
    }
    if (sideText != null) {
      avail -= sideTextWidth + Screen.dp(12f);
    }
    avail -= suslikBarsRoom(); // Suslik

    if (avail <= 0 || subtitle == null || subtitle.isEmpty()) {
      this.displaySubtitle = null;
      subtitleMediaReceiver.clear();
      return;
    }

    Text.Builder subtitleBuilder = new Text.Builder(
      subtitle,
      (int) avail,
      Paints.robotoStyleProvider(me.jagajaga.suslik.ui.glass.Expressive.LINE_SP),
      TextColorSets.Regular.LIGHT,
      (text, specificMedia) -> {
        if (this.displaySubtitle == text) {
          if (!text.invalidateMediaContent(subtitleMediaReceiver, specificMedia)) {
            text.requestMedia(subtitleMediaReceiver);
          }
        }
      }
    );
    if (subtitleLines > 1) {
      subtitleBuilder.maxLineCount(subtitleLines);
    } else {
      subtitleBuilder.singleLine();
    }
    this.displaySubtitle = subtitleBuilder
     .highlight(subtitleHighlight)
     .textFlags(Text.FLAG_ELLIPSIZE_NEWLINE)
     .ignoreContinuousNewLines()
     .ignoreNewLines(!subtitleKeepsNewLines) // Suslik
     .viewProvider(new SingleViewProvider(this))
     .noClickable()
     .build();
    this.displaySubtitle.requestMedia(subtitleMediaReceiver);
    if (subtitleGrows && !isInLayout()) requestLayout(); // Suslik: its height follows its lines
  }

  @Override
  public void getTargetBounds (View targetView, Rect outRect) {
    if (displayTitle != null) {
      int titleLeft = Screen.dp(TEXT_LEFT);
      int titleTop = Screen.dp(TITLE_TOP);
      Paint.FontMetricsInt fm = ChatView.getTitlePaint((flags & FLAG_FAKE_TITLE) != 0).getFontMetricsInt();
      int titleBottom = titleTop + U.getLineHeight(fm);
      int titleWidth = displayTitle.getWidth();
      outRect.set(titleLeft, titleTop, titleLeft + titleWidth, titleBottom);
    }
  }

  @Override
  protected void onDraw (Canvas c) {
    if (removeHelper != null) {
      removeHelper.save(c);
    }

    final int width = getMeasuredWidth();
    final boolean rtl = Lang.rtl();

    layoutReceiver(width);

    if (avatarReceiver.needPlaceholder()) {
      avatarReceiver.drawPlaceholder(c);
    }
    avatarReceiver.draw(c);
    final float checkFactor = checkBoxHelper != null ? checkBoxHelper.getCheckFactor() : 0f;
    if (checkFactor > 0f) {
      DrawAlgorithms.drawSimplestCheckBox(c, avatarReceiver, checkFactor);
    }
    boolean noSubtitle = BitwiseUtils.hasFlag(flags, FLAG_NO_SUBTITLE);
    int titleLeft = Screen.dp(TEXT_LEFT);
    int titleTop;
    if (noSubtitle) {
      titleTop = (getHeight() - displayTitle.getHeight()) / 2;
    } else {
      titleTop = Screen.dp(TITLE_TOP) + textDy();
    }
    if (displayTitle != null) {
      boolean isSecret = (flags & FLAG_SECRET) != 0;
      Paint paint = ChatView.getTitlePaint((flags & FLAG_FAKE_TITLE) != 0);
      if (isSecret) {
        Drawables.drawRtl(c, Icons.getSecureDrawable(), titleLeft - Screen.dp(6f), titleTop - Screen.dp(1f), Paints.getGreenPorterDuffPaint(), width, rtl);
        titleLeft += Screen.dp(15f);
        paint.setColor(Theme.getColor(ColorId.textSecure));
      }
      displayTitle.draw(c, titleLeft, titleTop);
      titleLeft += displayTitle.getWidth();
    }
    emojiStatusHelper.draw(c, titleLeft + Screen.dp(6), titleTop);
    if (!noSubtitle) {
      if (displaySubtitle != null) {
        int subtitleLeft = Screen.dp(TEXT_LEFT);
        if (subtitleIcon != 0) {
          subtitleLeft += Screen.dp(20f);
        }
        subtitleLeft += suslikProgressRoom(); // Suslik
        int subtitleTop = Screen.dp(SUBTITLE_TOP) + textDy();
        TextColorSet colorSet = BitwiseUtils.hasFlag(flags, FLAG_ONLINE) ? TextColorSets.Regular.NEUTRAL : null;
        displaySubtitle.draw(c, subtitleLeft, subtitleTop, colorSet, 1f, subtitleMediaReceiver);
      }
      if (subtitleIcon != 0) {
        // Suslik: on the subtitle's first line, wherever the row's height and the subtitle's lines put it (textDy)
        Drawables.drawRtl(c, subtitleIconDrawable, Screen.dp(TEXT_LEFT), Screen.dp(SUBTITLE_TOP) - Screen.dp(subtitleIcon == R.drawable.baseline_call_missed_18 ? 0f : 1f) + textDy(), PorterDuffPaint.get(subtitleIconColorId), width, rtl);
      }
    }
    if (time != null) {
      c.drawText(time, rtl ? Screen.dp(PAD_RIGHT) : width - Screen.dp(PAD_RIGHT) - timeWidth, Screen.dp(TITLE_TOP + 13.5f) + textDy(), ChatView.getTimePaint());
    }
    if (sideText != null) {
      float sideY = Screen.dp(SUBTITLE_TOP) + textDy() + (displaySubtitle != null && displaySubtitle.getLineCount() > 1 ? subtitleLineHeight() / 2f : 0) + Screen.dp(13f);
      c.drawText(sideText, rtl ? Screen.dp(PAD_RIGHT) : width - Screen.dp(PAD_RIGHT) - sideTextWidth, sideY, ChatView.getTimePaint());
    }
    if (suslikBars != null && !noSubtitle) { // Suslik: on the subtitle's first line, at the right
      float bottom = Screen.dp(SUBTITLE_TOP) + textDy() + Screen.dp(14f);
      me.jagajaga.suslik.graphs.SusSparkline.draw(c, suslikBars, rtl ? Screen.dp(PAD_RIGHT) + me.jagajaga.suslik.graphs.SusSparkline.width(suslikBars.length) : width - Screen.dp(PAD_RIGHT), bottom);
    }
    if (hasDot) {
      float dotX = rtl ? Screen.dp(PAD_RIGHT) + Screen.dp(5f) : width - Screen.dp(PAD_RIGHT) - Screen.dp(5f);
      c.drawCircle(dotX, Screen.dp(SUBTITLE_TOP + 9f) + textDy() + (displaySubtitle != null && displaySubtitle.getLineCount() > 1 ? subtitleLineHeight() / 2f : 0), Screen.dp(4.5f), Paints.fillingPaint(Theme.getColor(ColorId.badge)));
    }

    if (suslikProgress != null && !noSubtitle) { // Suslik: in the subtitle's first line, before its text
      int size = Screen.dp(14f);
      int left = rtl ? width - Screen.dp(TEXT_LEFT) - size : Screen.dp(TEXT_LEFT);
      int top = Screen.dp(SUBTITLE_TOP) + textDy() + Screen.dp(2f);
      suslikProgress.setBounds(left, top, left + size, top + size);
      suslikProgress.draw(c);
    }
    counter.draw(c, rtl ? Screen.dp(PAD_RIGHT) + Screen.dp(11.5f) : width - Screen.dp(PAD_RIGHT) - Screen.dp(11.5f), getMeasuredHeight() / 2f, rtl ? Gravity.LEFT : Gravity.RIGHT, 1f);

    if (removeHelper != null) {
      removeHelper.restore(c);
      removeHelper.draw(c);
    }
  }

  // Found chat

  private TGFoundChat lastChat;
  private boolean needStatusUiUpdates;

  private void addListeners (@NonNull TdApi.Chat chat, boolean add, boolean needStatusUiUpdates) {
    if (add) {
      tdlib.listeners().subscribeToChatUpdates(chat.id, this);
      tdlib.listeners().subscribeToSettingsUpdates(chat.id, this);
    } else {
      tdlib.listeners().unsubscribeFromChatUpdates(chat.id, this);
      tdlib.listeners().unsubscribeFromSettingsUpdates(chat.id, this);
    }
    switch (chat.type.getConstructor()) {
      case TdApi.ChatTypePrivate.CONSTRUCTOR:
      case TdApi.ChatTypeSecret.CONSTRUCTOR: {
        if (add) {
          this.needStatusUiUpdates = needStatusUiUpdates;
          tdlib.cache().subscribeToUserUpdates(TD.getUserId(chat.type), this);
        } else {
          tdlib.cache().unsubscribeFromUserUpdates(TD.getUserId(chat.type), this);
        }
        break;
      }
      case TdApi.ChatTypeSupergroup.CONSTRUCTOR: {
        if (add) {
          tdlib.cache().subscribeToSupergroupUpdates(ChatId.toSupergroupId(chat.id), this);
        } else {
          tdlib.cache().unsubscribeFromSupergroupUpdates(ChatId.toSupergroupId(chat.id), this);
        }
        break;
      }
      case TdApi.ChatTypeBasicGroup.CONSTRUCTOR: {
        if (add) {
          tdlib.cache().subscribeToGroupUpdates(ChatId.toBasicGroupId(chat.id), this);
        } else {
          tdlib.cache().unsubscribeFromGroupUpdates(ChatId.toBasicGroupId(chat.id), this);
        }
        break;
      }
    }
  }

  @Override
  public void onNotificationSettingsChanged (TdApi.NotificationSettingsScope scope, TdApi.ScopeNotificationSettings settings) {
    // TODO update?
  }

  @Override
  public void onNotificationSettingsChanged (long chatId, TdApi.ChatNotificationSettings settings) {
    updateChat(chatId);
  }

  private void addListeners (long userId, boolean add, boolean needStatusUiUpdates) {
    if (add) {
      this.needStatusUiUpdates = needStatusUiUpdates;
      tdlib.cache().subscribeToUserUpdates(userId, this);
    } else {
      tdlib.cache().unsubscribeFromUserUpdates(userId, this);
    }
  }

  private void setChatImpl (@Nullable TGFoundChat chat) {
    if (lastChat != null) {
      if (lastChat.getChat() != null) {
        addListeners(lastChat.getChat(), false, needStatusUiUpdates);
      } else if (lastChat.getUserId() != 0) {
        addListeners(lastChat.getUserId(), false, needStatusUiUpdates);
      }
    }
    this.lastChat = chat;
    this.flags = BitwiseUtils.setFlag(flags, FLAG_SELF_CHAT, chat != null && chat.isSelfChat());
    if (chat != null) {
      long chatId = 0;
      setIsSecret(chat.isSecret());
      if (chat.getChat() != null) {
        addListeners(chat.getChat(), true, !chat.isGlobal());
        chatId = chat.getChat().id;
      } else if (chat.getUserId() != 0) {
        addListeners(lastChat.getUserId(), true, !chat.isGlobal());
        chatId = ChatId.fromUserId(lastChat.getUserId());
      }
      setPreviewChatId(chat.getList(), chatId, null);
    } else {
      setPreviewChatId(null, 0, null);
    }
  }

  public void setChat (@Nullable TGFoundChat chat) {
    if (chat == lastChat) {
      return;
    }
    if (lastMessage != null) {
      setMessageImpl(null);
    }
    setChatImpl(chat);
    if (chat != null) {
      updateChat(false);
    }
  }

  private void updateChat (boolean update) {
    if (update) {
      lastChat.updateChat();
    }
    setTitle(lastChat.getTitle(), lastChat.getTitleHighlight());
    setEmojiStatus(lastChat.getChat() != null ? tdlib.chatUser(lastChat.getChat()) : (lastChat.getUserId() != 0 ? tdlib.cache().user(lastChat.getUserId()) : null));
    updateSubtitle();
    lastChat.requestAvatar(avatarReceiver, AvatarReceiver.Options.SHOW_ONLINE);
    setTime(null);
    setUnreadCount(lastChat.getUnreadCount(), !lastChat.notificationsEnabled(), update);
  }

  private void updateSubtitle () {
    if (lastChat != null) {
      if (StringUtils.isEmpty(lastChat.getForcedSubtitle())) {
        final long userId = lastChat.getUserId();
        if (lastChat.isGlobal()) {
          setSubtitle(lastChat.getUsername(), lastChat.getUsernameHighlight());
        } else {
          CharSequence subtitle = (userId != 0 ? tdlib.status().getPrivateChatSubtitle(userId) : tdlib.status().chatStatus(lastChat.getId()));
          if (lastChat.needForceUsername()) {
            String username = userId != 0 ? tdlib.cache().userUsername(userId) : tdlib.chatUsername(lastChat.getId());
            if (!StringUtils.isEmpty(username)) {
              subtitle = new SpannableStringBuilder(subtitle).insert(0, "@" + username + ", ");
            }
          }
          setSubtitle(subtitle);
          setNoSubtitle(StringUtils.isEmpty(subtitle)); // Suslik: a chat with the bot has none; centre the title
        }
        setIsOnline(!tdlib.isSelfUserId(userId) && tdlib.cache().isOnline(userId));
      } else {
        setSubtitle(lastChat.getForcedSubtitle());
        setIsOnline(false);
      }
      invalidate();
    }
  }

  // Update listeners

  private void updateChat (final long chatId) {
    tdlib.uiExecute(() -> {
      if (lastChat != null && lastChat.getId() == chatId) {
        updateChat(true);
      }
    });
  }

  @Override
  public void onChatTitleChanged (long chatId, String title) {
    updateChat(chatId);
  }

  @Override
  public void onChatPhotoChanged (long chatId, @Nullable TdApi.ChatPhotoInfo photo) {
    updateChat(chatId);
  }

  @Override
  public void onChatReadInbox (long chatId, long lastReadInboxMessageId, int unreadCount, boolean availabilityChanged) {
    updateChat(chatId);
  }

  @Override
  public void onChatMarkedAsUnread (long chatId, boolean isMarkedAsUnread) {
    updateChat(chatId);
  }

  @Override
  public void onUserUpdated (final TdApi.User user) {
    tdlib.uiExecute(() -> {
      if (lastChat != null && lastChat.getUserId() == user.id) {
        updateChat(true);
      }
    });
  }

  @Override
  public boolean needUserStatusUiUpdates () {
    return needStatusUiUpdates;
  }

  @Override
  @UiThread
  public void onUserStatusChanged (long userId, TdApi.UserStatus status, boolean uiOnly) {
    if (lastChat != null && lastChat.getUserId() == userId) {
      updateSubtitle();
    }
  }

  @Override
  public void onBasicGroupUpdated (final TdApi.BasicGroup basicGroup, boolean migratedToSupergroup) {
    updateSubtitleIfNeeded(ChatId.fromBasicGroupId(basicGroup.id));
  }

  @Override
  public void onBasicGroupFullUpdated (long basicGroupId, TdApi.BasicGroupFullInfo basicGroupFull) {
    updateSubtitleIfNeeded(ChatId.fromBasicGroupId(basicGroupId));
  }

  @Override
  public void onChatOnlineMemberCountChanged (long chatId, int onlineMemberCount) {
    updateSubtitleIfNeeded(chatId);
  }

  @Override
  public void onSupergroupUpdated (final TdApi.Supergroup supergroup) {
    updateSubtitleIfNeeded(ChatId.fromSupergroupId(supergroup.id));
  }

  @Override
  public void onSupergroupFullUpdated (final long supergroupId, TdApi.SupergroupFullInfo newSupergroupFull) {
    updateSubtitleIfNeeded(ChatId.fromSupergroupId(supergroupId));
  }

  private void updateSubtitleIfNeeded (long chatId) {
    tdlib.uiExecute(() -> {
      if (lastChat != null && lastChat.getChatId() == chatId) {
        updateSubtitle();
      }
    });
  }

  // Remove delegate

  private RemoveHelper removeHelper;

  @Override
  public void setRemoveDx (float dx) {
    if (removeHelper == null) {
      removeHelper = new RemoveHelper(this, R.drawable.baseline_delete_24);
    }
    removeHelper.setDx(dx);
  }

  @Override
  public void onRemoveSwipe () {
    if (removeHelper == null) {
      removeHelper = new RemoveHelper(this, R.drawable.baseline_delete_24);
    }
    removeHelper.onSwipe();
  }

  // Message

  private TGFoundMessage lastMessage;

  private void setMessageImpl (TGFoundMessage message) {
    if (lastMessage != null) {
      tdlib.listeners().unsubscribeFromChatUpdates(lastMessage.getChat().getId(), this);
    }
    lastMessage = message;
    if (message != null) {
      final long chatId = message.getChat().getId();
      setIsSecret(message.getChat().isSecret());
      setPreviewChatId(message.getChat().getList(), chatId, null, new MessageId(chatId, message.getId()), null);
      tdlib.listeners().subscribeToChatUpdates(chatId, this);
    } else {
      clearPreviewChat();
    }
  }

  public void setMessage (@Nullable TGFoundMessage foundMessage) {
    if (lastChat != null) {
      setChatImpl(null);
    } else if (lastMessage == foundMessage) {
      return;
    }
    setMessageImpl(foundMessage);
    if (foundMessage != null) {
      TdApi.Message message = foundMessage.getMessage();
      flags = BitwiseUtils.setFlag(flags, FLAG_SELF_CHAT, foundMessage.getChat().isSelfChat());
      setTime(Lang.timeOrDateShort(message.date, TimeUnit.SECONDS));
      TGFoundChat chat = foundMessage.getChat();
      setTitle(chat.getTitle(), chat.getTitleHighlight());
      setSubtitle(foundMessage.getText(), foundMessage.getHighlight());
      setUnreadCount(0, counter.isMuted(), false);
      TdApi.MessageSender sender = chat.getSenderId();
      setEmojiStatus(tdlib.chatUser(Td.getSenderId(sender)));
      avatarReceiver.requestMessageSender(tdlib, sender, AvatarReceiver.Options.NONE);
      invalidate();
    }
  }

  @Override
  public TdApi.Message getVisibleMessage () {
    return lastMessage != null ? lastMessage.getMessage() : null;
  }

  @Override
  public int getVisibleMessageFlags () {
    return TdlibMessageViewer.Flags.NO_SENSITIVE_SCREENSHOT_NOTIFICATION;
  }
}
