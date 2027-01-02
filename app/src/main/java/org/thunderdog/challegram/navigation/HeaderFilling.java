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
 * File created on 17/08/2015 at 19:33
 */
package org.thunderdog.challegram.navigation;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.TD;
import org.thunderdog.challegram.player.TGPlayerController;
import org.thunderdog.challegram.telegram.TGLegacyAudioManager;
import org.thunderdog.challegram.telegram.TGLegacyManager;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.telegram.TdlibContext;
import org.thunderdog.challegram.telegram.TdlibManager;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.tool.DrawAlgorithms;
import org.thunderdog.challegram.tool.Drawables;
import org.thunderdog.challegram.tool.Paints;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.PlaybackController;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.unsorted.Size;
import org.thunderdog.challegram.util.CounterPlaybackSpeedDrawableSet;
import org.thunderdog.challegram.util.text.Counter;
import org.thunderdog.challegram.util.text.Text;
import org.thunderdog.challegram.util.text.TextColorSet;
import org.thunderdog.challegram.util.text.TextColorSets;
import org.thunderdog.challegram.widget.PopupLayout;
import org.thunderdog.challegram.widget.ShadowView;

import java.util.concurrent.TimeUnit;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.util.ClickHelper;
import me.vkryl.core.BitwiseUtils;
import me.vkryl.core.ColorUtils;
import me.vkryl.core.MathUtils;
import me.vkryl.core.StringUtils;
import me.vkryl.core.lambda.Destroyable;
import tgx.td.Td;

public class HeaderFilling extends Drawable implements TGLegacyAudioManager.PlayListener, FactorAnimator.Target, TGPlayerController.TrackChangeListener, TGPlayerController.TrackListener, ClickHelper.Delegate, Destroyable, TGLegacyManager.EmojiLoadListener {
  private HeaderView headerView; // Header that holds the filling
  private final @Nullable NavigationController navigationController;

  // Filling

  private int color;

  private int width, height;
  private float fillingBottom;
  private float shadowTop;

  // private Paint bgPaint;

  private boolean isOutlineBig;
  private boolean outlineBigForced;

  // Player

  private static final int SECTION_AUDIO = 1 << 1;

  private Tdlib playingMessageTdlib;
  private TdApi.Message playingMessage;

  private float fillFactor;

  private float hideFactor;
  private float showFactor;
  private boolean showOngoingBar;
  private int ongoingSections;

  private Drawable forwardIcon;
  private final BoolAnimator speedIsActive;
  private final @Nullable Counter speedCounter;

  private int lastBarType;
  private int textLeft;
  private int playerTop, playerBottom;

  private boolean needOffsets;

  public void setNeedOffsets () {
    needOffsets = true;
  }

  private int getTopOffset () {
    return needOffsets ? headerView.getEffectiveTopOffset() : 0;
  }

  private final ClickHelper helper;

  public HeaderFilling (HeaderView parent, @Nullable NavigationController navigationController) {
    this.headerView = parent;
    this.navigationController = navigationController;

    if (headerView != null) {
      helper = new ClickHelper(this);
      helper.setNoSound(true);
    } else {
      helper = null;
    }

    this.fillFactor = 1f;

    this.forwardIcon = Drawables.get(parent.getResources(), R.drawable.baseline_fast_forward_24);
    this.speedIsActive = new BoolAnimator(0, (a, b, c, d) -> invalidate(), AnimatorUtils.DECELERATE_INTERPOLATOR, 180L);

    this.textLeft = Screen.dp(72f);

    if (navigationController != null) {
      this.speedCounter = new Counter.Builder()
        .noBackground()
        .allBold(true)
        .drawable(Drawables.get(R.drawable.baseline_playback_speed_x_5), 0, Gravity.LEFT)
        .setCustomTextPartBuilder(new CounterPlaybackSpeedDrawableSet())
        .textSize(13f)
        .colorSet(this::getSpeedCounterColor)
        .callback((a, b) -> invalidate())
        .build();

      TdlibManager.instance().player().addTrackChangeListener(this);
      updateSpeedCounter(TdlibManager.instance().player().getSpeed(), false);
    } else {
      this.speedCounter = null;
    }
    TGLegacyManager.instance().addEmojiListener(this);
  }

  private void updateSpeedCounter (int speed, boolean animated) {
    if (speedCounter != null) {
      speedIsActive.setValue(speed != TGPlayerController.PLAY_SPEED_NORMAL, animated);
      speedCounter.setCount(speed, false, PlaybackSpeedLayout.getSpeedText(speed), animated);
    }
  }

  private int getSpeedCounterColor () {
    return ColorUtils.fromToArgb(Theme.getColor(ColorId.icon), Theme.getColor(ColorId.iconActive), speedIsActive.getFloatValue());
  }

  @Override
  public void onEmojiUpdated (boolean isPackSwitch) {
    invalidateOngoingBar();
  }

  @Override
  public void performDestroy () {
    TGLegacyManager.instance().removeEmojiListener(this);
  }

  // Component stuff

  public int getExtraHeight () { // Called to get the extra height of the header
    return ShadowView.simpleBottomShadowHeight();
  }

  public void forceBigOutline (boolean isBig) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      if (outlineBigForced != isBig) {
        outlineBigForced = isBig;
        headerView.invalidateOutline();
      }
    }
  }

  public int getOutlineBottom () {
    return outlineBigForced ? Size.getHeaderPortraitSize() + Size.getMaximumHeaderSizeDifference() : isOutlineBig ? Math.min((int) fillingBottom, Size.getHeaderPortraitSize() + Size.getMaximumHeaderSizeDifference()) : Size.getHeaderPortraitSize();
  }

  public int getBottom () {
    return height + (int) (HeaderView.getPlayerSize() * showFactor);
  }

  public int getPlayerOffset () {
    return (int) (HeaderView.getPlayerSize() * showFactor);
  }

  public void setCollapsed (boolean collapsed) {
    if (collapsed) {
      if (showFactor != 0f) {
        hideFactor = 1f;
      }
      fillFactor = 0f;
    } else {
      hideFactor = 0f;
      fillFactor = 1f;
    }
    invalidate();
  }

  public void collapseFilling (float px) {
    boolean updated = false;
    if (showFactor != 0f || true) {
      if (px > playerBottom) {
        if (fillFactor != 1f || hideFactor != 0f) {
          fillFactor = 1f;
          hideFactor = 0f;
          updated = true;
        }
      } else {
        float x = px - playerTop;
        hideFactor = x <= 0 ? 1f : x >= HeaderView.getPlayerSize() ? 0f : 1f - (x / (float) HeaderView.getPlayerSize());

        if (px > fillingBottom) {
          fillFactor = 1f;
        } else {
          fillFactor = px / fillingBottom;
        }
        updated = true;
      }
    } else {
      if (px > fillingBottom) {
        if (fillFactor != 1f) {
          fillFactor = 1f;
          updated = true;
        }
      } else {
        fillFactor = px / fillingBottom;
        updated = true;
      }
    }
    if (updated) {
      invalidate();
    }
  }

  public void layout (int width, int height, float factor) { // Called during the layout
    this.width = width;
    trimText(lastTextPadding);
    layout(height, factor);
  }

  public void layout (int height, float factor) { // Called during the navigation animation
    height += getTopOffset();

    this.height = height;

    if (showFactor != 0f) {
      layoutOngoingBar();
    } else {
      fillingBottom = shadowTop = playerBottom = height;
      playerTop = playerBottom - Size.getHeaderPlayerSize();
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
      if (isOutlineBig) {
        if (factor <= .5f) {
          isOutlineBig = false;
          headerView.invalidateOutline();
        } else if (factor == 1f) {
          headerView.invalidateOutline();
        }
      } else {
        if (factor > .5f) {
          isOutlineBig = true;
          headerView.invalidateOutline();
        } else if (factor == 0f) {
          headerView.invalidateOutline();
        }
      }
    }
  }

  public void layout () {
    layoutOngoingBar();
    if (navigationController != null) {
      navigationController.applyPlayerOffset(showFactor, (float) HeaderView.getPlayerSize() * showFactor);
    }
  }

  private float playerAllowance = 1f;

  public void setPlayerAllowance (float allowance) {
    if (this.playerAllowance != allowance) {
      this.playerAllowance = allowance;
      layout();
      invalidate();
      UI.getContext(headerView.getContext()).getRoundVideoController().checkLayout();
    }
  }

  private void layoutOngoingBar () {
    playerBottom = height + (int) ((float) HeaderView.getPlayerSize() * (showFactor - MathUtils.clamp((float) (height - HeaderView.getSize(true)) / (float) Size.getHeaderSizeDifference(false))) * playerAllowance);
    playerTop = playerBottom - HeaderView.getPlayerSize();

    fillingBottom = height;
    shadowTop = Math.max(fillingBottom, playerBottom);
  }

  private float dropShadowAlpha = 1f;

  public void setShadowAlpha (float alpha) {
    if (this.dropShadowAlpha != alpha) {
      this.dropShadowAlpha = alpha;
      invalidate();
    }
  }

  public void setColor (int color) {
    this.color = color;
  }

  public int getColor () {
    return color;
  }

  private float radiusFactor;
  private int radiusColor;

  public void setRadiusFactor (float factor, int radiusColor) {
    this.radiusFactor = factor;
    this.radiusColor = radiusColor;
  }

  public void resetRadius () {
    this.radiusFactor = 0f;
    this.radiusColor = 0;
  }

  // Restoring the lost rect

  private boolean restoreRect;
  private float restorePixels;
  private int restoreColor;

  public void setRestorePixels (boolean restore, float pixels, int color) {
    this.restoreRect = restore;
    if (restore) {
      this.restorePixels = pixels;
      this.restoreColor = color;
      invalidate();
    }
  }

  public void restorePixels (float pixels) {
    if (this.restoreRect && this.restorePixels != pixels) {
      this.restorePixels = pixels;
      invalidate();
    }
  }

  // Drawing

  private boolean hasVisibleOngoingBar () {
    return showFactor != 0f && hideFactor != 1f && dropShadowAlpha != 0f;
  }

  @Override
  public void draw (@NonNull Canvas c) {
    if (restoreRect && restorePixels > 0) {
      if (Lang.rtl()) {
        c.drawRect(0, 0, restorePixels, fillingBottom, Paints.fillingPaint(restoreColor));
      } else {
        c.drawRect(width - restorePixels, 0, width, fillingBottom, Paints.fillingPaint(restoreColor));
      }
    }
    if (hasVisibleOngoingBar()) {
      drawOngoingBar(c);
    }
    me.jagajaga.suslik.ui.glass.GlassLiveBlur glassBlur = headerView != null && headerView.isSuslikGlassBar() ? headerView.getSuslikGlassBlur() : null;
    boolean suslikClear = false;
    if (glassBlur == null || fillFactor != 1f || hideFactor != 0f) {
      // No frosted bar this frame: the pages draw all of their wallpaper again (see GlassLiveBlur.strip).
      if (headerView != null && headerView.getSuslikGlassBlur() != null) headerView.getSuslikGlassBlur().noBar();
    }
    if (glassBlur != null && fillFactor == 1f && hideFactor == 0f && glassBlur.record(c, (int) fillingBottom)) {
      // Suslik (design/mockups/liquid): a frosted glass bar over the content scrolling under it; no drop shadow.
      ViewController<?> current = navigationController != null ? navigationController.getCurrentStackItem() : null;
      float barAlpha = current != null ? current.getSuslikGlassBarAlpha() : 1f;
      glassBlur.drawBar(c, width, (int) fillingBottom, color, barAlpha);
      suslikClear = true; // a bar, or the top frost of a chat, runs up under the status icons
    } else if (headerView != null && headerView.isSuslikGlassBar() && fillFactor == 1f && hideFactor == 0f) {
      // The screen sits under the header but no blur could be recorded (paused after a hang, no hardware canvas): an
      // opaque bar, never the content sharp under the header.
      c.drawRect(0f, 0f, width, fillingBottom, Paints.fillingPaint(me.jagajaga.suslik.ui.glass.Glass.barOpaque(color)));
      suslikClear = me.jagajaga.suslik.ui.glass.DeepGlass.on(); // one bar up to the top of the screen, no darker strip behind the status icons
    } else if (fillFactor == 1f && hideFactor == 0f) {
      c.drawRect(0f, 0f, width, fillingBottom, Paints.fillingPaint(color));
      if (radiusFactor != 0f && radiusColor != 0) {
        c.save();
        c.clipRect(0, 0, width, fillingBottom);
        float radius = (float) Math.sqrt(width * width + fillingBottom * fillingBottom) * .5f;
        float startX = Lang.rtl() ? Screen.dp(49f) / 2 - Screen.dp(3f) - Screen.dp(5f) : width - Screen.dp(49f) / 2 + Screen.dp(3f) + Screen.dp(5f);
        float endX = width / 2;
        float x = startX + (endX - startX) * radiusFactor;
        float y = headerView.getEffectiveTopOffset() + HeaderView.getSize(false) / 2 + Screen.dp(2f);
        c.drawCircle(x, y, radius * radiusFactor, Paints.fillingPaint(ColorUtils.alphaColor(.35f + .65f * radiusFactor, radiusColor)));
        // c.drawCircle(startX, y, Screen.dp(2f), Paints.fillingPaint(0xaaff0000));
        c.restore();
      }
      if (!me.jagajaga.suslik.ui.glass.DeepGlass.on()) ShadowView.drawDropShadow(c, 0, width, (int) shadowTop, dropShadowAlpha);
    } else {
      if (fillFactor == 1f) {
        c.drawRect(0f, 0f, width, fillingBottom, Paints.fillingPaint(color));
      } else {
        c.drawRect(0f, 0f, width, fillingBottom * fillFactor, Paints.fillingPaint(color));
      }
    }
    if (!suslikClear && fillFactor == 1f && hideFactor == 0f && me.jagajaga.suslik.ui.glass.DeepGlass.on()) {
      suslikClear = true; // glass off: the opaque bar runs under the status icons too
    }
    if (!suslikClear && navigationController != null && me.jagajaga.suslik.ui.glass.Glass.on()) {
      // A cover (recording, person) runs up under the status icons too, as in the mockups.
      ViewController<?> cur = navigationController.getCurrentStackItem();
      suslikClear = cur != null && cur.getSuslikGlassCover() >= .5f;
    }
    suslikStatusClear(suslikClear);
    if (navigationController != null) {
      ViewController<?> current = navigationController.getCurrentStackItem();
      if (current != null) {
        current.drawTransform(c, width, (int) fillingBottom);
      }
    }
    /*if (needStatusBar) {
      final int offset = getTopOffset();
      if (navigationController == null && offset > 0) {
        c.drawRect(0, 0, width, offset, Paints.fillingPaint(Theme.getColor(ColorId.statusBar)));
      }
    }*/
  }

  private boolean suslikStatusClear;

  /** Suslik: tells the status bar strip whether the frosted bar runs up under it (clear) or not. */
  private void suslikStatusClear (boolean clear) {
    if (suslikStatusClear != clear && headerView != null) {
      suslikStatusClear = clear;
      org.thunderdog.challegram.tool.UI.getContext(headerView.getContext()).setSuslikStatusClear(clear);
    }
  }

  private void invalidate () {
    // invalidateSelf();
    headerView.invalidate();
  }

  private void invalidateOngoingBar () {
    // invalidateSelf();
    headerView.invalidate(0, playerTop, width, playerBottom);
  }

  private boolean isCurrentSection (int section) {
    return (ongoingSections & section) != 0 || (!showOngoingBar && lastBarType == section);
  }

  private boolean canBuildSection (int section) {
    int flags = this.ongoingSections & ~section;
    return section > flags;
  }

  private void drawOngoingBar (Canvas c) {
    int hide = (int) ((float) HeaderView.getPlayerSize() * hideFactor);
    int playerTop = this.playerTop - hide;
    int playerBottom = this.playerBottom - hide;
    float rectWidth;

    if (restoreRect && restorePixels > 0) {
      rectWidth = width - restorePixels;
    } else {
      rectWidth = width;
    }

    if (isCurrentSection(SECTION_AUDIO)) {
      drawOngoingAudio(c, playerTop, rectWidth, playerBottom);
    }
  }

  // Audio (new)

  private Tdlib currentTrackTdlib;
  private TdApi.Message currentTrack;

  @Override
  public void onTrackChanged (Tdlib tdlib, @Nullable TdApi.Message newTrack, int fileId, int state, float progress, boolean byUser) {
    boolean changedTrack = false;
    if (currentTrackTdlib != tdlib || currentTrack != newTrack) {
      if (currentTrack != null) {
        TdlibManager.instance().player().removeTrackListener(currentTrackTdlib, currentTrack, this);
      }
      currentTrack = newTrack;
      currentTrackTdlib = tdlib;
      changedTrack = true;
    }
    boolean isPlaying = state == TGPlayerController.STATE_PLAYING;
    TdApi.Message newMessage = newTrack != null && state != TGPlayerController.STATE_NONE ? newTrack : null;
    boolean updatePlay;
    if (this.playingMessageTdlib != tdlib || this.playingMessage != newMessage) {
      this.playingMessageTdlib = tdlib;
      this.playingMessage = newMessage;
      boolean show = newMessage != null;
      setShowOngoingSection(SECTION_AUDIO, show, true, false);
      updatePlay = show;
    } else {
      updatePlay = newTrack != null && TGPlayerController.compareTracks(newTrack, playingMessage);
    }
    if (updatePlay) {
      setIsPlaying(isPlaying, hasVisibleOngoingBar());
      if (changedTrack) {
        TdlibManager.instance().player().addTrackListener(tdlib, newTrack, this);
      }
    }
  }

  @Override
  public void onPlaybackSpeedChanged (int newSpeed) {
    UI.execute(() -> updateSpeedCounter(newSpeed, true));
  }

  @Override
  public void onTrackStateChanged (Tdlib tdlib, long chatId, long messageId, int fileId, int state) { }

  @Override
  public void onTrackPlayProgress (Tdlib tdlib, long chatId, long messageId, int fileId, float progress, long playPosition, long playDuration, boolean isBuffering) {
    if (currentTrack != null && !Td.isVideoNote(currentTrack.content)) {
      setSeekFactor(progress);
    }
  }

  // Audio

  public boolean playPause () {
    if (playingMessage != null) {
      TdlibManager.instance().player().playPauseMessage(playingMessageTdlib, playingMessage, null);
      return true;
    }
    return false;
  }

  public void openPlayer () {
    if (navigationController == null || playingMessageTdlib == null || playingMessage == null) {
      return;
    }
    if (!Td.isAudio(playingMessage.content)) {
      if (playingMessage.chatId == 0 || playingMessage.id == 0) {
        return;
      }

      final BaseActivity context = UI.getContext(navigationController.getContext());

      if (TD.isScheduled(playingMessage)) {
        playingMessageTdlib.ui().openScheduledMessage(new TdlibContext(context, playingMessageTdlib), playingMessage);
      } else {
        playingMessageTdlib.ui().openMessage(new TdlibContext(context, playingMessageTdlib), playingMessage, null);
      }

      return;
    }
    PlaybackController c = new PlaybackController(navigationController.getContext(), playingMessageTdlib);
    if (c.prepare() != -1) {
      navigationController.navigateTo(c);
    }
  }

  @Override
  public void onPlayPause (int fileId, boolean isPlaying, boolean isUpdate) {
    setIsPlaying(isPlaying, true);
  }

  @Override
  public boolean needPlayProgress (int fileId) {
    return true;
  }

  @Override
  public void onPlayProgress (int fileId, float progress, boolean isUpdate) {
    setSeekFactor(progress);
  }

  private float seekFactor;

  public void setSeekFactor (float seekFactor) { // 0f -> 1f length of the player seek
    if (this.seekFactor != seekFactor) {
      final int oldWidth = (int) ((float) width * this.seekFactor);
      this.seekFactor = seekFactor;
      final int newWidth = (int) ((float) width * seekFactor);
      if (oldWidth != newWidth) {
        invalidateOngoingBar();
      }
    }
  }

  private boolean isAudioPlaying;

  private static String buildPrivateTitle (Tdlib tdlib, TdApi.Message message) {
    String title;
    if (tdlib.isSelfSender(message)) {
      title = Lang.getString(R.string.FromYou);
    } else {
      title = tdlib.messageAuthor(message);
      if (StringUtils.isEmpty(title)) {
        title = Lang.getString(Td.isVideoNote(message.content) ? R.string.AttachRound : R.string.AttachAudio);
      }
    }
    return title;
  }

  private void buildAudio () {
    if (playPausePath == null) {
      playPausePath = new Path();
    }

    this.seekFactor = 0f;
    String title, subtitle;
    String fileName = null;
    boolean isVoice = false;

    if (playingMessage.content.getConstructor() != TdApi.MessageAudio.CONSTRUCTOR) {
      title = buildPrivateTitle(playingMessageTdlib, playingMessage);
      subtitle = TD.isScheduled(playingMessage) ? Lang.getString(R.string.ScheduledMessage) : playingMessage.date != 0 ? Lang.getRelativeTimestamp(playingMessage.date, TimeUnit.SECONDS, true, 5) : null; // TODO update
      isVoice = playingMessage.content.getConstructor() == TdApi.MessageVoiceNote.CONSTRUCTOR;
    } else {
      TdApi.Audio audio = ((TdApi.MessageAudio) playingMessage.content).audio;
      title = TD.getTitle(audio);
      subtitle = TD.getSubtitle(audio);
      fileName = audio.fileName;
    }

    if (title != null) {
      title = title.trim();
    }
    if (subtitle != null) {
      subtitle = subtitle.trim();
    }
    if (title != null && subtitle != null && title.length() > 0 && subtitle.length() > 0) {
      subtitle = isVoice && !TD.isScheduled(playingMessage) ? " " + subtitle : " — " + subtitle;
    }

    if (StringUtils.isEmpty(subtitle) && StringUtils.isEmpty(title) && fileName != null) {
      subtitle = fileName.trim();
    }

    setText(StringUtils.isEmpty(title) ? null : title, StringUtils.isEmpty(subtitle) ? null : subtitle, Screen.dp(67 + (SIZE + GAP) * 3 + OFFSET));
  }

  private void drawOngoingAudio (Canvas c, int playerTop, float rectWidth, int playerBottom) {
    if (restoreRect && restorePixels > 0) {
      c.drawRect(rectWidth, playerTop, width, playerBottom, Paints.fillingPaint(Theme.fillingColor()));
    }

    final int playerFillingColor = ColorUtils.alphaColor(dropShadowAlpha, Theme.fillingColor());

    c.drawRect(0, playerTop, rectWidth, playerBottom, Paints.fillingPaint(playerFillingColor));
    if (seekFactor != 0f) {
      c.drawRect(0, playerBottom - (Screen.dp(1f) + 1), (int) (width * seekFactor), playerBottom, Paints.fillingPaint(ColorUtils.alphaColor(dropShadowAlpha, Theme.getColor(ColorId.headerBarCallActive))));
    }

    if (speedCounter != null) {
      speedCounter.draw(c, getRightButtonCenter(width, 2), (playerBottom + playerTop) / 2f, Gravity.CENTER, 1f);
    }

    TdApi.File file = TD.getFile(playingMessage);
    DrawAlgorithms.drawPlayPause(c, getRightButtonCenter(width, 0), playerBottom - Size.getHeaderPlayerSize() / 2, Screen.dp(12f), playPausePath, playPauseDrawFactor, playPauseDrawFactor = playPauseFactor, file != null ? TD.getFileProgress(file) : 1f, ColorUtils.alphaColor(dropShadowAlpha, Theme.iconColor()));

    Drawables.draw(c, forwardIcon, getRightButtonLeft(width, 1), playerBottom - Size.getHeaderPlayerSize() / 2 - forwardIcon.getMinimumHeight() / 2, dropShadowAlpha == 1f ? Paints.getIconGrayPorterDuffPaint() : Paints.getPorterDuffPaint(ColorUtils.alphaColor(dropShadowAlpha, Theme.iconColor())));
    drawCloseIcon(c, playerTop, width, playerBottom, false);

    drawOngoingText(c, playerTop, rectWidth, playerBottom, Screen.dp(67f), null, 1f, 1f);
  }

  private void drawCloseIcon (Canvas c, int playerTop, float rectWidth, int playerBottom, boolean alignRight) {
    float cx = alignRight ? rectWidth - Screen.dp(50f) / 2 : Screen.dp(28f);
    DrawAlgorithms.drawMark(c, cx, playerTop + (playerBottom - playerTop) / 2, 1f, Screen.dp(9f), Paints.getProgressPaint(ColorUtils.alphaColor(dropShadowAlpha, Theme.iconColor()),  Screen.dp(2f)));
  }

  // Ongoing bar text

  private String title, subtitle;
  private Text trimmedTitle, trimmedSubtitle;

  private void setText (String title, String text, int textPadding) {
    boolean changed = lastTextPadding != 0 && lastTextPadding != textPadding;
    if (!StringUtils.equalsOrBothEmpty(this.title, title)) {
      this.title = title;
      changed = true;
    }
    if (!StringUtils.equalsOrBothEmpty(this.subtitle, text)) {
      this.subtitle = text;
      changed = true;
    }
    if (changed) {
      trimText(textPadding);
    }
  }

  private int lastTextPadding;

  private void trimText (int textPadding) {
    this.lastTextPadding = textPadding;
    trimTitle(textPadding);
    trimSubtitle(textPadding);
  }

  private void trimTitle (int padding) {
    if (width != 0) {
      final int availWidth = width - padding;
      this.trimmedTitle = !StringUtils.isEmpty(title) && availWidth > 0 ? new Text.Builder(title, availWidth, Paints.getTitleStyleProvider(), TextColorSets.Regular.NORMAL).singleLine().allBold().build() : null;
    }
  }

  private int getTitleWidth () {
    return (trimmedTitle != null ? trimmedTitle.getWidth() : 0);
  }

  private void trimSubtitle (int textPadding) {
    if (width != 0) {
      final int availWidth = width - textPadding - getTitleWidth();
      this.trimmedSubtitle = !StringUtils.isEmpty(subtitle) && availWidth > Screen.dp(16) ? new Text.Builder(subtitle, availWidth, Paints.getTitleStyleProvider(), TextColorSets.Regular.LIGHT).singleLine().build() : null;
    }
  }

  private void drawOngoingText (Canvas c, int playerTop, float rectWidth, int playerBottom, int textLeft, TextColorSet theme, float titleAlpha, float textAlpha) {
    int textTop = Screen.dp(9f);
    if (trimmedTitle != null) {
      trimmedTitle.draw(c, textLeft, playerTop + textTop, theme, titleAlpha * dropShadowAlpha);
    }
    if (trimmedSubtitle != null) {
      trimmedSubtitle.draw(c, textLeft + getTitleWidth(), playerTop + textTop, theme, textAlpha * dropShadowAlpha);
    }
  }

  // Audio play state

  private static final int ANIMATOR_PLAY_ID = 1;
  private FactorAnimator playAnimator;
  private Path playPausePath;
  private float playPauseFactor, playPauseDrawFactor = -1;

  public void setIsPlaying (boolean isPlaying, final boolean animated) {
    if (this.isAudioPlaying != isPlaying) {
      this.isAudioPlaying = isPlaying;
      final float toFactor = isPlaying ? 1f : 0f;
      if (animated) {
        if (playAnimator == null) {
          playAnimator = new FactorAnimator(ANIMATOR_PLAY_ID, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 160l, this.playPauseFactor);
        }
        playAnimator.animateTo(toFactor);
      } else {
        if (playAnimator != null) {
          playAnimator.forceFactor(toFactor);
        }
        setPlayPauseFactor(toFactor);
      }
    }
  }

  private void setPlayPauseFactor (float playPauseFactor) {
    if (this.playPauseFactor != playPauseFactor) {
      this.playPauseFactor = playPauseFactor;
      invalidateOngoingBar();
    }
  }

  public void setSeekAnimated (float seekTo, int duration) {
    setSeekFactor(seekTo);
  }

  // Suslik: no calls, so no call bar.

  // Show/hide ongoing bar

  private boolean isOngoingBarVisible () {
    return showFactor > 0f && shadowTop > fillingBottom && hideFactor < 1f;
  }

  private static final int ANIMATOR_SHOW_ID = 0;
  private FactorAnimator barShowAnimator;

  private void setShowOngoingSection (int section, boolean isShowing, boolean needRebuild, boolean force) {
    if (BitwiseUtils.hasFlag(ongoingSections, section) != isShowing) {
      this.ongoingSections = BitwiseUtils.setFlag(ongoingSections, section, isShowing);
      if (isShowing) {
        if (canBuildSection(section)) {
          lastBarType = section;
          buildSection(section);
        }
      }/* else if ((ongoingSections & SECTION_LOCATION) != 0) {
        buildLocation();
      }*/ else if ((ongoingSections & SECTION_AUDIO) != 0) {
        buildAudio();
      }
      if (isShowing || ongoingSections != 0) {
        invalidateOngoingBar();
      }
      showHideAnimated(ongoingSections != 0, force);
    } else {
      if (needRebuild) {
        buildSection(section);
      }
      invalidateOngoingBar();
    }
  }

  private void buildSection (int section) {
    switch (section) {
      /*case SECTION_LOCATION:
        buildLocation();
        break;*/
      case SECTION_AUDIO:
        buildAudio();
        break;
    }
  }

  private void showHideAnimated (boolean show, boolean force) {
    if (this.showOngoingBar != show) {
      this.showOngoingBar = show;

      if (force) {
        setShowFactor(show ? 1f : 0f);
        return;
      }

      ViewController<?> c = navigationController != null ? navigationController.getCurrentStackItem() : null;
      boolean allowAnimation = c != null && !c.usePopupMode();
      final float toFactor = show ? 1f : 0f;
      if (allowAnimation) {
        if (barShowAnimator == null) {
          barShowAnimator = new FactorAnimator(ANIMATOR_SHOW_ID, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 200l, this.showFactor);
        }
        barShowAnimator.animateTo(toFactor);
      } else {
        if (barShowAnimator != null) {
          barShowAnimator.forceFactor(toFactor);
        }
        setShowFactor(toFactor);
      }
    } else if (showOngoingBar) {
      invalidate();
    }
  }

  private void setShowFactor (float playerFactor) {
    if (this.showFactor != playerFactor) {
      this.showFactor = playerFactor;
      layout();
      invalidate();

      UI.getContext(headerView.getContext()).getRoundVideoController().checkLayout();
    }
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    switch (id) {
      case ANIMATOR_SHOW_ID: {
        setShowFactor(factor);
        break;
      }
      case ANIMATOR_PLAY_ID: {
        setPlayPauseFactor(factor);
        break;
      }
    }
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) { }

  // Touch processing

  private float touchDownX, touchDownY;
  private float playbackOffsetY;

  private void performSoundFeedback () {
    if (headerView != null) {
      headerView.playSoundEffect(SoundEffectConstants.CLICK);
    }
  }

  public boolean onTouchEvent (MotionEvent e) {
    return helper != null && helper.onTouchEvent(headerView, e);
  }

  @Override
  public boolean needClickAt (View view, float x, float y) {
    touchDownX = x;
    touchDownY = y;
    return (navigationController == null || !navigationController.isAnimating()) && (showOngoingBar || showFactor != 0f) && dropShadowAlpha != 0f && hideFactor != 1f && !(y < playerTop) && !(y > playerBottom) && !(y <= fillingBottom);
  }

  @Override
  public boolean needLongPress (float x, float y) {
    if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
      int rIndex = getRightButtonIndex(width, x);
      return rIndex == 2;
    }
    return false;
  }

  @Override
  public boolean onLongPressRequestedAt (View view, float x, float y) {
    if (needLongPress(x, y) && playbackSpeedLayout == null) {
      showPlaybackSpeedPicker(x, y);
      return true;
    }
    return false;
  }

  @Override
  public void onLongPressMove (View view, MotionEvent e, float x, float y, float startX, float startY) {
    if (playbackSpeedLayout != null) {
      playbackSpeedLayout.processTouchEvent(MotionEvent.ACTION_MOVE, x, y, playbackOffsetY, true);
    }
  }

  @Override
  public void onLongPressFinish (View view, float x, float y) {
    if (playbackSpeedLayout != null) {
      playbackSpeedLayout.processTouchEvent(MotionEvent.ACTION_UP, x, y, playbackOffsetY, true);
    }
  }

  @Override
  public void onLongPressCancelled (View view, float x, float y) {
    if (playbackSpeedLayout != null) {
      playbackSpeedLayout.processTouchEvent(MotionEvent.ACTION_CANCEL, x, y, playbackOffsetY, true);
    }
  }

  @Override
  public void onClickAt (View view, float x, float y) {
    final boolean isAudio = BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO);
    int rIndex = getRightButtonIndex(width, x);

    int buttonSize = Screen.dp(52f);
    if (!isAudio && x <= width && x >= width - buttonSize - Screen.dp(24f)) {
      int index = x >= width - buttonSize ? 0 : (int) (width - x - buttonSize) / Screen.dp(24f) + 1;
      onRightClick(index);
    } else if (isAudio && x <= width && rIndex <= 2) {
      onRightClick(rIndex);
    } else if (x >= 0 && x <= buttonSize) {
      onLeftClick();
    } else {
      onBarClick();
    }
  }

  @Override
  public void onClickTouchMove (View view, float x, float y) {
    if (playbackSpeedLayout == null && !helper.inLongPress()){
      final float dx = x - touchDownX;
      final float dy = y - touchDownY;
      if (Math.hypot(dx, dy) > ViewConfiguration.get(view.getContext()).getScaledTouchSlop() * 1.77f && dy > 0 && Math.abs(dy) > Math.abs(dx) && needLongPress(touchDownX, touchDownY)) {
        if (onLongPressRequestedAt(view, touchDownX, touchDownY)) {
          helper.onLongPress(view, x, y);
        }
      }
    }
  }

  private boolean onRightClick (int index) {
    /*if (U.getFlag(ongoingSections, SECTION_LOCATION)) {
      stopAllLiveLocations();
    } else*/
    switch (index) {
      case 0: { // play/pause or mute/unute
        performSoundFeedback();
        if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
          if (!playPause()) {
            openPlayer();
          }
        }
        return true;
      }
      case 1: {
        if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
          TdlibManager.instance().player().playNextMessageInQueue();
          return true;
        }
        break;
      }
      case 2: {
        if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
          onPlaybackSpeedClick();
          return true;
        }
        break;
      }
    }
    return false;
  }

  private void onLeftClick () {
   /* if (U.getFlag(ongoingSections, SECTION_LOCATION)) {
      // Do nothing
    } else*/
   performSoundFeedback();
   if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
      TdlibManager.instance().player().stopPlayback(true);
    }
  }

  private void onBarClick () {
    /*if (U.getFlag(ongoingSections, SECTION_LOCATION)) {
      openLiveLocationList();
    } else*/
    performSoundFeedback();
    if (BitwiseUtils.hasFlag(ongoingSections, SECTION_AUDIO)) {
      openPlayer();
    }
  }

  // Drawable utils

  @Override
  public void setAlpha (int alpha) { }

  @Override
  public void setColorFilter (ColorFilter colorFilter) { }

  @Override
  @SuppressWarnings("deprecation")
  public int getOpacity () {
    return PixelFormat.UNKNOWN;
  }



  private static final int SIZE = 24;
  private static final int OFFSET = 12;
  private static final int GAP = 8;

  private static int getRightButtonIndex (int width, float x) {
    return Math.max(0, ((int) (width - x - Screen.dp(OFFSET - GAP / 2f))) / Screen.dp(SIZE + GAP));
  }

  private static int getRightButtonLeft (int width, int index) {
    return width - Screen.dp(OFFSET + SIZE * (index + 1) + GAP * index);
  }

  private static int getRightButtonRight (int width, int index) {
    return getRightButtonLeft(width, index) + Screen.dp(SIZE);
  }

  private static int getRightButtonCenter (int width, int index) {
    return getRightButtonLeft(width, index) + Screen.dp(SIZE / 2f);
  }


  // Playback Speed

  private void onPlaybackSpeedClick () {
    final int speed = TdlibManager.instance().player().getSpeed();
    final boolean isVideo = TdlibManager.instance().player().isPlayingRoundVideo();

    if (speed < 100) {
      TdlibManager.instance().player().setPlaybackSpeed(100);
      showPlaybackTooltip(isVideo ? R.string.PlaybackSpeedHintVideo100 : R.string.PlaybackSpeedHintAudio100);
    } else if (speed < 150) {
      TdlibManager.instance().player().setPlaybackSpeed(150);
      showPlaybackTooltip(isVideo ? R.string.PlaybackSpeedHintVideo150 : R.string.PlaybackSpeedHintAudio150);
    } else if (speed < 200) {
      TdlibManager.instance().player().setPlaybackSpeed(200);
      showPlaybackTooltip(isVideo ? R.string.PlaybackSpeedHintVideo200 : R.string.PlaybackSpeedHintAudio200);
    } else {
      TdlibManager.instance().player().setPlaybackSpeed(100);
      showPlaybackTooltip(isVideo ? R.string.PlaybackSpeedHintVideo100 : R.string.PlaybackSpeedHintAudio100);
    }
    UI.hapticVibrate(headerView, false);
  }

  private void showPlaybackTooltip (int res) {
    String text = Lang.getString(res);
    if (Settings.instance().needTutorial(Settings.TUTORIAL_PLAYBACK_SPEED_HOLD)) {
      showPlaybackTooltip(Lang.getString(R.string.PlaybackSpeedHintTemplate, text, Lang.getString(R.string.PlaybackSpeedHintHold)));
    } else if (Settings.instance().needTutorial(Settings.TUTORIAL_PLAYBACK_SPEED_SWIPE)) {
      showPlaybackTooltip(Lang.getString(R.string.PlaybackSpeedHintTemplate, text, Lang.getString(R.string.PlaybackSpeedHintSwipe)));
    } else {
      showPlaybackTooltip(text);
    }
  }

  private void showPlaybackTooltip (CharSequence text) {
    ((BaseActivity) headerView.getContext()).tooltipManager()
      .builder(headerView)
      .locate((targetView, outRect) -> {
        final int width = targetView.getMeasuredWidth();
        outRect.set(getRightButtonLeft(width, 2), 0, getRightButtonRight(width, 2), playerBottom);
      })
      .maxWidth(300)
      .show(null, text).hideDelayed(3000, TimeUnit.MILLISECONDS);
  }

  private PlaybackSpeedLayout playbackSpeedLayout;
  private PopupLayout playbackSpeedPopup;

  private void showPlaybackSpeedPicker (float touchX, float touchY) {
    playbackOffsetY = Screen.dp(24) - (playerTop + playerBottom) / 2f + touchY;

    Settings.instance().markTutorialAsComplete(Settings.TUTORIAL_PLAYBACK_SPEED_HOLD);

    playbackSpeedPopup = new PopupLayout(headerView.getContext());
    playbackSpeedLayout = new PlaybackSpeedLayout(headerView.getContext());
    playbackSpeedLayout.init(navigationController != null ? navigationController.getThemeListeners() : null, (speed, needClose) -> {
      TdlibManager.instance().player().setPlaybackSpeed(speed);
      if (needClose) {
        playbackSpeedPopup.hideWindow(true);
      }
    }, TdlibManager.instance().player().getSpeed());
    playbackSpeedLayout.setTranslationY((playerTop + playerBottom) / 2f - Screen.dp(24 + 8));
    playbackSpeedLayout.setTranslationX(getRightButtonCenter(0, 2) + Screen.dp( 24 + 8));
    playbackSpeedLayout.processTouchEvent(MotionEvent.ACTION_DOWN, touchX, touchY, playbackOffsetY, true);

    playbackSpeedPopup.init(true);
    playbackSpeedPopup.setNeedRootInsets();
    playbackSpeedPopup.setOverlayStatusBar(true);
    playbackSpeedPopup.setDismissListener(new PopupLayout.DismissListener() {
      @Override
      public void onPopupDismissPrepare (PopupLayout popup) {
        if (playbackSpeedLayout == popup.getContentChild()) {
          playbackSpeedLayout = null;
          if (navigationController != null) {
            navigationController.unlockSwipeNavigation();
          }
        }
      }

      @Override
      public void onPopupDismiss (PopupLayout popup) {

      }
    });

    playbackSpeedPopup.showMoreView(playbackSpeedLayout);
    if (navigationController != null) {
      navigationController.lockSwipeNavigation();
    }
  }
}
