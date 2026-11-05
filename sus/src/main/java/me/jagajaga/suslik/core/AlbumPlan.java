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
 * split it by kind (photos, music, files) and into tens. The engine draws Telegram's albums within it (TdFactory.albumIds).
 */
public final class AlbumPlan {
  /** The gateway's limit per message (docs/API.md). */
  public static final int MAX_FILES = 20;

  private AlbumPlan () { }

  /** The sends of [content]; with [group] off (the attach sheet's "as separate messages") one per file. */
  public static List<TdApi.Function<?>> functions (long chatId, TdApi.MessageTopic topicId, TdApi.InputMessageReplyTo replyTo, TdApi.MessageSendOptions options, TdApi.InputMessageContent[] content, boolean group) {
    List<TdApi.Function<?>> out = new ArrayList<>();
    int step = group ? MAX_FILES : 1;
    for (int from = 0; from < content.length; from += step) {
      int size = Math.min(step, content.length - from);
      TdApi.InputMessageReplyTo reply = from == 0 ? replyTo : null;
      if (size == 1) {
        out.add(new TdApi.SendMessage(chatId, topicId, reply, options, null, content[from]));
      } else {
        TdApi.InputMessageContent[] slice = new TdApi.InputMessageContent[size];
        System.arraycopy(content, from, slice, 0, size);
        for (TdApi.InputMessageContent c : slice) {
          if (c instanceof TdApi.InputMessageDocument) ((TdApi.InputMessageDocument) c).document.disableContentTypeDetection = true;
        }
        out.add(new TdApi.SendMessageAlbum(chatId, topicId, reply, options, slice));
      }
    }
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
