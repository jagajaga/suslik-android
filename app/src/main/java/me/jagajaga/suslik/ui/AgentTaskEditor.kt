/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import android.app.AlertDialog
import android.content.DialogInterface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Keyboard
import org.thunderdog.challegram.tool.Screen

/** Lives outside the recycled list so stream updates cannot replace an edit in progress. */
internal class AgentTaskEditor(private val owner: SusAgentsController) {
  private var dialog: AlertDialog? = null
  private var draft: String? = null
  private var baseline: String? = null
  private var reload: ((String) -> Unit)? = null
  private var finish: ((String?) -> Unit)? = null

  fun dismiss() {
    dialog?.dismiss()
    dialog = null
    reload = null
    baseline = null
    finish = null
    draft = null
  }

  fun complete(error: String?) {
    if (dialog?.isShowing == true) finish?.invoke(error)
  }

  fun reloaded(current: String) {
    reload?.invoke(current)
  }

  fun show(original: String, submit: (String, String) -> Unit) {
    if (dialog?.isShowing == true) return
    var expected = original
    val ctx = owner.context()
    val field = EditText(ctx).apply {
      hint = "What should this agent do?"
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
      gravity = Gravity.TOP or Gravity.START
      isVerticalScrollBarEnabled = true
      minLines = 4
      maxLines = 12
      setHorizontallyScrolling(false)
      setTextColor(Theme.textAccentColor())
      setHintTextColor(agentSecondaryColor())
      textSize = 16f
      setLineSpacing(Screen.dp(2f).toFloat(), 1f)
      setText(draft ?: original)
      setSelection(0)
    }
    val message = TextView(ctx).apply {
      setTextColor(Theme.textRedColor())
      accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
      textSize = 14f
      visibility = View.GONE
    }
    val box = LinearLayout(ctx).apply {
      orientation = LinearLayout.VERTICAL
      setPadding(Screen.dp(20f), Screen.dp(8f), Screen.dp(20f), 0)
      addView(message, LinearLayout.LayoutParams(-1, -2))
      addView(field, LinearLayout.LayoutParams(-1, -2, 1f))
    }
    val alert = owner.showAlert(AlertDialog.Builder(ctx, Theme.dialogTheme())
      .setTitle("Edit task")
      .setView(box)
      .setPositiveButton("Save", null)
      .setNeutralButton("Current", null)
      .setNegativeButton("Cancel") { _, _ -> draft = null; baseline = null; Keyboard.hide(field) }) ?: return
    dialog = alert
    alert.setCanceledOnTouchOutside(false)
    alert.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
      WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    val save = alert.getButton(DialogInterface.BUTTON_POSITIVE)
    val cancel = alert.getButton(DialogInterface.BUTTON_NEGATIVE)
    val compare = alert.getButton(DialogInterface.BUTTON_NEUTRAL)
    compare.visibility = View.GONE
    var reviewing = false
    fun busy(value: Boolean) {
      alert.setCancelable(!value)
      save.isEnabled = !value
      cancel.isEnabled = !value
      compare.isEnabled = !value
      field.isEnabled = !value
      save.text = if (value) "Saving…" else if (compare.visibility == View.VISIBLE) "Replace" else "Save"
    }
    fun error(reason: String) {
      message.text = reason
      message.visibility = View.VISIBLE
      field.requestFocus()
    }
    finish = { reason ->
      if (reason == null) {
        Keyboard.hide(field)
        dismiss()
      } else {
        busy(false)
        error(reason)
      }
    }
    fun keepDraft() {
      if (!reviewing) draft = field.text.toString()
      if (baseline == null) baseline = expected
    }
    fun conflict() {
      compare.visibility = View.VISIBLE
      save.text = "Replace"
      error("The task changed elsewhere. Compare the current task with your draft before replacing it.")
    }
    if (draft != null && baseline != original) conflict()
    reload = { latest ->
      busy(false)
      if (latest != expected) {
        expected = latest
        conflict()
      } else {
        error("This change could not be saved. Check the agent’s status before trying again.")
      }
    }
    val input = field.keyListener
    compare.setOnClickListener {
      keepDraft()
      reviewing = !reviewing
      save.isEnabled = !reviewing
      compare.text = if (reviewing) "My draft" else "Current"
      alert.setTitle(if (reviewing) "Current task" else "Edit task")
      field.keyListener = if (reviewing) null else input
      field.setText(if (reviewing) expected else draft)
      field.setSelection(0)
    }
    alert.setOnCancelListener { keepDraft() }
    save.setOnClickListener {
      val goal = field.text.toString().trim()
      val length = goal.codePointCount(0, goal.length)
      when {
        goal.isEmpty() -> error("Enter a task before saving.")
        length > 4000 -> error("Tasks can be up to 4,000 characters. Remove ${length - 4000} to save.")
        goal == expected -> { Keyboard.hide(field); dismiss() }
        else -> {
          keepDraft()
          message.visibility = View.GONE
          busy(true)
          submit(goal, expected)
        }
      }
    }
    field.requestFocus()
    field.post {
      if (alert.isShowing) {
        // Focus initially moves the cursor to the end. Show long tasks from the first line.
        if (draft == null && field.lineCount > field.maxLines) {
          field.setSelection(0)
          field.scrollTo(0, 0)
        }
        Keyboard.show(field)
      }
    }
  }
}
