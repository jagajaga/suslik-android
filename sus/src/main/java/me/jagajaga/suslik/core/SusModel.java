/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;

/** Plain data the gateway speaks, independent of TdApi. */
public final class SusModel {
  private SusModel () { }

  /** One conversation = one OpenClaw session. */
  public static final class ChatInfo {
    /** Avatar from the gateway: an emoji on a category colour, and a picture once generated. */
    public String avatarEmoji = "";
    public String avatarCategory = "";
    public String avatarFileId = "";
    public int avatarVersion;

    /** Stable numeric id assigned by the gateway (also used as the TdApi chat id). */
    public long id;
    /** OpenClaw session key, shown nowhere but useful for debugging. */
    public String sessionKey = "";
    public String title = "";
    public boolean archived;
    public boolean pinned;
    /**
     * Place among the pinned chats, the gateway's (1 = top; 0 = not pinned or a gateway without an order); -1 while a
     * pin made on this phone is on its way (shown on top).
     */
    public int pinOrder;
    /** No push and no notification for this chat's replies (kept on the gateway). */
    public boolean muted;
    /** "Mark as unread": the list's dot, until the chat is opened or read (kept on the gateway). */
    public boolean markedUnread;
    /** Background tasks the bot runs for this chat now (Chat.backgroundRunning; the list says "working in background…"). */
    public int backgroundRunning;
    /** Unix seconds of the last activity, used for ordering. */
    public long updatedAt;
    /** Last read message id (gateway message id). */
    public long lastReadId;
    public int unreadCount;
    /** "app" for chats created in Suslik, "telegram" etc. for sessions that came from elsewhere. */
    public String origin = "app";
    /** Meeting Sync recordings this chat discusses ("Discuss" in Meetings); empty for others. */
    public java.util.List<String> meetingIds = new java.util.ArrayList<>();
    /** The chats this one was made from ("Chat about these" in the chat list); empty for others. */
    public java.util.List<Long> sourceChatIds = new java.util.ArrayList<>();
    /** A new chat that looks like an earlier one: "Continue there?" (Tidy.Hint), else null. */
    // feature: chats.tidy.hint
    public Tidy.Hint continueHint;
    /** A chat a Tidy up job is still making: "summarising…" under its name in the list (Tidy.Combining), else null. */
    // feature: chats.folders.tidy.background
    public Tidy.Combining combining;
    public MessageInfo lastMessage;

    public ChatInfo () { }

    public ChatInfo (long id, String title, long updatedAt) {
      this.id = id;
      this.title = title;
      this.updatedAt = updatedAt;
    }

    /** A shallow copy, to apply a change as a new state of the chat. */
    public ChatInfo copy () {
      ChatInfo n = new ChatInfo(id, title, updatedAt);
      n.avatarEmoji = avatarEmoji; n.avatarCategory = avatarCategory; n.avatarFileId = avatarFileId; n.avatarVersion = avatarVersion;
      n.sessionKey = sessionKey; n.archived = archived; n.pinned = pinned; n.pinOrder = pinOrder; n.muted = muted;
      n.markedUnread = markedUnread; n.backgroundRunning = backgroundRunning; n.lastReadId = lastReadId; n.unreadCount = unreadCount;
      n.origin = origin; n.meetingIds = meetingIds; n.sourceChatIds = sourceChatIds; n.continueHint = continueHint; n.combining = combining; n.lastMessage = lastMessage;
      return n;
    }
  }

  public static final class AttachmentInfo {
    public String fileId = "";
    public String name = "";
    public String mimeType = "application/octet-stream";
    public long size;
    public int width, height, duration;
    /** The server no longer has this file. */
    public boolean missing;
    /** Set on this device for files it uploaded itself (no download needed). */
    public String localPath;
  }

  public static final class MessageInfo {
    /** Gateway message id, monotonic within a chat, starting from 1. */
    public long id;
    public long chatId;
    /** true when written by the bot, false when written by the owner. */
    public boolean fromBot;
    public String text = "";
    /** Unix seconds. */
    public long date;
    /** Bot reply still being generated. */
    public boolean streaming;
    /** Owner's client-generated id for idempotent sends; echoed back by the gateway. */
    public String clientId;
    /** Owner messages: "sent", "waiting" (stored, the bot not reached yet) or "failed"; null when not reported. */
    public String delivery;
    /** For "failed": the HTTP-like status and message the gateway gave. */
    public int deliveryStatus;
    public String deliveryError;
    public final List<AttachmentInfo> attachments = new ArrayList<>();
    /** Bot messages: the interactive card attached to the reply (open or answered), or null. */
    public Card card;
    /** A mini-app on this bot message (Widget), or null. */
    public Widget widget;
    /** A reply: gateway id of the message (same chat) this one answers, 0 for none; the part of it quoted, or null. */
    public long replyTo;
    public String replyQuote;
    /** Starred by the owner (gateway `favourite: true`); the same on every device. */
    public boolean favourite;
    /** Owner messages: the @-mentions in [text] (gateway `mentions`), empty for none. */
    public List<Mentions.Mention> mentions = new ArrayList<>();

    public MessageInfo () { }

    /** A shallow copy (attachments shared by value), to apply a change as a new state of the message. */
    public MessageInfo copy () {
      MessageInfo m = new MessageInfo(id, chatId, fromBot, text, date);
      m.streaming = streaming;
      m.clientId = clientId;
      m.delivery = delivery;
      m.deliveryStatus = deliveryStatus;
      m.deliveryError = deliveryError;
      m.attachments.addAll(attachments);
      m.card = card;
      m.widget = widget;
      m.favourite = favourite;
      m.mentions = mentions;
      return m;
    }

    public MessageInfo (long id, long chatId, boolean fromBot, String text, long date) {
      this.id = id;
      this.chatId = chatId;
      this.fromBot = fromBot;
      this.text = text;
      this.date = date;
    }
  }

  public static final class HistoryPage {
    public final List<MessageInfo> messages = new ArrayList<>();
    public boolean hasMore;
    /** For {@code historyAfter} pages: messages before the first one returned may be missing. */
    public boolean gapBefore;

    /**
     * An after-[afterId] page made from the newest page: its messages above [afterId]. When all of
     * the page is newer and older messages exist, the ones in between were not in it (gapBefore).
     */
    public static HistoryPage newerThan (HistoryPage newest, long afterId) {
      HistoryPage page = new HistoryPage();
      for (MessageInfo m : newest.messages) {
        if (m.id > afterId) page.messages.add(m);
      }
      page.gapBefore = newest.hasMore && page.messages.size() == newest.messages.size() && !page.messages.isEmpty() && page.messages.get(0).id > afterId + 1;
      return page;
    }
  }

  /** Result of a successful login. */
  public static final class Session {
    public String serverUrl = "";
    public String token = "";
    public String ownerName = "";
    public String botName = "";
    /** `/me`'s account (who signed in on this server); empty until it has been read. */
    public String account = "";
    /** Whose account ({@link SignIn#owner}: the server's id and `/me`'s user id); empty until it has been read. */
    public String owner = "";
    /** The account in words ({@link SignIn#ownerLabel}); empty until `/me` has answered. */
    public String ownerLabel = "";

    public Session () { }

    public Session (String serverUrl, String token, String ownerName, String botName) {
      this.serverUrl = serverUrl;
      this.token = token;
      this.ownerName = ownerName;
      this.botName = botName;
    }
  }
}
