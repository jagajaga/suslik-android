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
 * File created on 10/12/2017
 */
package org.thunderdog.challegram.player;

import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.BaseActivity;
import org.thunderdog.challegram.N;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.component.chat.VoiceVideoButtonView;
import org.thunderdog.challegram.core.Background;
import org.thunderdog.challegram.core.Lang;
import org.thunderdog.challegram.data.TGRecord;
import org.thunderdog.challegram.helper.Recorder;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.support.ViewSupport;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ColorId;
import org.thunderdog.challegram.theme.ColorState;
import org.thunderdog.challegram.theme.Theme;
import org.thunderdog.challegram.theme.ThemeChangeListener;
import org.thunderdog.challegram.theme.ThemeManager;
import org.thunderdog.challegram.tool.DrawAlgorithms;
import org.thunderdog.challegram.tool.Fonts;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.tool.Views;
import org.thunderdog.challegram.ui.MessagesController;
import org.thunderdog.challegram.unsorted.Settings;
import org.thunderdog.challegram.util.HapticMenuHelper;
import org.thunderdog.challegram.widget.NoScrollTextView;
import org.thunderdog.challegram.widget.SendButton;

import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.List;

import me.vkryl.android.AnimatorUtils;
import me.vkryl.android.animator.BoolAnimator;
import me.vkryl.android.animator.FactorAnimator;
import me.vkryl.android.widget.FrameLayoutFix;
import me.vkryl.core.MathUtils;
import me.vkryl.core.reference.ReferenceUtils;
import tgx.td.ChatId;
import tgx.td.Td;

// feature: chat.voice
// Suslik: voice only (the round-video recorder is gone): Telegram X recorded round video messages here too.
public class RecordAudioVideoController implements
  FactorAnimator.Target,
  Recorder.Listener,
  BaseActivity.ActivityListener,
  ThemeChangeListener {

  private final BaseActivity context;

  private FrameLayoutFix rootLayout;
  private RecordButton recordBackground;
  private VoiceVideoButtonView voiceVideoButtonView;
  private RecordLockView lockView;
  private RecordDurationView durationView;
  private FrameLayoutFix inputOverlayView;
  private TextView slideHintView;
  private TextView cancelView;
  private View cornerView;
  private SendButton sendButton;
  private ImageView deleteButton;
  private HapticMenuHelper sendHelper;
  private VoiceWaveformView audioPreviewView;

  public RecordAudioVideoController (BaseActivity context) {
    this.context = context;
    context.addActivityListener(this);

    Recorder.instance();

    ThemeManager.instance().addThemeListener(this);
  }

  private Tdlib tdlib;

  public void setTdlib (Tdlib tdlib) {
    this.tdlib = tdlib;
  }

  // Theme

  @Override
  public boolean needsTempUpdates () {
    return Math.max(editFactor, recordFactor) > 0f;
  }

  @Override
  public void onThemeColorsChanged (boolean areTemp, ColorState state) {
    updateColors();
  }

  private void updateColors () {
    if (rootLayout == null) {
      return;
    }

    this.inputOverlayView.setBackgroundColor(0); // Suslik: the composer's capsule is under the recording's bar
    this.slideHintView.setTextColor(Theme.textDecentColor());
    this.cancelView.setTextColor(Theme.getColor(ColorId.textNeutral));
    this.deleteButton.setColorFilter(Theme.iconColor());

    this.cornerView.invalidate();
    this.durationView.invalidate();
    this.lockView.invalidate();
  }

  // Implementation

  public void onBackPressed () {
    if (recordMode == RECORD_MODE_AUDIO_EDIT) {
      ViewController<?> c = UI.getCurrentStackItem(context);
      if (c != null) {
        c.openAlert(R.string.DiscardAudioMessageTitle, R.string.DiscardAudioMessageDescription, Lang.getString(R.string.Discard), (dialog, which) -> closeAudioEditMode(null));
      }
    } else {
      finishRecording(true);
    }
  }

  @Override
  public void onActivityPause () {
    if (isOpen() && !inRaiseMode) {
      finishRecording(true);
    }
  }

  @Override
  public void onActivityResume () {

  }

  @Override
  public void onActivityDestroy () {
    if (isOpen()) {
      if (recordMode == RECORD_MODE_AUDIO_EDIT) {
        closeAudioEditMode(null);
      } else {
        stopRecording(CLOSE_MODE_CANCEL, false);
      }
    }
  }

  @Override
  public void onActivityPermissionResult (int code, boolean granted) {

  }

  // Layout

  public View prepareViews () {
    if (rootLayout == null) {
      this.rootLayout = new FrameLayoutFix(context) {
        @Override
        public boolean onInterceptTouchEvent (MotionEvent ev) {
          return Math.max(recordFactor, editFactor) == 0f;
        }

        @Override
        public boolean onTouchEvent (MotionEvent event) {
          return Math.max(recordFactor, editFactor) != 0f && super.onTouchEvent(event);
        }
      };
      this.rootLayout.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

      this.inputOverlayView = new FrameLayoutFix(context) {
        @Override
        public boolean onTouchEvent (MotionEvent event) {
          return Views.isValid(this);
        }
      };
      this.inputOverlayView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(49f), Gravity.BOTTOM));
      this.rootLayout.addView(inputOverlayView);

      this.slideHintView = new NoScrollTextView(context) {
        private int prevWidth;
        @Override
        protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
          super.onMeasure(widthMeasureSpec, heightMeasureSpec);
          int newWidth = getMeasuredWidth();
          if (prevWidth != newWidth) {
            prevWidth = newWidth;
            updateTranslations();
          }
        }
      };
      this.slideHintView.setText(Lang.getString(R.string.slideToCancel));
      this.slideHintView.setTypeface(Fonts.getRobotoRegular());
      this.slideHintView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
      this.slideHintView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
      this.inputOverlayView.addView(slideHintView);

      this.cornerView = new View(context) {
        @Override
        protected void onDraw (Canvas c) {
          DrawAlgorithms.drawDirection(c, 0, getMeasuredHeight() / 2, Theme.textDecentColor(), Gravity.LEFT);
        }
      };
      this.cornerView.setLayoutParams(FrameLayoutFix.newParams(Screen.dp(12f), Screen.dp(16f), Gravity.CENTER));
      this.inputOverlayView.addView(cornerView);

      this.cancelView = new NoScrollTextView(context) {
        @Override
        public boolean onTouchEvent (MotionEvent e) {
          return Views.onTouchEvent(this, e) && super.onTouchEvent(e);
        }
      };
      this.cancelView.setGravity(Gravity.CENTER);
      this.cancelView.setText(Lang.uppercase(Lang.getString(R.string.Cancel)));
      this.cancelView.setPadding(Screen.dp(12f), 0, Screen.dp(12f), 0);
      this.cancelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f);
      this.cancelView.setTypeface(Fonts.getRobotoMedium());
      this.cancelView.setAlpha(0f);
      this.cancelView.setOnClickListener(v -> {
        if (isReleased) {
          stopRecording(CLOSE_MODE_CANCEL, false);
        }
      });
      this.cancelView.setLayoutParams(FrameLayoutFix.newParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));
      this.inputOverlayView.addView(cancelView);

      // Duration
      this.durationView = new RecordDurationView(context);
      this.durationView.setLayoutParams(Views.newLayoutParams(durationView, Gravity.LEFT | Gravity.BOTTOM));
      this.rootLayout.addView(durationView);

      this.recordBackground = new RecordButton(context);
      this.recordBackground.setOnClickListener(v -> {
        if (isOpen() && isReleased) {
          finishRecording(false);
        }
      });
      this.rootLayout.addView(recordBackground);

      this.lockView = new RecordLockView(context);
      Views.setSimpleStateListAnimator(lockView);
      rootLayout.addView(lockView);
      this.lockView.setOnClickListener(v -> {
        if (recordMode == RECORD_MODE_AUDIO_EDIT) {
          resumeRecordingImpl(RECORD_MODE_AUDIO);
        } else if (isReleased) {
          finishRecording(true);
        }
      });

      this.voiceVideoButtonView = new VoiceVideoButtonView(context) {
        @Override
        protected void onLayout (boolean changed, int left, int top, int right, int bottom) {
          super.onLayout(changed, left, top, right, bottom);
          updateTranslations();
          updatePositions();
        }
      };
      this.voiceVideoButtonView.setLayoutParams(FrameLayoutFix.newParams(Screen.dp(50f), Screen.dp(49f), Gravity.RIGHT | Gravity.BOTTOM));
      ViewSupport.setHigherElevation(voiceVideoButtonView, recordBackground, true);
      rootLayout.addView(voiceVideoButtonView);

      this.deleteButton = new ImageView(context) {
        @Override
        public boolean onTouchEvent (MotionEvent event) {
          return editFactor > 0f && Views.isValid(this) && super.onTouchEvent(event);
        }
      };
      this.deleteButton.setScaleType(ImageView.ScaleType.CENTER);
      this.deleteButton.setImageResource(R.drawable.baseline_delete_24);
      Views.setClickable(deleteButton);
      this.deleteButton.setOnClickListener(v -> {
        if (recordMode == RECORD_MODE_AUDIO_EDIT) {
          closeAudioEditMode(null);
        }
      });
      FrameLayoutFix.LayoutParams deleteParams = FrameLayoutFix.newParams(Screen.dp(56f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.LEFT);
      deleteParams.leftMargin = Screen.dp(me.jagajaga.suslik.ui.glass.GlassComposer.PLUS_CENTER_DP - 56f / 2f);
      this.deleteButton.setLayoutParams(deleteParams);
      this.inputOverlayView.addView(deleteButton);

      this.sendButton = new SendButton(context, R.drawable.baseline_arrow_upward_24) {
        @Override
        public boolean onTouchEvent (MotionEvent event) {
          return editFactor > 0f && Views.isValid(this) && super.onTouchEvent(event);
        }
      };
      Views.setClickable(sendButton);
      this.sendButton.setOnClickListener(v -> {
        if (!targetController.showSlowModeRestriction(v, null)) {
          if (recordMode == RECORD_MODE_AUDIO_EDIT) {
            sendAudio(Td.newSendOptions());
          }
        }
      });
      this.sendButton.setSuslikOnTint(true); // on the composer's send square
      FrameLayoutFix.LayoutParams sendParams = FrameLayoutFix.newParams(Screen.dp(55f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.RIGHT);
      sendParams.rightMargin = Screen.dp(me.jagajaga.suslik.ui.glass.GlassComposer.SEND_CENTER_DP - 55f / 2f);
      this.sendButton.setLayoutParams(sendParams);
      this.inputOverlayView.addView(sendButton);

      FrameLayoutFix.LayoutParams params = FrameLayoutFix.newParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
      params.leftMargin = Screen.dp(58f);
      params.rightMargin = Screen.dp(74f);
      this.audioPreviewView = new VoiceWaveformView(context);
      this.audioPreviewView.setLayoutParams(params);
      this.inputOverlayView.addView(audioPreviewView);

      updateColors();

      setRecordFactor(0f);
    }
    return rootLayout;
  }

  // private int[] inputPos = new int[2];

  private static final float SLIDE_DISTANCE = 50f;

  private void updateMiddle () {
    float actualX = Math.max(-Screen.dp(SLIDE_DISTANCE), getActualTranslateX());
    float closeFactor = MathUtils.clamp(-actualX / (float) Screen.dp(SLIDE_DISTANCE));

    float slideAlpha = (1f - releaseFactor) * (1f - closeFactor);
    slideHintView.setAlpha(slideAlpha);
    cornerView.setAlpha(slideAlpha);

    float editFactor = this.editFactor * (1f - recordFactor);

    cancelView.setAlpha(releaseFactor * (1f - editFactor));

    float dy = inputOverlayView.getMeasuredHeight() / 2;
    float addDy = editFactor * dy;
    cancelView.setTranslationY(-dy * (1f - releaseFactor) + addDy);
    slideHintView.setTranslationY(dy * releaseFactor);
    cornerView.setTranslationY(dy * releaseFactor);

    float editDy = -dy + addDy;
    sendButton.setAlpha(this.editFactor);
    deleteButton.setAlpha(editFactor);
    deleteButton.setTranslationY(editDy);
    audioPreviewView.setAlpha(editFactor);
    audioPreviewView.setTranslationY(editDy);
  }

  private void updateTranslations () {
    float actualY = getActualTranslateY();
    int threshold = -Screen.dp(33f) * 2;
    if (!isReleased) {
      float collapseFactor = actualY <= threshold ? 1f : actualY / threshold;
      lockView.setCollapseFactor(collapseFactor);

      if (collapseFactor == 1f) {
        setReleased(true, true);
      }
    }
    float actualX = Math.max(-Screen.dp(SLIDE_DISTANCE), getActualTranslateX());
    float closeFactor = MathUtils.clamp(-actualX / (float) Screen.dp(SLIDE_DISTANCE));

    float cornerX = -slideHintView.getMeasuredWidth() / 2 + actualX - cornerView.getMeasuredWidth();
    slideHintView.setTranslationX(actualX);
    cornerView.setTranslationX(cornerX);
    updateMiddle();
    cornerX += cornerView.getLeft();

    durationView.setTranslationX(Math.min(0, cornerX - durationView.getMeasuredWidth()));

    updateDuration();

    inputOverlayView.setTranslationY(overallTranslation);

    float y = overallTranslation + actualY;
    voiceVideoButtonView.setTranslationY(y);

    // Relative to voiceVideoButtonView

    float top = voiceVideoButtonView.getTop() + voiceVideoButtonView.getTranslationY();

    float cx = voiceVideoButtonView.getLeft() + voiceVideoButtonView.getTranslationX() + voiceVideoButtonView.getMeasuredWidth() / 2;
    float cy = top + voiceVideoButtonView.getMeasuredHeight() / 2;

    recordBackground.setTranslationX(cx - recordBackground.getMeasuredWidth() / 2);
    recordBackground.setTranslationY(cy - recordBackground.getMeasuredHeight() / 2);

    lockView.setTranslationX(cx - lockView.getMeasuredWidth() / 2);
    updateLockY();

    if (closeFactor * recordFactor == 1f) {
      stopRecording(CLOSE_MODE_CANCEL, false);
    }
  }

  private void updateButtons () {
    float editFactor = editAnimator.getValue() ? 1f : (recordAnimator.getValue() ? 1f : this.editFactor);
    float factor = Math.max(recordFactor, editFactor);
    float scale = .6f + .4f * factor;

    lockView.setScaleX(scale);
    lockView.setScaleY(scale);

    recordBackground.setExpand(recordFactor);
  }

  private void updateLockY () {
    float cy = voiceVideoButtonView.getTop() + voiceVideoButtonView.getTranslationY() + voiceVideoButtonView.getMeasuredHeight() / 2;
    float y = cy - lockView.getMeasuredHeight() - Screen.dp(11f) - Screen.dp(41f) + Screen.dp(RecordLockView.BUTTON_EXPANDED) * releaseFactor + Screen.dp(24f) * (1f - MathUtils.clamp(recordFactor));
    y -= Screen.dp(12) * editFactor;

    lockView.setTranslationY(y);
  }

  private boolean isReleased;
  private static final int ANIMATOR_RELEASE = 2;
  private BoolAnimator releaseAnimator = new BoolAnimator(ANIMATOR_RELEASE, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180l);
  private float releaseFactor;

  private void setReleased (boolean isReleased, boolean animated) {
    if (this.isReleased != isReleased) {
      this.isReleased = isReleased;
      releaseAnimator.setValue(isReleased, animated);
    }
  }

  private void setReleaseFactor (float factor) {
    if (this.releaseFactor != factor) {
      this.releaseFactor = factor;
      voiceVideoButtonView.setSendFactor(factor);
      lockView.setSendFactor(factor);
      updateTranslations();
    }
  }

  public void updatePositions () {
    ViewController<?> c = UI.getCurrentStackItem(context);
    if (c instanceof MessagesController) {
      View view = ((MessagesController) c).getBottomWrap();
      suslikApplyComposer((MessagesController) c);
      setOverallTranslation((Views.getLocationInWindow(view)[1] - Views.getLocationInWindow(rootLayout)[1]) - voiceVideoButtonView.getTop() + ((MessagesController) c).suslikRecordRowOffset());
    }
  }

  /**
   * Suslik: the recording's bar sits in the composer's row, with no fill of its own (the pill is under it),
   * the mic on the send square. The circle that grows around the mic is drawn to the screen's edge: the
   * activity's layouts would otherwise clip it flat at the navigation bar, under the composer.
   */
  private void suslikApplyComposer (MessagesController c) {
    for (android.view.ViewParent p = rootLayout; p instanceof ViewGroup; p = p.getParent()) {
      ((ViewGroup) p).setClipChildren(false);
      if (p == context.getWindow().getDecorView()) break;
    }
    int margin = Screen.dp(me.jagajaga.suslik.ui.glass.GlassComposer.SEND_CENTER_DP - 50f / 2f);
    android.view.ViewGroup.MarginLayoutParams button = (android.view.ViewGroup.MarginLayoutParams) voiceVideoButtonView.getLayoutParams();
    if (button.rightMargin != margin) {
      button.rightMargin = margin;
      voiceVideoButtonView.setLayoutParams(button);
    }
  }


  private int overallTranslation;

  private void setOverallTranslation (int translation) {
    if (this.overallTranslation != translation) {
      this.overallTranslation = translation;
      updateTranslations();
    }
  }

  private void resetViews () {
    lastDuration = 0;
    setTranslations(0f, 0f);
    durationView.reset();
    lockView.setCollapseFactor(0f);
    recordBackground.setVolume(0f, false);
    editAnimator.setValue(false, false);
    sendButton.destroySlowModeCounterController();
    audioPreviewView.clearData();
    setReleased(false, false);
    resetState();
  }

  private float translateX, translateY;

  private float getActualTranslateX () {
    return translateX * (1f - verticalFactor);
  }

  private float getActualTranslateY () {
    return translateY * verticalFactor * (1f - releaseFactor);
  }

  public boolean setTranslations (float x, float y) {
    float prevX = getActualTranslateX();
    float prevY = getActualTranslateY();

    this.translateX = x;
    this.translateY = y;

    if (prevX != getActualTranslateX() || prevY != getActualTranslateY()) {
      updateTranslations();
    }

    return !isReleased && isOpen();
  }

  private boolean applyVerticalDrag;

  public void setApplyVerticalDrag (boolean applyVerticalDrag) {
    if (this.applyVerticalDrag != applyVerticalDrag) {
      this.applyVerticalDrag = applyVerticalDrag;
      checkAxis();
    }
  }

  private boolean currentAxis;
  private static final int ANIMATOR_AXIS = 1;
  private BoolAnimator axisAnimator = new BoolAnimator(ANIMATOR_AXIS, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180l);

  private void checkAxis () {
    boolean axis = this.applyVerticalDrag;
    if (this.currentAxis != axis) {
      this.currentAxis = axis;
      axisAnimator.setValue(axis, Math.max(Math.abs(getActualTranslateX()), Math.abs(getActualTranslateY())) > 0);
    }
  }

  // Duration

  private long startTime;
  private long lastStartDuration;
  private long lastDuration;

  private void startTimers (long ms) {
    startTime = ms;
    lastStartDuration = SystemClock.uptimeMillis();
    durationView.start(startTime, lastDuration);
  }

  private void stopTimers () {
    lastDuration += SystemClock.uptimeMillis() - lastStartDuration;
    startTime = 0;
    durationView.stop();
  }

  // State

  public boolean isOpen () {
    return recordMode != RECORD_MODE_NONE || Math.max(recordFactor, editFactor) > 0f;
  }

  // Permissions check

  private boolean requestPermissions (boolean allowRequest) {
    if (allowRequest) {
      return context.permissions().requestRecordAudioPermissions(null);
    } else {
      return context.permissions().canRecordAudio();
    }
  }

  // Entry points

  public interface RecordStateListeners {
    void onRecordStateChanged (boolean isRecording);
    /** Suslik: the recording's bar is over the composer: while it records, and after, while the recording is listened to. */
    default void onRecordBarChanged (boolean shown) { }
  }

  private final List<Reference<RecordStateListeners>> recordListeners = new ArrayList<>();

  public void addRecordStateListener (RecordStateListeners listener) {
    ReferenceUtils.addReference(recordListeners, listener);
  }

  public void removeRecordStateListener (RecordStateListeners listener) {
    ReferenceUtils.removeReference(recordListeners, listener);
  }

  private void notifyRecordStateChanged (boolean isRecording) {
    context.navigation().getStack().setIsLocked(isRecording);

    if (isRecording) {
      UI.forceVibrate(voiceVideoButtonView, true, true);
      tdlib.context().player().pauseWithReason(TGPlayerController.PAUSE_REASON_RECORD_AUDIO_VIDEO);
    }

    final int size = recordListeners.size();
    for (int i = size - 1; i >= 0; i--) {
      RecordStateListeners listener = recordListeners.get(i).get();
      if (listener != null) {
        listener.onRecordStateChanged(isRecording);
      } else {
        recordListeners.remove(i);
      }
    }
  }

  private static final int RECORD_MODE_NONE = 0;
  private static final int RECORD_MODE_AUDIO = 1;
  private static final int RECORD_MODE_AUDIO_EDIT = 4;

  private static final long EXPAND_DURATION = 160l;
  private static final long COLLAPSE_DURATION = 140l;

  private static final int ANIMATOR_RECORDING = 0;
  private int recordMode;
  private final BoolAnimator recordAnimator = new BoolAnimator(ANIMATOR_RECORDING, this, AnimatorUtils.DECELERATE_INTERPOLATOR, EXPAND_DURATION);

  private static final int ANIMATOR_EDIT = 4;
  private float editFactor;
  private final BoolAnimator editAnimator = new BoolAnimator(ANIMATOR_EDIT, this, AnimatorUtils.DECELERATE_INTERPOLATOR, 180l);

  private void setEditFactor (float factor) {
    if (this.editFactor != factor) {
      boolean wasOpen = isOpen();
      this.editFactor = factor;
      lockView.setEditFactor(factor);
      updateMainAlphas();
      updateButtons();
      updateMiddle();
      updateLockY();
      if (isOpen() != wasOpen) {
        context.notifyBackPressAvailabilityChanged();
      }
    }
  }

  private static boolean isInRecording (int mode) {
    return mode != RECORD_MODE_NONE && mode != RECORD_MODE_AUDIO_EDIT;
  }

  private void setRecordModeImpl (int mode) {
    boolean barChanged = (this.recordMode == RECORD_MODE_NONE) != (mode == RECORD_MODE_NONE);
    this.recordMode = mode;
    if (barChanged) {
      for (int i = recordListeners.size() - 1; i >= 0; i--) {
        RecordStateListeners listener = recordListeners.get(i).get();
        if (listener != null) listener.onRecordBarChanged(mode != RECORD_MODE_NONE);
      }
    }
    context.notifyBackPressAvailabilityChanged();
  }

  private void setRecordMode (int mode, boolean animated) {
    boolean wasRecording = isInRecording(this.recordMode);
    boolean isRecording = isInRecording(mode);
    setRecordModeImpl(mode);
    if (targetController != null) {
      targetController.setChatAction(TdApi.ChatActionRecordingVoiceNote.CONSTRUCTOR, mode != RECORD_MODE_NONE, false);
      targetController.hideBottomHint();
    }
    recordAnimator.setDuration(isRecording ? EXPAND_DURATION : COLLAPSE_DURATION);
    if (isRecording) {
      updatePositions();
      updateTranslations();
      recordAnimator.setInterpolator(AnimatorUtils.DECELERATE_INTERPOLATOR);
    } else {
      recordAnimator.setInterpolator(AnimatorUtils.ACCELERATE_INTERPOLATOR);
    }
    this.recordAnimator.setValue(isRecording, animated);

    audioPreviewView.setVisibility(mode == RECORD_MODE_AUDIO_EDIT ? View.VISIBLE : View.GONE);

    if (wasRecording != isRecording) {
      notifyRecordStateChanged(isRecording);
      if (!isRecording) {
        onRecordBlur();
      }
    }
  }

  private boolean inRaiseMode;

  private long targetChatId;
  private @Nullable TdApi.MessageTopic targetMessageTopicId;
  private MessagesController targetController;

  public boolean startRecording (View view, boolean inRaiseMode) {
    if (this.recordMode != RECORD_MODE_NONE) {
      return false;
    }

    // Suslik: voice only. Telegram X recorded a round video message here when the button was in video mode; its
    // recorder is gone (sus ComposerPickersGuardTest), and the engine refuses a video message anyway.
    if (requestPermissions(!inRaiseMode)) {
      return false;
    }

    this.targetController = findMessagesController();
    if (targetController == null) {
      return false;
    }

    this.targetChatId = targetController.getChatId();
    this.targetMessageTopicId = targetController.getMessageTopicId();
    CharSequence restrictionText = tdlib.getVoiceVideoRestrictionText(tdlib.chat(targetChatId), false);
    if (restrictionText != null) {
      if (view != null) {
        context.tooltipManager().builder(view).controller(targetController).icon(R.drawable.baseline_warning_24).show(tdlib, restrictionText).hideDelayed();
      } else {
        UI.showToast(restrictionText, Toast.LENGTH_SHORT);
      }
      return false;
    }

    if (recordAnimator != null && recordAnimator.isAnimating()) {
      return false;
    }

    if (UI.getContext(context).isActivityBusyWithSomething()) {
      return false;
    }

    UI.getContext(context).closeAllMedia(true);


    if (sendHelper != null)
      sendHelper.detachFromView(sendButton);
    sendHelper = tdlib.ui()
      .createSimpleHapticMenu(targetController, targetChatId, () -> editFactor == 1f, null, null, null, (sendOptions, disableMarkdown) -> {
        sendAudio(sendOptions);
      }, null)
      .attachToView(sendButton);
    if (!inRaiseMode) {
      context.setScreenFlagEnabled(BaseActivity.SCREEN_FLAG_RECORDING, true);
    }
    context.setOrientationLockFlagEnabled(BaseActivity.ORIENTATION_FLAG_RECORDING, true);

    resetViews();
    this.inRaiseMode = inRaiseMode;
    setReleased(inRaiseMode, false);
    if (inRaiseMode) {
      lockView.setCollapseFactor(1f);
    }
    lockView.setMode(RecordLockView.MODE_AUDIO);
    setRecordMode(RECORD_MODE_AUDIO, !inRaiseMode);

    // checkActualRecording(CLOSE_MODE_CANCEL);

    return true;
  }

  /** Suslik: records with no finger on the button, as after the slide up to the lock (the chat list's microphone). */
  public boolean suslikStartHandsFree () {
    if (!startRecording(null, false)) return false;
    lockView.setCollapseFactor(1f);
    setReleased(true, false);
    return true;
  }

  private static final int CLOSE_MODE_CANCEL = 0;
  private static final int CLOSE_MODE_SEND = 1;
  private static final int CLOSE_MODE_PREVIEW = 2;
  private static final int CLOSE_MODE_PREVIEW_SCHEDULE = 3;

  private static final long MINIMUM_AUDIO_RECORDING_DURATION = 500l;

  private boolean canSendRecording () {
    return totalDuration() >= MINIMUM_AUDIO_RECORDING_DURATION;
  }

  private long totalDuration () {
    return (startTime != 0 ? SystemClock.uptimeMillis() - startTime : 0) + lastDuration;
  }

  public boolean finishRecording (boolean needPreview) {
    boolean forcePreview = tdlib.getSlowModeRestrictionText(targetChatId) != null;
    return stopRecording(canSendRecording() ? (needPreview || forcePreview ? CLOSE_MODE_PREVIEW : (hasValidOutputTarget() && targetController.areScheduledOnly()) ? CLOSE_MODE_PREVIEW_SCHEDULE : CLOSE_MODE_SEND) : CLOSE_MODE_CANCEL, true);
  }

  private boolean stopRecording (int closeMode, boolean showPrompt) {
    if (recordMode == RECORD_MODE_NONE || recordMode == RECORD_MODE_AUDIO_EDIT) {
      return false;
    }

    if (closeMode == CLOSE_MODE_CANCEL) {
      UI.forceVibrate(voiceVideoButtonView, true, true);
      if (showPrompt) {
        Settings.instance().notifyRecordAudioVideoError();
      }
    }

    int mode = RECORD_MODE_NONE;

    boolean async = (closeMode == CLOSE_MODE_PREVIEW || closeMode == CLOSE_MODE_PREVIEW_SCHEDULE);
    if (async) {
      mode = RECORD_MODE_AUDIO_EDIT;
      editAnimator.setValue(true, true);
      if (sendButton != null) {
        sendButton.getSlowModeCounterController(tdlib).setCurrentChat(targetChatId);
      }
    }

    setRecordMode(mode, true);
    checkActualRecording(closeMode);

    return true;
  }

  // Backend

  private boolean isAudioRecordingReady () {
    return !Recorder.instance().isRecording();
  }

  private boolean hasValidOutputTarget () {
    return targetController != null && !targetController.isDestroyed() && targetController.compareChat(targetChatId, targetMessageTopicId) && targetChatId != 0 && tdlib != null;
  }

  private void checkActualRecording (int closeMode) {
    boolean isRecording = this.recordMode != RECORD_MODE_NONE && this.recordMode != RECORD_MODE_AUDIO_EDIT && gotFocus;
    boolean actuallyRecording = this.currentRecording != RECORD_MODE_NONE;
    if (!actuallyRecording && isRecording) {
      switch (recordMode) {
        case RECORD_MODE_AUDIO:
          isRecording = isAudioRecordingReady();
          break;
      }
    }
    if (actuallyRecording != isRecording) {
      if (isRecording) {
        startRecordingImpl(this.recordMode);
      } else {
        stopRecordingImpl(hasValidOutputTarget() ? closeMode : CLOSE_MODE_CANCEL);
      }
    }
  }

  private boolean awaitingVoiceResult () {
    return voiceCloseMode != CLOSE_MODE_CANCEL;
  }

  // Raise to Speak

  public boolean enterRaiseRecordMode () {
    return startRecording(null, true);
  }

  public boolean leaveRaiseRecordMode () {
    return finishRecording(true);
  }

  // Animations

  private float recordFactor = -1f;
  private float verticalFactor = 0f;

  private void setVerticalFactor (float factor) {
    if (this.verticalFactor != factor) {
      this.verticalFactor = factor;
      updateTranslations();
    }
  }

  private void updateDuration () {
    float range = MathUtils.clamp(recordFactor);
    float editDyTotal = inputOverlayView.getMeasuredHeight() / 2;
    float editDy = editFactor * (1f - recordFactor) * editDyTotal;
    durationView.setAlpha(range);
    durationView.setTranslationY(overallTranslation + editDy);
  }

  private void updateMainAlphas () {
    float editFactor = editAnimator.getValue() ? 1f : (recordAnimator.getValue() ? 1f : this.editFactor);

    float range = MathUtils.clamp(recordFactor);
    float editRange = Math.max(range, editFactor);
    voiceVideoButtonView.setAlpha(range);
    inputOverlayView.setAlpha(editRange);
    lockView.setAlpha(editRange);
  }

  private void setRecordFactor (float factor) {
    if (this.recordFactor != factor) {
      boolean wasOpen = isOpen();
      this.recordFactor = factor;

      updateMainAlphas();
      updateButtons();
      updateLockY();
      updateDuration();
      updateMiddle();

      if (wasOpen != isOpen()) {
        context.notifyBackPressAvailabilityChanged();
      }
    }
  }

  @Override
  public void onFactorChanged (int id, float factor, float fraction, FactorAnimator callee) {
    switch (id) {
      case ANIMATOR_RECORDING: {
        setRecordFactor(factor);
        break;
      }
      case ANIMATOR_AXIS: {
        setVerticalFactor(factor);
        break;
      }
      case ANIMATOR_RELEASE: {
        setReleaseFactor(factor);
        break;
      }
      case ANIMATOR_EDIT: {
        setEditFactor(factor);
        break;
      }
    }
  }

  private boolean gotFocus;

  private void onRecordFocus () {
    if (gotFocus) {
      return;
    }
    gotFocus = true;
    checkActualRecording(CLOSE_MODE_CANCEL);
  }

  private void onRecordRemoved () {
    context.setScreenFlagEnabled(BaseActivity.SCREEN_FLAG_RECORDING, false);
    context.setOrientationLockFlagEnabled(BaseActivity.ORIENTATION_FLAG_RECORDING, false);
  }

  private void onRecordBlur () {
    if (!gotFocus) {
      return;
    }
    gotFocus = false;
  }

  @Override
  public void onFactorChangeFinished (int id, float finalFactor, FactorAnimator callee) {
    switch (id) {
      case ANIMATOR_RECORDING: {
        if (finalFactor == 1f) {
          onRecordFocus();
        } else if (finalFactor == 0f) {
          onRecordRemoved();
        }
        break;
      }
      case ANIMATOR_EDIT: {
        if (finalFactor == 0f) {
          deleteVoiceRecord();
        } else if (finalFactor == 1f && voiceCloseMode == CLOSE_MODE_PREVIEW_SCHEDULE) {
          sendAudio(Td.newSendOptions());
        }
        break;
      }
    }
  }

  // Record  impl

  private int currentRecording;
  private int voiceCloseMode;

  private void startRecordingImpl (int mode) {
    this.currentRecording = mode;
    switch (mode) {
      case RECORD_MODE_AUDIO:
        if (tdlib != null) {
          Recorder.instance().record(tdlib, ChatId.isSecret(targetChatId), this);
        }
        break;
    }
  }

  private void resumeRecordingImpl (int mode) {
    editAnimator.setValue(false, true);
    if (mode == RECORD_MODE_AUDIO) {
      currentRecording = mode;
      if (tdlib != null) {
        Recorder.instance().resume(tdlib, ChatId.isSecret(targetChatId), this);
      }
    }
    setRecordMode(mode, true);
  }

  private MessagesController findMessagesController () {
    ViewController<?> c = UI.getCurrentStackItem(context);
    return c instanceof MessagesController ? (MessagesController) c : null;
  }

  private void stopRecordingImpl (int closeMode) {
    final boolean needResult = closeMode != CLOSE_MODE_CANCEL && hasValidOutputTarget();
    switch (currentRecording) {
      case RECORD_MODE_AUDIO:
        voiceCloseMode = closeMode;
        if (needResult) {
          Recorder.instance().save(closeMode == CLOSE_MODE_PREVIEW || closeMode == CLOSE_MODE_PREVIEW_SCHEDULE);
        } else {
          Recorder.instance().cancel();
        }
        break;
    }
    this.currentRecording = RECORD_MODE_NONE;
    stopTimers();
  }


  // Audio record impl

  private void resetState () {
    checkActualRecording(RECORD_MODE_NONE);
  }

  @Override
  public void onAmplitude (float amplitude) {
    if (isOpen() && currentRecording != RECORD_MODE_NONE) {
      if (startTime != 0) {
        recordBackground.setVolume(amplitude, true);
      } else {
        startTimers(SystemClock.uptimeMillis());
      }
    }
  }

  @Override
  public void onFail () {
    if (isOpen()) {
      UI.showToast(R.string.Error, Toast.LENGTH_SHORT);
      stopRecording(CLOSE_MODE_CANCEL, false);
    }
  }

  private TGRecord voiceRecord;

  private void deleteVoiceRecord () {
    if (voiceRecord != null && !awaitingVoiceResult()) {
      voiceRecord = null;
    }
  }

  @Override
  public void onSave (final Tdlib.Generation generation, final int duration, final byte[] waveform) {
    UI.post(() -> {
      final TGRecord record = new TGRecord(tdlib, generation, duration, waveform);
      if (awaitingVoiceResult()) {
        if (voiceCloseMode == CLOSE_MODE_SEND) {
          sendAudioNote(new TdApi.InputMessageVoiceNote(new TdApi.InputVoiceNote(record.toInputFile(), record.getDuration(), record.getWaveform()), null, null), Td.newSendOptions());
        } else {
          audioPreviewView.processRecord(voiceRecord = record);
        }
      }
    });
  }



  private void sendAudioNote (TdApi.InputMessageVoiceNote voiceNote, TdApi.MessageSendOptions initialSendOptions) {
    if (hasValidOutputTarget()) {
      targetController.pickDateOrProceed(initialSendOptions, (modifiedSendOptions, disableMarkdown) -> {
        long chatId = targetController.getChatId();
        MessagesController.ReplyInfo replyInfo = targetController.obtainReplyTo();
        TdApi.InputMessageReplyTo replyTo = replyInfo != null ? replyInfo.toInputMessageReply() : null;
        TdApi.MessageTopic topicId = targetController.getMessageTopicId(replyInfo);
        TdApi.MessageSendOptions sendOptions = Td.newSendOptions(
          modifiedSendOptions,
          targetController.getInputSuggestedPostInfo(replyInfo),
          targetController.obtainSilentMode()
        );
        tdlib.sendMessage(chatId, topicId, replyTo, sendOptions, voiceNote, null);
      });
    }

    voiceCloseMode = CLOSE_MODE_CANCEL;
    deleteVoiceRecord();
  }

  // Audio Preview

  private void sendAudio (@NonNull TdApi.MessageSendOptions initialSendOptions) {
    if (recordMode == RECORD_MODE_AUDIO_EDIT) {
      closeAudioEditMode(initialSendOptions);
    }
  }

  private void closeAudioEditMode (TdApi.MessageSendOptions initialSendOptions) {
    if (recordMode != RECORD_MODE_AUDIO_EDIT) {
      return;
    }

    setRecordModeImpl(RECORD_MODE_NONE);

    final var record = voiceRecord;
    if (initialSendOptions != null && record != null) {
      if (record.getWaveform() == null) {
        Background.instance().post(() -> {
          byte[] waveform = N.getWaveform(record.getPath());
          sendAudioNote(new TdApi.InputMessageVoiceNote(new TdApi.InputVoiceNote(record.toInputFile(), record.getDuration(), waveform), null, null), initialSendOptions);
        });
      } else {
        sendAudioNote(new TdApi.InputMessageVoiceNote(new TdApi.InputVoiceNote(record.toInputFile(), record.getDuration(), record.getWaveform()), null, null), initialSendOptions);
      }
      Recorder.instance().finish(false);
    } else {
      if (record != null) {
        tdlib.client().send(new TdApi.DeleteFile(record.getFileId()), tdlib.silentHandler());
      }
      voiceCloseMode = CLOSE_MODE_CANCEL;
      Recorder.instance().finish(true);
    }
    editAnimator.setValue(false, true);
    sendButton.destroySlowModeCounterController();
  }
}
