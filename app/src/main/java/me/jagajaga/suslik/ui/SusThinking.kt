/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.content.Context
import me.jagajaga.suslik.core.TdFactory
import me.jagajaga.suslik.core.ThinkingSteps
import me.jagajaga.suslik.settings.tr
import org.drinkless.tdlib.TdApi
import org.thunderdog.challegram.R
import org.thunderdog.challegram.ui.MessagesController
import java.io.File

/**
 * Thinking steps in the app (what the bot does during a turn, from the gateway's live `activity` events): the chat's
 * live element and "Thought for" pills ([SusThinkingDecoration]), the "thinking…" status in the chat list and header
 * (Telegram X's status manager asks [statusText]), "Show steps" on a reply and its sheet ([SusThinkingSheet]).
 */
// feature: chat.thinking
object SusThinking {
  /** Once per process: finished steps are kept next to the app's other files. */
  @JvmStatic
  fun install(context: Context) {
    ThinkingSteps.setStorage(File(context.filesDir, "suslik-thinking-steps.json"))
  }

  /** The chat action's text while the bot works through steps (Telegram X adds the animated dots). */
  @JvmStatic
  fun statusText(): String = tr("thinking", "думает")

  @JvmStatic
  fun attach(c: MessagesController, list: androidx.recyclerview.widget.RecyclerView, chatId: Long) {
    if (me.jagajaga.suslik.core.LocalChats.isLocal(chatId)) return // transcripts have no bot
    SusThinkingDecoration.attach(c, list, chatId)
    SusBackgroundDecoration.attach(c, list, chatId) // after it: background work goes under the live element
  }

  /** The finished steps of a reply (any of its parts), or null. */
  @JvmStatic
  fun stepsOf(messages: Array<TdApi.Message>?): ThinkingSteps.Run? {
    for (m in messages ?: return null) {
      if (m.isOutgoing) continue
      ThinkingSteps.forMessage(m.chatId, TdFactory.toGatewayMessageId(m.id))?.let { return it }
    }
    return null
  }

  /** Long-press menu of a reply: "Show steps" (only when it has them). */
  @JvmStatic
  fun showStepsLabel(): String = tr("Show steps", "Показать шаги")

  @JvmStatic
  fun showSteps(c: MessagesController, messages: Array<TdApi.Message>?): Boolean {
    val run = stepsOf(messages) ?: return false
    SusThinkingSheet.show(c, run)
    return true
  }

  /** The icon of a step's kind (Telegram X's own icons). */
  fun icon(kind: String): Int = when (kind) {
    "thinking" -> R.drawable.baseline_bubble_chart_24
    "memory" -> R.drawable.baseline_history_24
    "note" -> R.drawable.baseline_description_24
    "command" -> R.drawable.baseline_code_24
    "browse" -> R.drawable.baseline_language_24
    "agent" -> R.drawable.baseline_group_24
    "wait" -> R.drawable.baseline_schedule_24
    else -> R.drawable.baseline_build_24
  }

  /** A step as a list row: a thinking step says what it thought about, when the model gave a summary. */
  fun rowText(s: ThinkingSteps.Step, ru: Boolean): String =
    if (s.kind == "thinking" && s.summary.isNotEmpty()) s.summary else s.label.ifEmpty { if (ru) "Шаг" else "Step" }
}
