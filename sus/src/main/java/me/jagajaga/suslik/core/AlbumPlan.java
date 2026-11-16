/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayList;
import java.util.List;

/**
 * How files picked together become sends. The bot takes one gateway message as one turn, and a gateway message holds up
 * to {@link #MAX_FILES} files of any kinds, so everything sent together is one SendMessageAlbum, where Telegram X would
 * split it by kind (photos, music, files) and into tens. The engine draws Telegram's albums within it (TdFactory.albumIds)
 * and shows what is past the limit as failed bubbles (SusEngine.startAttachments), never as a second turn for the bot.
 */
// feature: chat.attach
public final class AlbumPlan {
  /** The gateway's limit per message (docs/API.md). */
  public static final int MAX_FILES = 20;

  private AlbumPlan () { }

  /** The sends of [content]; with [group] off (the attach sheet's "as separate messages") one per file. */
  public static List<TdApi.Function<?>> functions (long chatId, TdApi.MessageTopic topicId, TdApi.InputMessageReplyTo replyTo, TdApi.MessageSendOptions options, TdApi.InputMessageContent[] content, boolean group) {
    List<TdApi.Function<?>> out = new ArrayList<>();
    if (content.length == 0) return out;
    if (!group || content.length == 1) {
      for (int i = 0; i < content.length; i++) out.add(new TdApi.SendMessage(chatId, topicId, i == 0 ? replyTo : null, options, null, content[i]));
      return out;
    }
    for (TdApi.InputMessageContent c : content) {
      if (c instanceof TdApi.InputMessageDocument) ((TdApi.InputMessageDocument) c).document.disableContentTypeDetection = true;
    }
    out.add(new TdApi.SendMessageAlbum(chatId, topicId, replyTo, options, content));
    return out;
  }

  /** Sends made separately for what was picked together (files, then music): the same sends as one group. */
  public static List<TdApi.Function<?>> merge (List<TdApi.Function<?>> functions) {
    long chatId = 0;
    TdApi.MessageTopic topicId = null;
    TdApi.InputMessageReplyTo replyTo = null;
    TdApi.MessageSendOptions options = null;
    List<TdApi.InputMessageContent> content = new ArrayList<>();
    for (TdApi.Function<?> f : functions) {
      if (f instanceof TdApi.SendMessage) {
        TdApi.SendMessage s = (TdApi.SendMessage) f;
        if (content.isEmpty()) {
          chatId = s.chatId;
          topicId = s.topicId;
          options = s.options;
        }
        if (replyTo == null) replyTo = s.replyTo;
        content.add(s.inputMessageContent);
      } else if (f instanceof TdApi.SendMessageAlbum) {
        TdApi.SendMessageAlbum a = (TdApi.SendMessageAlbum) f;
        if (content.isEmpty()) {
          chatId = a.chatId;
          topicId = a.topicId;
          options = a.options;
        }
        if (replyTo == null) replyTo = a.replyTo;
        java.util.Collections.addAll(content, a.inputMessageContents);
      } else {
        return functions;
      }
    }
    return content.isEmpty() ? functions : functions(chatId, topicId, replyTo, options, content.toArray(new TdApi.InputMessageContent[0]), true);
  }
}
