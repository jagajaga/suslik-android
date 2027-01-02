/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui;

import org.drinkless.tdlib.TdApi;
import org.thunderdog.challegram.navigation.ViewController;
import org.thunderdog.challegram.tool.UI;

import me.jagajaga.suslik.core.SusFunctions;

/** Suslik-specific actions wired into Telegram X screens. */
public final class SusActions {
  private SusActions () { }

  /**
   * Starts a new conversation with the bot (a new OpenClaw session) and opens it. From a folder tab it is started in
   * that folder (feature chats.tidy.hint: the gateway files it there and compares its first message with the folder's
   * recent chats).
   */
  // feature: chats.new
  public static void newChat (ViewController<?> context) {
    newChat(context, null);
  }

  /**
   * The microphone in the chat list's field: a new chat that records at once, hands-free; its own Send sends it. The
   * permission comes first: with no microphone there is no chat, which would stay behind empty.
   */
  public static void speak (ViewController<?> context) {
    Runnable start = () -> newChat(context, () -> record(context.context(), 50));
    // The request calls back only when it had to ask.
    boolean asked = context.context().permissions().requestRecordAudioPermissions(granted -> {
      if (context.isDestroyed()) return;
      if (granted) {
        start.run();
      } else {
        context.openMissingMicrophonePermissionAlert();
      }
    });
    if (!asked) start.run();
  }

  /** Waits for the chat to be on screen: the recorder refuses while the screens still move. */
  private static void record (org.thunderdog.challegram.BaseActivity activity, int tries) {
    if (activity.isDestroyed()) return;
    if (activity.getRecordAudioVideoController().isOpen()) return;
    boolean ready = !activity.isActivityBusyWithSomething() && activity.navigation().getCurrentStackItem() instanceof org.thunderdog.challegram.ui.MessagesController;
    if (ready && activity.getRecordAudioVideoController().suslikStartHandsFree()) {
      android.util.Log.i("Suslik", "speak: recording in the new chat");
    } else if (tries > 0) {
      UI.post(() -> record(activity, tries - 1), 100L);
    }
  }

  private static void newChat (ViewController<?> context, Runnable then) {
    int folderId = context instanceof org.thunderdog.challegram.ui.MainController ? ((org.thunderdog.challegram.ui.MainController) context).suslikCurrentFolderId() : 0;
    context.tdlib().client().send(new SusFunctions.CreateChat("", folderId), result -> {
      if (result.getConstructor() == TdApi.Chat.CONSTRUCTOR) {
        long chatId = ((TdApi.Chat) result).id;
        context.tdlib().ui().post(() -> {
          if (!context.isDestroyed()) {
            context.tdlib().ui().openChat(context, chatId, then != null ? new org.thunderdog.challegram.telegram.TdlibUi.ChatOpenParameters().onDone(then) : null);
          }
        });
      } else if (result.getConstructor() == TdApi.Error.CONSTRUCTOR) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(result, null), android.widget.Toast.LENGTH_LONG);
      }
    });
  }

  /** Asks for a new name and renames the chat (stored on the gateway). */
  // feature: chats.actions
  public static void rename (ViewController<?> context, long chatId) {
    String current = context.tdlib().chatTitle(chatId);
    context.openInputAlert(SusStrings.get(SusStrings.RENAME_CHAT), SusStrings.get(SusStrings.NEW_CHAT_TITLE),
      org.thunderdog.challegram.R.string.Save, org.thunderdog.challegram.R.string.Cancel, current, (inputView, result) -> {
        String title = result.trim();
        if (title.isEmpty()) return false;
        context.tdlib().client().send(new TdApi.SetChatTitle(chatId, title), r -> {
          if (r.getConstructor() == TdApi.Error.CONSTRUCTOR) {
            UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), android.widget.Toast.LENGTH_LONG);
          }
        });
        return true;
      }, true);
  }

  /** Asks the gateway for a new avatar picture, or to show only the emoji. */
  // feature: chats.picture
  public static void avatar (ViewController<?> context, long chatId, boolean regenerate) {
    context.tdlib().client().send(new SusFunctions.ChatAvatar(chatId, regenerate), r -> {
      if (r.getConstructor() == TdApi.Error.CONSTRUCTOR) {
        UI.showToast(me.jagajaga.suslik.core.PlainReason.of(r, null), android.widget.Toast.LENGTH_LONG);
      } else if (regenerate) {
        UI.showToast(SusStrings.get(SusStrings.AVATAR_QUEUED), android.widget.Toast.LENGTH_SHORT);
      }
    });
  }
}
