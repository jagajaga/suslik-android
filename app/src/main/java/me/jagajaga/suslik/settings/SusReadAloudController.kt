/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.settings

import android.content.Context
import android.view.View
import me.jagajaga.suslik.ui.SusReadAloud
import org.json.JSONObject
import org.thunderdog.challegram.R
import org.thunderdog.challegram.component.base.SettingView
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Screen
import org.thunderdog.challegram.ui.ListItem
import java.util.Locale

/**
 * Settings → Read aloud: whose voice reads answers (ElevenLabs through the server, or the phone's), and which
 * ElevenLabs voice; tapping a voice picks it and plays its short Russian + English sample (cached on the server, so
 * a second listen is free). Today's characters against the server's daily limit underneath.
 */
class SusReadAloudController(context: Context, tdlib: Tdlib) : SusList(context, tdlib) {
  override fun getId(): Int = R.id.controller_suslikReadAloud
  override fun getName(): CharSequence = title()

  private var info: JSONObject? = null
  private var refused: String? = null
  private var previewing: String? = null

  override fun items(): List<ListItem> = buildList {
    val eleven = SusReadAloud.useEleven(context())
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("Voice", "Голос"), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikTtsEleven, 0, "ElevenLabs", R.id.btn_suslikTtsEngine, eleven))
    add(ListItem(ListItem.TYPE_SEPARATOR))
    add(ListItem(ListItem.TYPE_RADIO_OPTION, R.id.btn_suslikTtsPhone, 0, tr("Phone voice", "Голос телефона"), R.id.btn_suslikTtsEngine, !eleven))
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr(
      "ElevenLabs reads answers in a natural voice, Russian and English alike, through your server. Without a connection, or if it fails, the phone's voice reads instead. Tap ▶ under an answer to listen, tap again to pause, hold to stop.",
      "ElevenLabs читает ответы естественным голосом, и по-русски, и по-английски, через ваш сервер. Без связи или при ошибке читает голос телефона. Нажмите ▶ под ответом, чтобы слушать, ещё раз — пауза, удерживайте — стоп."), false))
    if (!eleven) return@buildList
    val voices = info?.optJSONArray("voices")
    if (voices == null || voices.length() == 0) {
      refused?.let { add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, it, false).setTextColorId(ColorId.textNegative)) }
      return@buildList
    }
    add(ListItem(ListItem.TYPE_HEADER, 0, 0, tr("ElevenLabs voice", "Голос ElevenLabs"), false).setTextColorId(ColorId.textNeutral))
    add(ListItem(ListItem.TYPE_SHADOW_TOP))
    for (i in 0 until voices.length()) {
      val v = voices.getJSONObject(i)
      if (i > 0) add(ListItem(ListItem.TYPE_SEPARATOR))
      add(ListItem(ListItem.TYPE_VALUED_SETTING_COMPACT_WITH_RADIO, R.id.btn_suslikTtsVoice, 0, v.optString("name"), false).setData(v))
    }
    add(ListItem(ListItem.TYPE_SHADOW_BOTTOM))
    val limits = info?.optJSONObject("limits")
    val used = info?.optLong("usedToday") ?: 0
    val perDay = limits?.optLong("perDay") ?: 0
    add(ListItem(ListItem.TYPE_DESCRIPTION, 0, 0, tr("Tap a voice to hear it.", "Нажмите на голос, чтобы послушать.") +
      if (perDay > 0) " " + String.format(Locale.ROOT, tr("Today: %s of %s characters.", "Сегодня: %s из %s символов."), n(used), n(perDay)) else "", false))
  }

  private fun n(x: Long) = String.format(Locale.getDefault(), "%,d", x).replace(',', ' ')

  private fun chosen(): String = SusReadAloud.voice(context()) ?: info?.optString("defaultVoice").orEmpty()

  override fun bind(item: ListItem, view: SettingView, isUpdate: Boolean) {
    if (item.id != R.id.btn_suslikTtsVoice) return
    val v = item.data as? JSONObject ?: return
    val id = v.optString("id")
    view.setData(if (Locale.getDefault().language == "ru") v.optString("descriptionRu", v.optString("description")) else v.optString("description"))
    view.findRadioView()?.setChecked(id == chosen(), isUpdate)
    view.setInProgress(previewing == id, isUpdate)
    view.forcePadding(Screen.dp(73f), view.forcedPaddingRight)
  }

  override fun onReady() = load()

  private fun load() {
    refused = null
    tdlib.client().send(me.jagajaga.suslik.core.SusFunctions.Api("GET", "/api/v1/tts/voices", null)) { r ->
      org.thunderdog.challegram.tool.UI.post {
        if (isDestroyed) return@post
        when (r) {
          is org.drinkless.tdlib.TdApi.Text -> info = runCatching { JSONObject(r.text) }.getOrNull()
          is org.drinkless.tdlib.TdApi.Error -> refused = tr("ElevenLabs is not available: ", "ElevenLabs недоступен: ") + r.message
        }
        rebuild()
      }
    }
  }

  override fun onClick(v: View) {
    when (v.id) {
      R.id.btn_suslikTtsEleven, R.id.btn_suslikTtsPhone -> {
        adapter.processToggle(v)
        SusReadAloud.setUseEleven(context(), v.id == R.id.btn_suslikTtsEleven)
        rebuild()
      }
      R.id.btn_suslikTtsVoice -> {
        val item = v.tag as? ListItem ?: return
        val voice = item.data as? JSONObject ?: return
        val id = voice.optString("id")
        SusReadAloud.setVoice(context(), id, voice.optString("name"))
        previewing = id
        adapter.updateAllValuedSettingsById(R.id.btn_suslikTtsVoice)
        SusReadAloud.preview(context(), id) {
          if (isDestroyed) return@preview
          if (previewing == id) previewing = null
          adapter.updateAllValuedSettingsById(R.id.btn_suslikTtsVoice)
        }
      }
    }
  }

  override fun destroy() {
    super.destroy()
    SusReadAloud.stopPreview()
  }

  companion object {
    fun title() = tr("Read aloud", "Чтение вслух")

    /** The root row's value: "ElevenLabs · Sarah" or "Phone voice". */
    fun summary(context: Context): String =
      if (SusReadAloud.useEleven(context)) listOfNotNull("ElevenLabs", SusReadAloud.voiceName(context)).joinToString(" · ")
      else tr("Phone voice", "Голос телефона")
  }
}
