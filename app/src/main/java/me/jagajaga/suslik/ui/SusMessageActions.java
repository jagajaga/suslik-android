/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import android.widget.Toast;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.R;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.tool.UI;
import org.thunderdog.challegram.ui.MessagesController;

import java.util.ArrayList;
import java.util.List;

import me.vkryl.core.collection.IntList;
import org.thunderdog.challegram.util.StringList;

import me.jagajaga.suslik.core.SusFunctions;

/**
 * Suslik's message actions on top of Telegram X's menu: select, select text, reply (Telegram's reply bar; a failed
 * message or a transcript line is quoted into a composer instead), forward to another Suslik chat, continue in a new chat
 * (SusNewThread), open a file with another app and save files.
 * Share / Copy / Delete stay Telegram X's (Share is Suslik's own, see {@link SusShare}).
 */
// feature: chat.message_actions
public final class SusMessageActions {
  private SusMessageActions () { }

  /** Adds the actions that make sense for these messages (one bubble: one message or an album). */
  public static void addOptions (TdApi.Message[] messages, boolean isSent, boolean isFailed, IntList ids, IntList icons, StringList strings) {
    add(ids, icons, strings, R.id.btn_messageSelect, R.drawable.baseline_playlist_add_check_24, SusStrings.SELECT);
    if (SusShare.hasText(messages)) {
      add(ids, icons, strings, R.id.btn_suslikSelectText, R.drawable.baseline_format_text_24, SusStrings.SELECT_TEXT);
    }
    // A failed message is text on this phone: quoting it works, forwarding (a server copy) does not.
    if (isFailed) add(ids, icons, strings, R.id.btn_suslikReply, R.drawable.baseline_reply_24, SusStrings.REPLY);
    if (!isSent) return;
    add(ids, icons, strings, R.id.btn_suslikReply, R.drawable.baseline_reply_24, SusStrings.REPLY);
    if (!me.jagajaga.suslik.core.LocalChats.isLocal(messages[0].chatId)) { // a transcript line exists only on this phone
      add(ids, icons, strings, R.id.btn_suslikForward, R.drawable.baseline_forward_24, SusStrings.FORWARD);
    }
    // This message and what follows it, carried on in a new chat (the server makes it).
    // feature: chats.new_thread
    if (me.jagajaga.suslik.core.NewThread.offered(isSent, me.jagajaga.suslik.core.LocalChats.isLocal(messages[0].chatId), oneMessage(messages))) {
      ids.append(R.id.btn_suslikContinueNew);
      icons.append(R.drawable.baseline_add_comment_24);
      strings.append(SusNewThread.label());
    }
    // One message (an album's parts are one): its star.
    if (!me.jagajaga.suslik.core.LocalChats.isLocal(messages[0].chatId) && oneMessage(messages)) {
      boolean starred = me.jagajaga.suslik.core.SusEngine.isFavourite(messages[0].chatId, messages[0].id);
      add(ids, icons, strings, R.id.btn_suslikFavourite, starred ? R.drawable.baseline_star_24 : R.drawable.baseline_star_border_24,
        starred ? SusStrings.FAV_REMOVE : SusStrings.FAV_ADD);
    }
    if (!me.jagajaga.suslik.core.LocalChats.isLocal(messages[0].chatId) && oneMessage(messages)) {
      add(ids, icons, strings, R.id.btn_suslikExportMessage, R.drawable.baseline_file_upload_24, SusStrings.EXPORT_MESSAGE);
    }
    if (SusShare.hasFiles(messages)) {
      if (messages.length == 1) {
        add(ids, icons, strings, R.id.btn_suslikOpenWith, R.drawable.baseline_open_in_browser_24, SusStrings.OPEN_WITH);
      }
      add(ids, icons, strings, R.id.btn_suslikSave, R.drawable.baseline_file_download_24, SusStrings.SAVE_DOWNLOADS);
    }
  }

  /** All parts of one gateway message (an album is several TdApi messages). */
  static boolean oneMessage (TdApi.Message[] messages) {
    long first = me.jagajaga.suslik.core.TdFactory.toGatewayMessageId(messages[0].id);
    for (TdApi.Message m : messages) if (m.chatId != messages[0].chatId || me.jagajaga.suslik.core.TdFactory.toGatewayMessageId(m.id) != first) return false;
    return true;
  }

  /** Stars the message or takes the star off; says so in a toast. */
  private static void toggleFavourite (MessagesController c, TdApi.Message m) {
    boolean on = !me.jagajaga.suslik.core.SusEngine.isFavourite(m.chatId, m.id);
    c.tdlib().client().send(new me.jagajaga.suslik.core.SusFunctions.SetFavourite(m.chatId, m.id, on), r -> UI.post(() -> {
      if (r instanceof TdApi.Error) UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), Toast.LENGTH_SHORT);
      else UI.showToast(SusStrings.get(on ? SusStrings.FAV_ADDED : SusStrings.FAV_REMOVED), Toast.LENGTH_SHORT);
    }));
  }

  private static void add (IntList ids, IntList icons, StringList strings, int id, int icon, int string) {
    ids.append(id);
    icons.append(icon);
    strings.append(SusStrings.get(string));
  }

  /** Handles a Suslik action from the message menu or the selection bar. */
  // feature: chat.reply
  public static boolean handle (MessagesController c, int id, TdApi.Message[] messages) {
    if (messages == null || messages.length == 0) return false;
    if (id == R.id.btn_suslikFavourite) {
      toggleFavourite(c, messages[0]);
      return true;
    }
    if (id == R.id.btn_suslikContinueNew) { // feature: chats.new_thread
      SusNewThread.start(c, messages[0]);
      return true;
    }
    if (id == R.id.btn_suslikSelectText) {
      TdApi.FormattedText text = null;
      for (TdApi.Message m : messages) {
        TdApi.FormattedText t = SusShare.formattedOf(m.content);
        if (t != null && t.text != null && !t.text.trim().isEmpty()) text = t; // an album's text is on its last part
      }
      SusTextController.open(c, text);
      return true;
    } else if (id == R.id.btn_suslikReply) {
      if (me.jagajaga.suslik.core.LocalChats.isLocal(c.getChatId())) { // a transcript: reply in the meeting's chat
        SusShare.markdownOf(c, messages, text -> me.jagajaga.suslik.meetings.SusTranscript.replyInChat(c, quote(text)));
        return true;
      }
      TdApi.Message target = messages[messages.length - 1];
      if (target.sendingState == null) {
        // Telegram's reply bar: the sent bubble gets the quote header and the bot learns what it answers.
        c.suslikReply(target, null);
      } else {
        // A failed message has no server copy to answer: it is quoted into the composer instead.
        SusShare.markdownOf(c, messages, text -> c.suslikInsertQuote(quote(text)));
      }
      return true;
    } else if (id == R.id.btn_suslikForward) {
      forward(c, messages);
      return true;
    } else if (id == R.id.btn_suslikOpenWith) {
      SusShare.openWith(c, messages[0]);
      return true;
    } else if (id == R.id.btn_suslikSave) {
      SusShare.saveToDownloads(c, messages);
      return true;
    } else if (id == R.id.btn_suslikExportMessage) {
      SusShare.exportMessage(c, messages);
      return true;
    } else if (id == R.id.btn_suslikShareSheet) {
      SusShare.share(c, messages);
      return true;
    }
    return false;
  }

  /** "> " before every line, then a blank line, ready for the answer. */
  static String quote (String text) {
    if (text == null || text.trim().isEmpty()) return "";
    StringBuilder b = new StringBuilder();
    for (String line : text.trim().split("\n", -1)) {
      b.append(line.isEmpty() ? ">" : "> " + line).append('\n');
    }
    return b.append('\n').toString();
  }

  /** Selection bar's share button: Android's share sheet, or another Suslik chat. */
  public static void shareOrForward (MessagesController c, TdApi.Message[] messages, Runnable after) {
    c.showOptions(null, new int[] {R.id.btn_suslikShareSheet, R.id.btn_suslikForward},
      new String[] {SusStrings.get(SusStrings.SHARE), SusStrings.get(SusStrings.FORWARD)}, null,
      new int[] {R.drawable.baseline_share_24, R.drawable.baseline_forward_24}, (itemView, id) -> {
        handle(c, id, messages);
        if (after != null) after.run();
        return true;
      });
  }

  /**
   * Picks a chat from the regular chat list (Telegram X's chat list in picker mode: avatars, last messages, search) and
   * sends the messages there, this chat included; a pencil in the header forwards into a new chat. Telegram chats are
   * read-only (owner: "allow to forward to itself, and chat selection there must be like a regular chat
   * list"; it was a list of titles that left this chat out).
   */
  // feature: chat.forward
  public static void forward (MessagesController c, TdApi.Message[] messages) {
    long fromChatId = messages[0].chatId;
    long[] messageIds = new long[messages.length];
    for (int i = 0; i < messages.length; i++) messageIds[i] = messages[i].id;
    org.thunderdog.challegram.ui.ChatsController picker = new org.thunderdog.challegram.ui.ChatsController(c.context(), c.tdlib());
    picker.setArguments(new org.thunderdog.challegram.ui.ChatsController.Arguments(new org.thunderdog.challegram.ui.ChatsController.PickerDelegate() {
      @Override
      public boolean onChatPicked (TdApi.Chat chat, Runnable onDone) {
        if ("telegram".equals(me.jagajaga.suslik.core.SusEngine.chatOrigin(chat.id))) {
          UI.showToast("Telegram chats are read-only here", Toast.LENGTH_SHORT);
          return false;
        }
        android.util.Log.i("Suslik", "forward picked chat=" + chat.id + " from=" + fromChatId);
        picker.navigateBack();
        sendForward(c, fromChatId, messageIds, chat.id, false);
        return false; // stay where the forward started
      }

      @Override
      public String getTitle () {
        return SusStrings.get(SusStrings.FORWARD_TO);
      }

      @Override
      public boolean hasNewChat () {
        return true;
      }

      @Override
      public void onNewChat () {
        picker.navigateBack();
        c.tdlib().client().send(new SusFunctions.CreateChat(""), chat -> {
          if (chat instanceof TdApi.Chat) {
            sendForward(c, fromChatId, messageIds, ((TdApi.Chat) chat).id, true);
          } else if (chat instanceof TdApi.Error) {
            UI.post(() -> UI.showToast(me.jagajaga.suslik.core.PlainReason.of(chat, null), Toast.LENGTH_LONG));
          }
        });
      }
    }));
    c.navigateTo(picker);
  }

  private static void sendForward (MessagesController c, long fromChatId, long[] messageIds, long toChatId, boolean open) {
    c.tdlib().client().send(new SusFunctions.Forward(fromChatId, messageIds, toChatId), res -> UI.post(() -> {
      if (res instanceof TdApi.Error) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(res, null), Toast.LENGTH_LONG);
      } else {
        android.util.Log.i("Suslik", "forward done to=" + toChatId);
        UI.showToast(SusStrings.get(SusStrings.FORWARDED), Toast.LENGTH_SHORT);
        if (open && !c.isDestroyed()) c.tdlib().ui().openChat(c, toChatId, null);
      }
    }));
  }
}
