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
 * File created on 10/08/2015 at 19:56
 */
package org.thunderdog.challegram.component.chat;

import android.content.Context;
import android.view.MotionEvent;

import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.data.ThreadInfo;
import org.thunderdog.challegram.loader.AvatarReceiver;
import org.thunderdog.challegram.navigation.ComplexHeaderView;
import org.thunderdog.challegram.navigation.HeaderView;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.telegram.ConnectionListener;
import org.thunderdog.challegram.telegram.Tdlib;
import org.thunderdog.challegram.theme.ThemeDeprecated;
import org.thunderdog.challegram.tool.Screen;

import me.jagajaga.suslik.ui.SusChatSubtitle;
import me.vkryl.core.StringUtils;
import tgx.td.ChatId;

public class ChatHeaderView extends ComplexHeaderView implements ConnectionListener {
  public interface Callback {
    void onChatHeaderClick ();
  }

  private Callback callback;

  public ChatHeaderView (Context context, Tdlib tdlib, @Nullable ViewController<?> parent) {
    super(context, tdlib, parent);
    this.tdlib = tdlib; // Suslik: known before setChat, for the connection listener
    setPhotoOpenDisabled(true);
    setOnClickListener(v -> {
      if (callback != null) {
        callback.onChatHeaderClick();
      }
    });
    setUseDefaultClickListener(true);
    setBackgroundResource(ThemeDeprecated.headerSelector());
    // Suslik (design/mockups/liquid): the title pill keeps the same 6 dp gap to the ⋮ glass circle as to the back circle
    // (back: 56 dp button, circle 6–50 dp; ⋮: 49 dp button, circle from 46.5 dp off the edge).
    suslikSetMargins();
    setSuslikGlassPill(true); // Suslik (design/mockups/liquid): the chat's title on a glass pill (on the bar itself in the Deep themes)
  }

  private void suslikSetMargins () {
    if (me.jagajaga.suslik.ui.glass.DeepGlass.on()) {
      setInnerMargins(Screen.dp(8f + 38f + 8f), Screen.dp(8f + 38f + 8f)); // the round buttons, 8 dp from the edges, and the gap
    } else {
      setInnerMargins(Screen.dp(56f), me.jagajaga.suslik.ui.glass.Glass.on() ? Screen.dp(46.5f + 6f) : Screen.dp(49f));
    }
  }

  /** Suslik: the theme changed to another look: the icon's and the title's sizes and places. */
  public void suslikRestyle () {
    suslikSetMargins();
    buildLayout();
  }

  private CharSequence forcedSubtitle;

  public void setForcedSubtitle (CharSequence subtitle) {
    if (!StringUtils.equalsOrBothEmpty(forcedSubtitle, subtitle)) {
      this.forcedSubtitle = subtitle;
      setNoStatus(!StringUtils.isEmpty(subtitle));
      if (statusChat != null && tdlib != null) {
        // Suslik: a chat with the bot has no subtitle of its own, so "is there one yet" (hasSubtitle) no longer
        // tells whether the chat is bound; a forced line arriving later (search counts) must still show, and
        // clearing it brings back what the chat itself shows.
        setSubtitle(!StringUtils.isEmpty(subtitle) ? subtitle : chatSubtitle(statusChat));
      } else if (hasSubtitle()) {
        setSubtitle(subtitle);
      }
    }
  }

  public void setCallback (Callback callback) {
    this.callback = callback;
  }

  @Override
  protected void onMeasure (int widthMeasureSpec, int heightMeasureSpec) {
    setMeasuredDimension(widthMeasureSpec, HeaderView.getSize(scaleFactor != 0f, true));
  }

  @Override
  public void setScaleFactor (float scaleFactor, float fromFactor, float toScaleFactor, boolean byScroll) {
    if (this.scaleFactor != scaleFactor) {
      boolean layout = this.scaleFactor == 0f || scaleFactor == 0f;
      super.setScaleFactor(scaleFactor, fromFactor, toScaleFactor, byScroll);
      if (layout) {
        setEnabled(scaleFactor == 0f);
        requestLayout();
      }
    }
  }

  @Override
  public boolean onTouchEvent (MotionEvent e) {
    return callback != null && super.onTouchEvent(e);
  }

  public void setChat (Tdlib tdlib, TdApi.Chat chat, @Nullable ThreadInfo messageThread) {
    this.tdlib = tdlib;

    if (chat == null) {
      setText("Debug controller", "nobody should find this view");
      return;
    }

    getAvatarReceiver().requestChat(tdlib, chat.id, AvatarReceiver.Options.FULL_SIZE);
    setShowVerify(tdlib.chatVerified(chat));
    setShowScam(tdlib.chatScam(chat));
    setShowFake(tdlib.chatFake(chat));
    setShowMute(tdlib.chatNeedsMuteIcon(chat));
    setShowLock(ChatId.isSecret(chat.id));
    if (messageThread != null) {
      statusChat = null; // Suslik: the thread's own line, not the chat's
      setEmojiStatus(null);
      setText(messageThread.chatHeaderTitle(), !StringUtils.isEmpty(forcedSubtitle) ? forcedSubtitle : messageThread.chatHeaderSubtitle());
      setExpandedSubtitle(null);
      setUseRedHighlight(false);
      attachChatStatus(messageThread.getChatId(), messageThread.getMessageTopicId());
    } else {
      setEmojiStatus(tdlib.isSelfChat(chat) ? null : tdlib.chatUser(chat));
      setText(tdlib.chatTitle(chat), !StringUtils.isEmpty(forcedSubtitle) ? forcedSubtitle : chatSubtitle(chat));
      setExpandedSubtitle(tdlib.status().chatStatusExpanded(chat));
      setUseRedHighlight(tdlib.isRedTeam(chat.id));
      attachChatStatus(chat.id, null);
    }
  }

  // Updates (new)

  private Tdlib tdlib;
  private TdApi.Chat statusChat;

  // Suslik: a chat with the bot has no static subtitle; the connection shows there while it is not up.
  private CharSequence chatSubtitle (TdApi.Chat chat) {
    this.statusChat = chat;
    // Suslik: "working · 6 min" while the bot runs background work for the chat (BackgroundWork).
    return SusChatSubtitle.forChat(chat.id, tdlib.status().chatStatus(chat), tdlib.connectionState(), () -> tdlib.connectionStateText());
  }

  private Tdlib connectionTdlib;
  // Suslik: "Bot offline" comes and goes with the gateway's bot (SusEngine.botConnected).
  private final Runnable botStatusListener = () -> onConnectionStateChanged(0, 0);
  // Suslik: the background-work line comes, goes and counts its minutes.
  private final me.jagajaga.suslik.core.BackgroundWork.Listener backgroundListener = (chatId) -> {
    TdApi.Chat c = statusChat;
    if (c != null && c.id == chatId) onConnectionStateChanged(0, 0);
  };
  private final Runnable backgroundTick = new Runnable() {
    @Override
    public void run () {
      TdApi.Chat c = statusChat;
      if (c != null && tdlib != null && me.jagajaga.suslik.core.BackgroundWork.working(c.id)) updateUserStatus(c);
      postDelayed(this, 20_000);
    }
  };

  @Override
  protected void onAttachedToWindow () {
    super.onAttachedToWindow();
    if (tdlib != null && connectionTdlib == null) {
      connectionTdlib = tdlib;
      connectionTdlib.listeners().subscribeToConnectivityUpdates(this);
    }
    me.jagajaga.suslik.core.SusEngine.addBotStatusListener(botStatusListener);
    me.jagajaga.suslik.core.BackgroundWork.addListener(backgroundListener);
    removeCallbacks(backgroundTick);
    postDelayed(backgroundTick, 20_000);
  }

  @Override
  protected void onDetachedFromWindow () {
    super.onDetachedFromWindow();
    if (connectionTdlib != null) {
      connectionTdlib.listeners().unsubscribeFromConnectivityUpdates(this);
      connectionTdlib = null;
    }
    me.jagajaga.suslik.core.SusEngine.removeBotStatusListener(botStatusListener);
    me.jagajaga.suslik.core.BackgroundWork.removeListener(backgroundListener);
    removeCallbacks(backgroundTick);
  }

  @Override
  public void onConnectionStateChanged (int newState, int oldState) {
    post(() -> {
      if (statusChat != null && tdlib != null) {
        updateUserStatus(statusChat);
      }
    });
  }

  @Override
  public void onConnectionDisplayStatusChanged () {
    onConnectionStateChanged(0, 0);
  }

  public void updateUserStatus (TdApi.Chat chat) {
    if (StringUtils.isEmpty(forcedSubtitle)) {
      setSubtitle(chatSubtitle(chat));
      setExpandedSubtitle(tdlib.status().chatStatusExpanded(chat));
    }
  }
}
