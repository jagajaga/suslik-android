// SPDX-License-Identifier: GPL-3.0-or-later
package me.jagajaga.suslik.connect

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import me.jagajaga.suslik.core.AiAccount
import me.jagajaga.suslik.core.AiAccount.Mode
import me.jagajaga.suslik.core.SecretsClient
import me.jagajaga.suslik.core.SusEngine
import me.jagajaga.suslik.secure.action
import me.jagajaga.suslik.secure.multi
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import me.jagajaga.suslik.settings.addHeader
import me.jagajaga.suslik.settings.addNote
import org.json.JSONArray
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.theme.Theme
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.ui.ListItem
import java.util.concurrent.Executors

/** Bound to one app sign-in. No links, tickets or codes in preferences, navigation arguments or logs. */
internal class AiSession {
  private val demo = SusDemo.isActive
  private val login = SusEngine.signIn()
  private var ticket: String? = null
  private val example by lazy {
    JSONObject().put("ready", JSONArray(Mode.values().map { it.id })).put("selected", Mode.CLAUDE.id)
      .put("circle", JSONObject().put("order", JSONArray(listOf(Mode.CLAUDE.id, Mode.CODEX.id))))
  }

  companion object {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "ai-account").apply { isDaemon = true } }
  }

  fun request(action: String, mode: Mode? = null, rule: JSONObject? = null, done: (JSONObject?) -> Unit) {
    if (demo) {
      if (action == "circle") example.put("circle", rule).put("result", "saved")
      if (action == "use") example.put("selected", mode?.id).put("result", "switched")
      return done(example)
    }
    io.execute {
      val response = if (login != null && login.id == SusEngine.signIn()?.id) {
        val client = SecretsClient(SecretsClient.http(login.server, login.token, 10), SusConnect.offlineText())
        runCatching { send(client, action, mode, rule) }.getOrNull()
      } else null
      UI.post { done(response?.takeIf { login?.id == SusEngine.signIn()?.id }) }
    }
  }

  private fun send(client: SecretsClient, action: String, mode: Mode?, rule: JSONObject?): JSONObject? {
    fun post(body: JSONObject) = client.call("POST", AiAccount.CONTROL, body.toString()).takeIf { it.ok() }?.json()
    if (ticket == null) {
      val link = client.get(AiAccount.ENTRY).takeIf { it.ok() }?.json()
      val once = AiAccount.entry(link) ?: return null
      val opened = post(JSONObject().put("action", "open").put("ticket", once))
      ticket = AiAccount.ticket(opened?.optString("ticket")) ?: return null
    }
    val result = post(JSONObject().put("action", action).put("ticket", ticket).put("mode", mode?.id).put("circle", rule))
    if (result?.optString("error") == "expired") ticket = null
    return result
  }
}

// feature: connect.extensions
internal class SusAiAccountController(context: Context, tdlib: Tdlib) : SusConnectPage(context, tdlib) {
  override fun getId() = R.id.controller_suslikAi
  override fun getName() = "AI account"
  private val session = AiSession()
  private val timer = Handler(Looper.getMainLooper())
  private val poll = Runnable { if (isFocused && !isDestroyed) reload() }
  private var state: AiAccount? = null
  private var message = "Checking your accounts…"
  private var deviceCode: String? = null
  private var loading = false
  private var failed = false
  private var reconnect = 0

  override fun reload() = request("status")

  override fun onBlur() {
    timer.removeCallbacks(poll)
    super.onBlur()
  }

  override fun destroy() {
    timer.removeCallbacks(poll)
    super.destroy()
  }

  private fun request(operation: String, mode: Mode? = null) {
    if (loading || isDestroyed) return
    timer.removeCallbacks(poll)
    loading = true
    if (operation != "status" || failed) {
      state = null
      failed = false
      message = if (operation == "connect") "Starting sign-in…" else "Checking your account…"
      rebuild()
    }
    session.request(operation, mode) { data ->
      if (isDestroyed) return@request
      loading = false
      state = null
      deviceCode = null
      if (data != null) reconnect = 0
      when {
        data == null && (operation != "status" || reconnect > 0) && ++reconnect <= 30 -> {
          message = "Reconnecting to Suslik…"
          timer.postDelayed(poll, 3000)
        }
        data == null || data.has("error") -> {
          message = "Couldn't check your accounts. Refresh before making another change."
          failed = true
          reconnect = 0
        }
        data.has("busy") -> {
          deviceCode = data.optString("code").takeIf { it.matches(Regex("[A-Z0-9-]{6,24}")) }
          message = if (data.optString("busy") == "use") "Switching accounts…" else "Waiting for OpenAI approval…"
          reconnect = 1
          timer.postDelayed(poll, 2500)
        }
        data.has("ready") -> {
          val account = AiAccount(data)
          state = account
          val result = when (data.optString("result")) {
            "saved" -> "Circle saved. "
            "connected" -> "Codex connected. Choose it to switch. "
            "failed" -> "The change failed. Check your account and try again. "
            else -> ""
          }
          message = result + (account.selected?.let { "Using ${it.title} for chats, agents and memory." }
            ?: (account.chat?.let { "Chat uses ${it.title}. " }.orEmpty() + "Choose one account for all tasks."))
        }
        else -> {
          failed = true
          message = "Your server didn't return any account details."
        }
      }
      rebuild()
    }
  }

  override fun items(): List<ListItem> = buildList {
    addNote(message)
    if (failed) addCard(listOf(action(R.id.btn_suslikAiRetry, R.drawable.baseline_sync_24, "Refresh")))
    deviceCode?.let { code ->
      addCard(listOf(multi(0, 0, "Enter this code on OpenAI", code, code.length),
        action(R.id.btn_suslikAiOpen, R.drawable.baseline_open_in_browser_24, "Open OpenAI")))
      addNote("Only enter the code if you started this sign-in. Return here after approving it.")
    }
    val account = state ?: return@buildList
    addHeader("Accounts")
    addCard(Mode.values().map { mode ->
      val active = mode == account.selected
      val status = when {
        active -> "Active"
        mode in account.connected -> "Connected"
        mode == Mode.CODEX -> "Connect with ChatGPT"
        mode.paid() -> "Add a key in Secrets"
        else -> "Connect Claude on your server"
      }
      val icon = when {
        active -> R.drawable.baseline_check_circle_24
        mode.paid() -> R.drawable.baseline_vpn_key_24
        else -> R.drawable.baseline_account_circle_24
      }
      multi(R.id.btn_suslikAiAccount, icon, "$status · ${mode.detail}", mode.title, payload = mode)
    })
    if (account.hasCircle) {
      val rule = when {
        !account.enabled -> "Off"
        account.selected !in account.order -> "Paused"
        else -> "On"
      }
      addCard(listOf(action(R.id.btn_suslikAiCircle, R.drawable.baseline_sync_24, "Switch circle · $rule")))
      addNote("Choose the account order and when to switch automatically.")
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikAiRetry -> reload()
      R.id.btn_suslikAiOpen -> if (deviceCode != null) openBrowser("https://auth.openai.com/codex/device")
      R.id.btn_suslikAiCircle -> state?.let { navigateTo(SusExtensionRouter.circle(context(), tdlib, session, it)) }
      R.id.btn_suslikAiAccount -> {
        val mode = ((v.tag as? ListItem)?.data as? me.jagajaga.suslik.secure.Multi)?.payload as? Mode ?: return
        val current = state ?: return
        if (mode == current.selected) return
        if (mode !in current.connected) {
          if (mode == Mode.CODEX) request("connect")
          else choose(listOf(if (mode.paid()) "Open Secrets" else "Connect Claude on your server first")) {
            if (mode.paid()) navigateTo(me.jagajaga.suslik.secure.SusSecretsController(context(), tdlib))
          }
          return
        }
        val billing = if (mode.paid()) "Usage will be billed to this API key." else "Usage counts toward your subscription."
        showOptions("Use ${mode.title} for chats, agents and memory? $billing",
          intArrayOf(R.id.btn_suslikAiAccount, R.id.btn_cancel), arrayOf("Use ${mode.title}", "Cancel"),
          intArrayOf(OptionColor.NORMAL, OptionColor.NORMAL), intArrayOf(R.drawable.baseline_check_24, R.drawable.baseline_cancel_24)) { _, button ->
          if (button == R.id.btn_suslikAiAccount) request("use", mode)
          true
        }
      }
    }
  }
}

internal class SusCircleController(context: Context, tdlib: Tdlib, private val session: AiSession, state: AiAccount) : SusConnectPage(context, tdlib) {
  override fun getId() = R.id.controller_suslikCircle
  override fun getName() = "Switch circle"
  override fun reload() = Unit

  // Keep the draft local so Back discards it.
  private val circle = AiAccount(state)
  private var sending = false
  private var error: String? = null

  private fun toggle(id: Int, label: String, checked: Boolean) =
    ListItem(ListItem.TYPE_RADIO_SETTING, id, 0, label, false).setData(checked)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(toggle(R.id.btn_suslikAiEnabled, "Switch automatically", circle.enabled)))
    addHeader("Account order")
    addCard(buildList {
      for (mode in circle.order) add(ListItem(ListItem.TYPE_CUSTOM_SINGLE, 0).setData(mode))
      if (circle.connected.any { it !in circle.order }) add(action(R.id.btn_suslikAiAdd, R.drawable.baseline_add_24, "Add account"))
    })
    addNote("After the last account, Suslik starts again at the first. Unavailable accounts are skipped.")
    addHeader("Switch when")
    addCard(listOfNotNull(
      toggle(R.id.btn_suslikAiLimits, "Usage limit reached", circle.limits),
      toggle(R.id.btn_suslikAiOutages, "Service unavailable", circle.outages),
      if (circle.hasKeys()) toggle(R.id.btn_suslikAiPaid, "Allow API charges", circle.paid) else null
    ))
    if (circle.hasKeys()) addNote("Switching to an API key bills all subsequent usage to that key.")
    error?.let { addNote(it, ColorId.textNegative) }
    val problem = circle.problem()
    if (problem != null) addNote(problem)
    else addCard(listOf(action(R.id.btn_suslikAiSave, R.drawable.baseline_check_24, if (sending) "Saving…" else "Save circle")))
  }

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.viewType == ListItem.TYPE_RADIO_SETTING) {
      view.setAllowMultiLineName(true)
      view.toggler.setRadioEnabled(item.data == true, isUpdate)
    } else super.bind(item, view, isUpdate)
  }

  override fun createRow(): View = LinearLayout(context()).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = Screen.dp(54f)
    setPadding(Screen.dp(16f), 0, Screen.dp(6f), 0)
    addView(TextView(context).apply { textSize = 16f }, Screen.dp(56f), ViewGroup.LayoutParams.WRAP_CONTENT)
    addView(TextView(context).apply { textSize = 16f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    repeat(2) {
      addView(TextView(context).apply { textSize = 24f; gravity = Gravity.CENTER; isFocusable = true }, Screen.dp(48f), Screen.dp(48f))
    }
  }

  override fun bindRow(item: ListItem, view: View) {
    val mode = item.data as Mode
    val index = circle.order.indexOf(mode)
    val row = view as LinearLayout
    val tag = if (mode == circle.selected) " · Active" else if (mode !in circle.connected) " · Offline" else ""
    (row.getChildAt(0) as TextView).apply {
      text = (index + 1).toString()
      gravity = Gravity.CENTER_VERTICAL
      setPadding(Screen.dp(10f), 0, 0, 0)
      setTextColor(Theme.getColor(ColorId.textLight))
    }
    (row.getChildAt(1) as TextView).apply {
      text = "${mode.title}$tag"
      setTextColor(Theme.getColor(ColorId.text))
    }
    fun button(i: Int, label: String, description: String, click: () -> Unit) {
      (row.getChildAt(i + 1) as TextView).apply {
        text = label
        setTextColor(Theme.getColor(ColorId.textNeutral))
        contentDescription = description
        visibility = if (i == 1 && index == 0) View.INVISIBLE else View.VISIBLE
        setOnClickListener {
          if (!sending && index >= 0 && circle.order.getOrNull(index) == mode) {
            click()
            rebuild()
          }
        }
      }
    }
    button(1, "↑", "Move ${mode.title} up") { java.util.Collections.swap(circle.order, index, index - 1) }
    button(2, "−", "Remove ${mode.title}") { circle.order.remove(mode) }
  }

  override fun onClick(v: View) {
    if (sending) return
    error = null
    when (v.id) {
      R.id.btn_suslikAiEnabled -> circle.enabled = !circle.enabled
      R.id.btn_suslikAiLimits -> circle.limits = !circle.limits
      R.id.btn_suslikAiOutages -> circle.outages = !circle.outages
      R.id.btn_suslikAiPaid -> circle.paid = !circle.paid
      R.id.btn_suslikAiAdd -> {
        val choices = circle.connected.filterNot { it in circle.order }
        return choose(choices.map { it.title }) { circle.add(choices[it]); rebuild() }
      }
      R.id.btn_suslikAiSave -> {
        if (circle.problem() != null) return
        sending = true
        rebuild()
        return session.request("circle", rule = circle.circle()) { response ->
          if (!isDestroyed) {
            sending = false
            if (response?.optString("result") == "saved") navigateBack()
            else {
              error = "Couldn't confirm the change. Go back and check the account order."
              rebuild()
            }
          }
        }
      }
    }
    rebuild()
  }
}
