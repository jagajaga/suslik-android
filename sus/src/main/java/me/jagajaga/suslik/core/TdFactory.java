/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.List;

import org.drinkless.tdlib.TdApi;

/**
 * Builds TdApi objects for Suslik data. Every non-nullable TdApi field is filled, because the
 * Telegram X UI reads them without null checks.
 *
 * Mapping: each conversation is a private chat with its own bot user whose id equals the chat
 * id, so every conversation gets the regular 1:1 bot chat UI and its own title and avatar.
 */
public final class TdFactory {
  private TdFactory () { }

  /** The owner. Chat ids from the gateway start well above this. */
  public static final long MY_USER_ID = 1;

  /** TDLib server message ids are the server id shifted by 20 bits. */
  public static final int MESSAGE_ID_SHIFT = 20;

  public static long toTdMessageId (long gatewayId) {
    return gatewayId << MESSAGE_ID_SHIFT;
  }

  public static long toGatewayMessageId (long tdMessageId) {
    return tdMessageId >> MESSAGE_ID_SHIFT;
  }

  /**
   * One gateway message with several files is shown as several TdApi messages (an album):
   * part i has id {@code toTdMessageId(id) + i}. The upper half of the low bits is left to
   * messages still being sent ({@link #PENDING_ID_BASE}).
   */
  public static final long MAX_PARTS = 1L << (MESSAGE_ID_SHIFT - 1);
  public static final long PENDING_ID_BASE = MAX_PARTS;

  /** Read up to gateway message gatewayId, with all of its parts. */
  public static long readUpToTdId (long gatewayId) {
    return gatewayId <= 0 ? 0 : toTdMessageId(gatewayId) + MAX_PARTS - 1;
  }

  public static TdApi.User me (String ownerName) {
    TdApi.User user = baseUser(MY_USER_ID, ownerName);
    user.type = new TdApi.UserTypeRegular();
    user.status = new TdApi.UserStatusOnline(Integer.MAX_VALUE);
    return user;
  }

  /** Telegram X's built-in accent colours, one per topic category (consistent, not random). */
  static int accentFor (SusModel.ChatInfo chat) {
    switch (chat.avatarCategory == null ? "" : chat.avatarCategory) {
      case "mail": case "writing": return 5;        // blue
      case "fundraising": case "finance": return 3; // green
      case "meetings": case "learning": return 4;   // cyan
      case "legal": case "research": return 2;      // purple
      case "travel": case "shopping": return 1;     // orange
      case "code": return 5;
      case "health": case "personal": case "home": return 6; // pink
      default: return chat.avatarCategory == null || chat.avatarCategory.isEmpty() ? (int) (Math.abs(chat.id) % 7) : 4;
    }
  }

  public static TdApi.User botUser (SusModel.ChatInfo chat) {
    TdApi.User user = baseUser(chat.id, chatTitle(chat));
    user.accentColorId = accentFor(chat);
    TdApi.UserTypeBot bot = new TdApi.UserTypeBot();
    bot.inlineQueryPlaceholder = "";
    user.type = bot;
    user.status = new TdApi.UserStatusEmpty();
    return user;
  }

  private static TdApi.User baseUser (long id, String firstName) {
    TdApi.User user = new TdApi.User();
    user.id = id;
    user.firstName = firstName;
    user.lastName = "";
    user.phoneNumber = "";
    user.languageCode = "";
    user.haveAccess = true;
    user.accentColorId = (int) (Math.abs(id) % 7);
    user.profileAccentColorId = -1;
    return user;
  }

  public static String chatTitle (SusModel.ChatInfo chat) {
    return chat.title == null || chat.title.trim().isEmpty() ? "New chat" : chat.title.trim();
  }

  public static TdApi.UserFullInfo botFullInfo (SusModel.ChatInfo chat, String botName) {
    TdApi.UserFullInfo info = new TdApi.UserFullInfo();
    info.giftSettings = new TdApi.GiftSettings(false, new TdApi.AcceptedGiftTypes(false, false, false, false, false));
    TdApi.BotInfo bot = new TdApi.BotInfo();
    bot.shortDescription = botName == null ? "" : botName;
    bot.description = "";
    bot.commands = new TdApi.BotCommand[0];
    bot.privacyPolicyUrl = "";
    info.botInfo = bot;
    info.bio = new TdApi.FormattedText("", new TdApi.TextEntity[0]);
    return info;
  }

  public static TdApi.UserFullInfo myFullInfo () {
    TdApi.UserFullInfo info = new TdApi.UserFullInfo();
    info.giftSettings = new TdApi.GiftSettings(false, new TdApi.AcceptedGiftTypes(false, false, false, false, false));
    info.bio = new TdApi.FormattedText("", new TdApi.TextEntity[0]);
    return info;
  }

  public static TdApi.ChatList chatList (SusModel.ChatInfo chat) {
    return chat.archived ? new TdApi.ChatListArchive() : new TdApi.ChatListMain();
  }

  /** Ordering like TDLib: newer activity first; unique per chat. */
  public static long order (SusModel.ChatInfo chat) {
    if (chat.lastMessage == null) {
      return 0; // a new chat stays out of the list until its first message
    }
    long time = Math.max(chat.updatedAt, 1);
    return pinnedFirst(chat, (time << 20) | (chat.id & 0xFFFFF));
  }

  /**
   * TDLib gives pinned chats the highest orders, and Telegram X sorts the list by order alone. Among them the gateway's
   * pinned order decides (chats.sync.pins_favourites): a slot above the activity bits, 1 = top; a pin on its way from
   * this phone above all; a gateway without an order leaves them by activity, as before.
   */
  static long pinnedFirst (SusModel.ChatInfo chat, long order) {
    if (!chat.pinned || order == 0) return order;
    long slot = chat.pinOrder < 0 ? PIN_SLOTS : chat.pinOrder == 0 ? 0 : PIN_SLOTS - Math.min(chat.pinOrder, PIN_SLOTS - 1);
    return PINNED_ORDER | (slot << PIN_SHIFT) | (order & ((1L << PIN_SHIFT) - 1));
  }

  static final long PINNED_ORDER = 1L << 61;
  /** Activity orders take 51 bits (seconds << 20); the pinned slot sits above them, below PINNED_ORDER. */
  static final int PIN_SHIFT = 52;
  static final long PIN_SLOTS = 511;

  public static TdApi.ChatPosition position (SusModel.ChatInfo chat) {
    return new TdApi.ChatPosition(chatList(chat), order(chat), chat.pinned, null);
  }

  public static TdApi.Chat chat (SusModel.ChatInfo info, TdApi.Message lastMessage) {
    TdApi.Chat chat = new TdApi.Chat();
    chat.id = info.id;
    chat.type = new TdApi.ChatTypePrivate(info.id);
    chat.title = chatTitle(info);
    chat.accentColorId = accentFor(info);
    chat.profileAccentColorId = -1;
    chat.permissions = permissions();
    chat.lastMessage = lastMessage;
    chat.positions = new TdApi.ChatPosition[] {position(info)};
    chat.chatLists = new TdApi.ChatList[] {chatList(info)};
    chat.canBeDeletedOnlyForSelf = true;
    chat.unreadCount = info.unreadCount;
    chat.lastReadInboxMessageId = readUpToTdId(info.lastReadId);
    chat.lastReadOutboxMessageId = lastMessage != null ? lastMessage.id : 0;
    chat.isMarkedAsUnread = info.markedUnread;
    chat.notificationSettings = notificationSettings(info.muted);
    chat.availableReactions = new TdApi.ChatAvailableReactionsSome(new TdApi.ReactionType[0], 0);
    chat.videoChat = new TdApi.VideoChat(0, false, null);
    chat.clientData = "";
    return chat;
  }

  public static TdApi.ChatPermissions permissions () {
    TdApi.ChatPermissions p = new TdApi.ChatPermissions();
    p.canSendBasicMessages = true;
    p.canSendAudios = true;
    p.canSendDocuments = true;
    p.canSendPhotos = true;
    p.canSendVideos = true;
    p.canSendVideoNotes = false; // voice only: no round video messages (SusEngine.VIDEO_MESSAGES_REFUSED)
    p.canSendVoiceNotes = true;
    p.canSendOtherMessages = false;
    p.canAddLinkPreviews = true;
    return p;
  }

  /** TDLib's "forever" (Telegram X treats a year or more as forever). */
  static final int MUTE_FOREVER = Integer.MAX_VALUE;

  /** Muted or not is all a chat has: no durations, no per-chat sound. */
  public static boolean isMuted (TdApi.ChatNotificationSettings s) {
    return s != null && !s.useDefaultMuteFor && s.muteFor > 0;
  }

  public static TdApi.ChatNotificationSettings notificationSettings (boolean muted) {
    TdApi.ChatNotificationSettings s = new TdApi.ChatNotificationSettings();
    s.useDefaultMuteFor = !muted;
    s.muteFor = muted ? MUTE_FOREVER : 0;
    s.useDefaultSound = true;
    s.useDefaultShowPreview = true;
    s.showPreview = true;
    s.useDefaultMuteStories = true;
    s.useDefaultStorySound = true;
    s.useDefaultShowStoryPoster = true;
    s.useDefaultDisablePinnedMessageNotifications = true;
    s.useDefaultDisableMentionNotifications = true;
    return s;
  }

  public static TdApi.ScopeNotificationSettings scopeNotificationSettings () {
    TdApi.ScopeNotificationSettings s = new TdApi.ScopeNotificationSettings();
    s.showPreview = true;
    return s;
  }

  public static TdApi.Message message (SusModel.MessageInfo info) {
    return message(info, null);
  }

  /** The message as the app shows it: its last part (the one with the text) when it has several files. */
  static TdApi.Message message (SusModel.MessageInfo info, SusFiles files) {
    List<TdApi.Message> parts = messages(info, files);
    return parts.get(parts.size() - 1);
  }

  /** Every TdApi message of a gateway message, oldest part first (see {@link #MAX_PARTS}). */
  static List<TdApi.Message> messages (SusModel.MessageInfo info, SusFiles files) {
    int n = files != null ? (int) Math.min(info.attachments.size(), MAX_PARTS) : 0;
    if (n <= 1) {
      return java.util.Collections.singletonList(single(info, files));
    }
    long base = toTdMessageId(info.id);
    TdApi.FormattedText caption = withCard(info, Mentions.emphasize(Markdown.parse(info.text == null ? "" : Mentions.markdown(info.text, info.mentions), info.streaming)));
    TdApi.FormattedText none = new TdApi.FormattedText("", new TdApi.TextEntity[0]);
    List<TdApi.Message> out = new ArrayList<>(n);
    List<SusModel.AttachmentInfo> shown = mediaFirst(info.attachments.subList(0, n), a -> a.mimeType);
    long[] albums = albumIds(shown, n, base);
    for (int i = 0; i < n; i++) {
      TdApi.Message m = single(info, null);
      m.id = base + i;
      m.mediaAlbumId = albums[i];
      m.content = files.content(shown.get(i), i == n - 1 ? caption : none);
      if (i != n - 1) m.replyMarkup = null; // the card goes with the part that has the text
      out.add(m);
    }
    return out;
  }

  /** How many parts Telegram X draws as one bubble at most (TdConstants.MAX_MESSAGE_GROUP_SIZE); one gateway message may hold more. */
  static final int MAX_ALBUM_BUBBLES = 10;

  /**
   * The bubble of each of a message's first [n] parts: every kind together, as one message is one bubble (the
   * pictures and videos on top, then the file rows, then the text: TGMessageMedia), in runs of at most
   * {@link #MAX_ALBUM_BUBBLES}; a part left alone at the end has none (0). [base] numbers them.
   */
  static long[] albumIds (List<SusModel.AttachmentInfo> attachments, int n, long base) {
    long[] out = new long[n];
    for (int start = 0; start < n; start += MAX_ALBUM_BUBBLES) {
      int end = Math.min(n, start + MAX_ALBUM_BUBBLES);
      if (end - start > 1) for (int i = start; i < end; i++) out[i] = base + start;
    }
    return out;
  }

  /** Pictures and videos first, each kind in its own order: the bubble draws them on top of the file rows. */
  public static <T> List<T> mediaFirst (List<T> items, java.util.function.Function<T, String> mimeType) {
    List<T> media = new ArrayList<>(items.size());
    List<T> rest = new ArrayList<>();
    for (T item : items) {
      String kind = SusFiles.kind(mimeType.apply(item));
      ("photo".equals(kind) || "video".equals(kind) ? media : rest).add(item);
    }
    media.addAll(rest);
    return media;
  }

  private static TdApi.Message single (SusModel.MessageInfo info, SusFiles files) {
    SusEngine.noteFavourite(info.chatId, info.id, info.favourite); // every message the screens get passes here
    TdApi.Message m = new TdApi.Message();
    m.id = toTdMessageId(info.id);
    m.chatId = info.chatId;
    m.senderId = new TdApi.MessageSenderUser(info.fromBot ? info.chatId : MY_USER_ID);
    m.isOutgoing = !info.fromBot;
    m.canBeSaved = true;
    m.date = (int) info.date;
    m.unreadReactions = new TdApi.UnreadReaction[0];
    m.senderTag = "";
    m.authorSignature = "";
    m.summaryLanguageCode = "";
    m.content = files != null && !info.attachments.isEmpty() ? mediaContent(info, files) : content(info);
    m.sendingState = Delivery.sendingState(info);
    m.replyMarkup = !info.fromBot ? null : info.card != null ? CardMarkup.markup(info.card) : Widget.markup(info.widget);
    m.replyTo = replyTo(info.chatId, info.replyTo, info.replyQuote);
    return m;
  }

  /**
   * TDLib's reply header of a message answering gateway message [gatewayId] in the same chat (null for none): the
   * first part of that message, with the quoted part when the owner selected one. Who wrote it is filled in by the
   * engine, which holds the target ({@code SusEngine.fillReply}).
   */
  public static TdApi.MessageReplyTo replyTo (long chatId, long gatewayId, String quote) {
    if (gatewayId <= 0) return null;
    TdApi.MessageReplyToMessage r = new TdApi.MessageReplyToMessage();
    r.chatId = chatId;
    r.messageId = toTdMessageId(gatewayId);
    if (quote != null && !quote.isEmpty()) r.quote = new TdApi.TextQuote(new TdApi.FormattedText(quote, new TdApi.TextEntity[0]), 0, true);
    return r;
  }

  /**
   * The gateway message a reply in the composer answers ({@code InputMessageReplyToMessage.messageId}), or 0: none,
   * another chat's message, or a message still being sent (its local id has no gateway id yet).
   */
  public static long replyTargetGatewayId (TdApi.InputMessageReplyTo r) {
    return replyTargetGatewayId(r, 0);
  }

  /** Also Telegram X's "external" form naming this same chat ([chatId]), which it uses before the reply has a topic. */
  public static long replyTargetGatewayId (TdApi.InputMessageReplyTo r, long chatId) {
    long td;
    if (r instanceof TdApi.InputMessageReplyToMessage) td = ((TdApi.InputMessageReplyToMessage) r).messageId;
    else if (r instanceof TdApi.InputMessageReplyToExternalMessage && chatId != 0 && ((TdApi.InputMessageReplyToExternalMessage) r).chatId == chatId) td = ((TdApi.InputMessageReplyToExternalMessage) r).messageId;
    else return 0;
    if (td <= 0 || (td & ((1L << MESSAGE_ID_SHIFT) - 1)) >= PENDING_ID_BASE) return 0;
    return toGatewayMessageId(td);
  }

  /** The part of the replied message the owner selected, or null for the whole message. */
  public static String replyQuote (TdApi.InputMessageReplyTo r) {
    TdApi.InputTextQuote q = r instanceof TdApi.InputMessageReplyToMessage ? ((TdApi.InputMessageReplyToMessage) r).quote
      : r instanceof TdApi.InputMessageReplyToExternalMessage ? ((TdApi.InputMessageReplyToExternalMessage) r).quote : null;
    String t = q != null && q.text != null && q.text.text != null ? q.text.text.trim() : "";
    return t.isEmpty() ? null : t;
  }

  private static final java.util.Set<Long> streaming = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

  private static long streamingKey (long chatId, long gatewayId) {
    return chatId * 31L + gatewayId;
  }

  /** Whether a bot reply is still being written (the chat's action row waits for it). TDLib's message has no such state. */
  public static boolean isStreaming (long chatId, long tdMessageId) {
    return streaming.contains(streamingKey(chatId, toGatewayMessageId(tdMessageId)));
  }

  public static TdApi.MessageContent content (SusModel.MessageInfo info) {
    if (info.streaming) {
      streaming.add(streamingKey(info.chatId, info.id));
    } else {
      streaming.remove(streamingKey(info.chatId, info.id));
    }
    String text = info.text == null ? "" : info.text;
    if (info.streaming && text.isEmpty()) {
      text = "…";
    }
    TdApi.FormattedText formatted = withCard(info, Mentions.emphasize(Markdown.parse(SkillNotice.linkify(Mentions.markdown(text, info.mentions), info.date), info.streaming)));
    if (formatted.text.isEmpty()) {
      formatted = RichText.carry(formatted, new TdApi.FormattedText(" ", new TdApi.TextEntity[0])); // a drawing without a title has no text
    }
    return new TdApi.MessageText(formatted, null, null);
  }

  /** The only attachment as rich media, the text as its caption. */
  /** The file a message content carries (photo, video, voice, audio, document, sticker), or null. */
  static TdApi.File fileOf (TdApi.MessageContent c) {
    if (c instanceof TdApi.MessagePhoto) {
      TdApi.PhotoSize[] sizes = ((TdApi.MessagePhoto) c).photo.sizes;
      return sizes.length > 0 ? sizes[sizes.length - 1].photo : null;
    }
    if (c instanceof TdApi.MessageVideo) return ((TdApi.MessageVideo) c).video.video;
    if (c instanceof TdApi.MessageVoiceNote) return ((TdApi.MessageVoiceNote) c).voiceNote.voice;
    if (c instanceof TdApi.MessageAudio) return ((TdApi.MessageAudio) c).audio.audio;
    if (c instanceof TdApi.MessageDocument) return ((TdApi.MessageDocument) c).document.document;
    if (c instanceof TdApi.MessageSticker) return ((TdApi.MessageSticker) c).sticker.sticker;
    return null;
  }

  static TdApi.MessageContent mediaContent (SusModel.MessageInfo info, SusFiles files) {
    return files.content(info.attachments.get(0), withCard(info, Mentions.emphasize(Markdown.parse(info.text == null ? "" : Mentions.markdown(info.text, info.mentions), info.streaming))));
  }

  /** A bot reply's text with its card's title and text after it (CardText): shown whole, selectable, copied with it. */
  static TdApi.FormattedText withCard (SusModel.MessageInfo info, TdApi.FormattedText text) {
    return info.fromBot && info.card != null ? CardText.append(text, info.text, info.card) : text;
  }

  /** sendingId of a message the gateway holds but the bot has not got yet (delivery "waiting"): "waiting for the bot". */
  public static final int WAITING_FOR_BOT = -0x5a5a;

  public static boolean isWaitingForBot (TdApi.Message m) {
    return m != null && m.sendingState instanceof TdApi.MessageSendingStatePending && ((TdApi.MessageSendingStatePending) m.sendingState).sendingId == WAITING_FOR_BOT;
  }

  public static TdApi.Message pendingMessage (long chatId, long tdMessageId, String text, int sendingId) {
    TdApi.Message m = new TdApi.Message();
    m.id = tdMessageId;
    m.chatId = chatId;
    m.senderId = new TdApi.MessageSenderUser(MY_USER_ID);
    m.isOutgoing = true;
    m.canBeSaved = true;
    m.date = (int) (System.currentTimeMillis() / 1000L);
    m.sendingState = new TdApi.MessageSendingStatePending(sendingId);
    m.unreadReactions = new TdApi.UnreadReaction[0];
    m.senderTag = "";
    m.authorSignature = "";
    m.summaryLanguageCode = "";
    m.content = new TdApi.MessageText(Mentions.emphasize(Markdown.parse(text)), null, null);
    return m;
  }

  /**
   * What the app may do with a message: copy, save, share/forward (to other apps or another
   * Suslik chat), reply by quoting, and delete on this device. The gateway cannot edit, pin or
   * delete messages for everyone (they live in OpenClaw's transcript).
   */
  public static TdApi.MessageProperties properties (TdApi.Message m) {
    TdApi.MessageProperties p = new TdApi.MessageProperties();
    boolean sent = m.sendingState == null;
    p.canBeCopied = true;
    p.canBeSaved = true;
    p.canBeForwarded = sent;
    p.canBeReplied = sent;
    p.canBeDeletedOnlyForSelf = true;
    // A message that failed to send can be corrected and sent again (SusEngine.editUnsent); sent ones cannot.
    p.canBeEdited = m.sendingState instanceof TdApi.MessageSendingStateFailed;
    p.customEmojiIds = new long[0];
    return p;
  }

  public static TdApi.Error error (int code, String message) {
    return new TdApi.Error(code, message);
  }
}
