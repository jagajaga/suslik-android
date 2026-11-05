/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Read-only chats that exist only on the phone (a meeting transcript shown through Telegram X's own chat screen).
 * A local chat is a basic group: every speaker is a member user with a name and an accent colour, the owner's lines
 * are outgoing messages. Telegram X asks for them with the usual TdApi functions; {@link #handle} answers those
 * that concern a local chat or one of its users, everything else goes on to the server-backed engine.
 * Runs on the engine thread.
 */
public final class LocalChats {
  /** One voice in the chat. [userId] 0 = the owner (lines become outgoing). */
  public static final class Speaker {
    public final int speaker;
    public final String name;
    public final int accentColorId;
    public final boolean owner;
    /** Shown in the avatar instead of initials (e.g. "?" for a voice nobody named), or null. */
    public final String avatarText;

    public Speaker (int speaker, String name, int accentColorId, boolean owner, String avatarText) {
      this.speaker = speaker;
      this.name = name;
      this.accentColorId = accentColorId;
      this.owner = owner;
      this.avatarText = avatarText;
    }
  }

  /** One line of the transcript, [offset] seconds after the chat's base date. */
  public static final class Line {
    public final int speaker;
    public final double offset;
    public final String text;

    public Line (int speaker, double offset, String text) {
      this.speaker = speaker;
      this.offset = offset;
      this.text = text;
    }
  }

  /** Basic group ids from here up; chat id = -group id, as in TDLib. */
  static final long GROUP_BASE = 900_000_000L;
  /** Speaker user ids: USER_BASE + slot * 1000 + speaker. Far above any gateway chat id. */
  static final long USER_BASE = 8_000_000_000L;

  private static final Map<Long, Long> BASE_DATES = new ConcurrentHashMap<>();

  private static final class Local {
    final int slot;
    TdApi.Chat chat;
    TdApi.BasicGroup group;
    final Map<Long, TdApi.User> users = new HashMap<>();
    final List<TdApi.Message> messages = new ArrayList<>(); // oldest first; id = (index + 1) << 20
    long baseDate;

    Local (int slot) {
      this.slot = slot;
    }
  }

  private final Map<String, Local> byKey = new HashMap<>();
  private final Map<Long, Local> byChat = new HashMap<>();
  private final Map<Long, Local> byUser = new HashMap<>();

  /** True for a chat this class serves. */
  public static boolean isLocal (long chatId) {
    return BASE_DATES.containsKey(chatId);
  }

  /** A local chat's line time as the offset into the recording ("9:21", "1:02:10"), else null. */
  public static String timeLabel (long chatId, long date) {
    Long base = BASE_DATES.get(chatId);
    if (base == null) return null;
    long s = Math.max(0, date - base);
    return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
      : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
  }

  static long messageId (int index) {
    return ((long) index + 1) << TdFactory.MESSAGE_ID_SHIFT;
  }

  static int indexOf (long messageId) {
    return (int) (messageId >> TdFactory.MESSAGE_ID_SHIFT) - 1;
  }

  /** Stores (or replaces) a chat; [emit] gets the updates Telegram X needs to know its users, group and chat. */
  TdApi.Chat put (SusFunctions.PutLocalChat f, java.util.function.Consumer<TdApi.Update> emit, Map<Long, String> avatarText) {
    Local l = byKey.get(f.key);
    if (l == null) {
      l = new Local(byKey.size());
      byKey.put(f.key, l);
    }
    long groupId = GROUP_BASE + l.slot;
    long chatId = -groupId;
    for (Long id : l.users.keySet()) byUser.remove(id);
    l.users.clear();
    l.messages.clear();
    l.baseDate = f.baseDate;

    Map<Integer, Long> userOf = new HashMap<>();
    for (Speaker s : f.speakers) {
      long userId = s.owner ? TdFactory.MY_USER_ID : USER_BASE + l.slot * 1000L + s.speaker;
      userOf.put(s.speaker, userId);
      if (s.owner) continue;
      TdApi.User u = new TdApi.User();
      u.id = userId;
      u.firstName = s.name;
      u.lastName = "";
      u.phoneNumber = "";
      u.languageCode = "";
      u.haveAccess = true;
      u.accentColorId = s.accentColorId;
      u.profileAccentColorId = -1;
      u.type = new TdApi.UserTypeRegular();
      u.status = new TdApi.UserStatusEmpty();
      l.users.put(userId, u);
      byUser.put(userId, l);
      if (s.avatarText != null) avatarText.put(userId, s.avatarText);
      else avatarText.remove(userId);
    }

    for (int i = 0; i < f.lines.length; i++) {
      Line line = f.lines[i];
      Long sender = userOf.get(line.speaker);
      if (sender == null) sender = TdFactory.MY_USER_ID;
      TdApi.Message m = new TdApi.Message();
      m.id = messageId(i);
      m.chatId = chatId;
      m.senderId = new TdApi.MessageSenderUser(sender);
      m.isOutgoing = sender == TdFactory.MY_USER_ID;
      m.canBeSaved = true;
      m.date = (int) (f.baseDate + (long) line.offset);
      m.unreadReactions = new TdApi.UnreadReaction[0];
      m.senderTag = "";
      m.authorSignature = "";
      m.summaryLanguageCode = "";
      m.content = new TdApi.MessageText(new TdApi.FormattedText(line.text == null ? "" : line.text, new TdApi.TextEntity[0]), null, null);
      l.messages.add(m);
    }

    TdApi.ChatPermissions none = new TdApi.ChatPermissions();
    l.group = new TdApi.BasicGroup(groupId, l.users.size() + 1, new TdApi.ChatMemberStatusMember(0), true, 0);
    TdApi.Chat chat = new TdApi.Chat();
    chat.id = chatId;
    chat.type = new TdApi.ChatTypeBasicGroup(groupId);
    chat.title = f.title == null ? "" : f.title;
    chat.accentColorId = 4;
    chat.profileAccentColorId = -1;
    chat.permissions = none;
    chat.lastMessage = l.messages.isEmpty() ? null : l.messages.get(l.messages.size() - 1);
    chat.positions = new TdApi.ChatPosition[0];
    chat.chatLists = new TdApi.ChatList[0];
    chat.lastReadInboxMessageId = chat.lastMessage != null ? chat.lastMessage.id : 0;
    chat.lastReadOutboxMessageId = chat.lastReadInboxMessageId;
    chat.notificationSettings = TdFactory.notificationSettings(false);
    chat.availableReactions = new TdApi.ChatAvailableReactionsSome(new TdApi.ReactionType[0], 0);
    chat.videoChat = new TdApi.VideoChat(0, false, null);
    chat.clientData = "";
    l.chat = chat;
    byChat.put(chatId, l);
    BASE_DATES.put(chatId, f.baseDate);

    for (TdApi.User u : l.users.values()) emit.accept(new TdApi.UpdateUser(u));
    emit.accept(new TdApi.UpdateBasicGroup(l.group));
    emit.accept(new TdApi.UpdateNewChat(chat));
    return chat;
  }

  private TdApi.Message find (long chatId, long messageId) {
    Local l = byChat.get(chatId);
    if (l == null) return null;
    int i = indexOf(messageId);
    return i >= 0 && i < l.messages.size() && l.messages.get(i).id == messageId ? l.messages.get(i) : null;
  }

  private static TdApi.Error notFound (String what) {
    return new TdApi.Error(404, what + " not found");
  }

  /** The answer to [f] when it concerns a local chat or user, else null (not ours). */
  TdApi.Object handle (TdApi.Function<?> f) {
    switch (f.getConstructor()) {
      case TdApi.GetChat.CONSTRUCTOR: {
        Local l = byChat.get(((TdApi.GetChat) f).chatId);
        return l != null ? l.chat : null;
      }
      case TdApi.OpenChat.CONSTRUCTOR:
        return byChat.containsKey(((TdApi.OpenChat) f).chatId) ? new TdApi.Ok() : null;
      case TdApi.CloseChat.CONSTRUCTOR:
        return byChat.containsKey(((TdApi.CloseChat) f).chatId) ? new TdApi.Ok() : null;
      case TdApi.ViewMessages.CONSTRUCTOR:
        return byChat.containsKey(((TdApi.ViewMessages) f).chatId) ? new TdApi.Ok() : null;
      case TdApi.SetChatDraftMessage.CONSTRUCTOR:
        return byChat.containsKey(((TdApi.SetChatDraftMessage) f).chatId) ? new TdApi.Ok() : null;
      case TdApi.GetChatPinnedMessage.CONSTRUCTOR:
        return byChat.containsKey(((TdApi.GetChatPinnedMessage) f).chatId) ? notFound("Message") : null;
      case TdApi.GetChatHistory.CONSTRUCTOR:
        return history((TdApi.GetChatHistory) f);
      case TdApi.GetMessage.CONSTRUCTOR: {
        TdApi.GetMessage g = (TdApi.GetMessage) f;
        if (!byChat.containsKey(g.chatId)) return null;
        TdApi.Message m = find(g.chatId, g.messageId);
        return m != null ? m : notFound("Message");
      }
      case TdApi.GetMessageLocally.CONSTRUCTOR: {
        TdApi.GetMessageLocally g = (TdApi.GetMessageLocally) f;
        if (!byChat.containsKey(g.chatId)) return null;
        TdApi.Message m = find(g.chatId, g.messageId);
        return m != null ? m : notFound("Message");
      }
      case TdApi.GetMessageProperties.CONSTRUCTOR: {
        TdApi.GetMessageProperties g = (TdApi.GetMessageProperties) f;
        if (!byChat.containsKey(g.chatId)) return null;
        TdApi.Message m = find(g.chatId, g.messageId);
        if (m == null) return notFound("Message");
        TdApi.MessageProperties p = TdFactory.properties(m);
        p.canBeDeletedOnlyForSelf = false;
        p.canBeDeletedForAllUsers = false;
        p.canBeEdited = false;
        return p;
      }
      case TdApi.GetMessages.CONSTRUCTOR: {
        TdApi.GetMessages g = (TdApi.GetMessages) f;
        if (!byChat.containsKey(g.chatId)) return null;
        TdApi.Message[] out = new TdApi.Message[g.messageIds.length];
        int n = 0;
        for (int i = 0; i < out.length; i++) {
          out[i] = find(g.chatId, g.messageIds[i]);
          if (out[i] != null) n++;
        }
        return new TdApi.Messages(n, out);
      }
      case TdApi.GetChatMessageCount.CONSTRUCTOR: {
        Local l = byChat.get(((TdApi.GetChatMessageCount) f).chatId);
        return l != null ? new TdApi.Count(l.messages.size()) : null;
      }
      case TdApi.SearchChatMessages.CONSTRUCTOR:
        return search((TdApi.SearchChatMessages) f);
      case TdApi.GetUser.CONSTRUCTOR: {
        long id = ((TdApi.GetUser) f).userId;
        Local l = byUser.get(id);
        return l != null ? l.users.get(id) : null;
      }
      case TdApi.GetUserFullInfo.CONSTRUCTOR: {
        if (!byUser.containsKey(((TdApi.GetUserFullInfo) f).userId)) return null;
        return TdFactory.myFullInfo();
      }
      case TdApi.GetBasicGroup.CONSTRUCTOR: {
        Local l = byChat.get(-((TdApi.GetBasicGroup) f).basicGroupId);
        return l != null ? l.group : null;
      }
      case TdApi.GetBasicGroupFullInfo.CONSTRUCTOR: {
        Local l = byChat.get(-((TdApi.GetBasicGroupFullInfo) f).basicGroupId);
        if (l == null) return null;
        TdApi.BasicGroupFullInfo info = new TdApi.BasicGroupFullInfo();
        info.description = "";
        info.members = new TdApi.ChatMember[0];
        info.botCommands = new TdApi.BotCommands[0];
        return info;
      }
      default:
        return null;
    }
  }

  private TdApi.Object history (TdApi.GetChatHistory g) {
    Local l = byChat.get(g.chatId);
    if (l == null) return null;
    int size = l.messages.size();
    int limit = Math.max(1, Math.min(g.limit, 100));
    int offset = Math.min(0, Math.max(g.offset, -99));
    // The anchor: the newest message at or below fromMessageId (0 = the newest of all).
    int anchor = g.fromMessageId == 0 ? size - 1 : Math.min(size - 1, indexOf(g.fromMessageId));
    if (g.fromMessageId != 0 && anchor >= 0 && anchor < size && l.messages.get(anchor).id > g.fromMessageId) anchor--;
    int top = Math.min(size - 1, anchor - offset); // -offset newer ones
    List<TdApi.Message> out = new ArrayList<>();
    for (int i = top; i >= 0 && out.size() < limit; i--) out.add(l.messages.get(i));
    return new TdApi.Messages(out.size(), out.toArray(new TdApi.Message[0]));
  }

  private TdApi.Object search (TdApi.SearchChatMessages q) {
    Local l = byChat.get(q.chatId);
    if (l == null) return null;
    if (q.filter != null && !(q.filter instanceof TdApi.SearchMessagesFilterEmpty)) {
      return new TdApi.FoundChatMessages(0, new TdApi.Message[0], 0); // nothing pinned, no media
    }
    String needle = q.query == null ? "" : q.query.trim().toLowerCase(Locale.ROOT);
    List<TdApi.Message> out = new ArrayList<>();
    int start = q.fromMessageId == 0 ? l.messages.size() - 1 : indexOf(q.fromMessageId) - 1;
    for (int i = Math.min(start, l.messages.size() - 1); i >= 0 && out.size() < Math.max(1, q.limit); i--) {
      TdApi.Message m = l.messages.get(i);
      String text = ((TdApi.MessageText) m.content).text.text.toLowerCase(Locale.ROOT);
      if (needle.isEmpty() || text.contains(needle)) out.add(m);
    }
    long next = out.size() == 0 ? 0 : out.get(out.size() - 1).id;
    return new TdApi.FoundChatMessages(out.size(), out.toArray(new TdApi.Message[0]), out.isEmpty() ? 0 : next);
  }
}
