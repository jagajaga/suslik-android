/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.skills

import android.widget.Toast
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.ui.SusApi
import org.json.JSONObject
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.tool.UI

/**
 * The assistant's learned skills (OpenClaw's skill workshop), read-only, through the gateway (/api/v1/skills). A tap on
 * a skill named in a "💾 Learned: updated `x`" notice opens it over the chat (owner: "I want to be able to
 * click and see it").
 */
// feature: skills
object SusSkills {
  /** [atMs]: when the notice was posted (its change is the one shown); 0 = the latest change. */
  // feature: chat.skill_notices
  @JvmStatic
  fun open(activity: MainActivity, name: String, atMs: Long) {
    load(name, atMs) { skill ->
      if (activity.isFinishing) return@load
      activity.navigation().navigateTo(SusSkillController(activity, activity.currentTdlib(), skill))
    }
  }

  fun load(name: String, atMs: Long, then: (Skill) -> Unit) {
    if (SusDemo.isActive) {
      SkillsDemo.skill(name)?.let { then(it) } ?: UI.showToast("No skill called $name", Toast.LENGTH_LONG)
      return
    }
    val path = "/api/v1/skills/" + SusApi.q(name) + if (atMs > 0) "?at=$atMs" else ""
    SusApi.call("GET", path, null) { json, err ->
      UI.post {
        val skill = json?.let { runCatching { Skill.parse(JSONObject(it)) }.getOrNull() }
        if (skill == null) UI.showToast(err ?: me.jagajaga.suslik.core.PlainReason.FAILED, Toast.LENGTH_LONG) else then(skill)
      }
    }
  }
}
