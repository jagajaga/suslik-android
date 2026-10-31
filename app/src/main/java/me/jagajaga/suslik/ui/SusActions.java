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

  /** Starts a new conversation with the bot (a new OpenClaw session) and opens it. */
  public static void newChat (ViewController<?> context) {
    context.tdlib().client().send(new SusFunctions.CreateChat(""), result -> {
      if (result.getConstructor() == TdApi.Chat.CONSTRUCTOR) {
        long chatId = ((TdApi.Chat) result).id;
        context.tdlib().ui().post(() -> {
          if (!context.isDestroyed()) {
            context.tdlib().ui().openChat(context, chatId, null);
          }
        });
      } else if (result.getConstructor() == TdApi.Error.CONSTRUCTOR) {
        UI.showToast(((TdApi.Error) result).message, android.widget.Toast.LENGTH_LONG);
      }
    });
  }
}
