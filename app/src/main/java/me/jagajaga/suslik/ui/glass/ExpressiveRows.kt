/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui.glass

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import org.thunderdog.challegram.R
import org.thunderdog.challegram.theme.ColorId
import org.thunderdog.challegram.tool.Drawables
import org.thunderdog.challegram.tool.Paints
import org.thunderdog.challegram.tool.UI
import org.thunderdog.challegram.util.text.Text
import org.thunderdog.challegram.util.text.TextColorSets
import org.thunderdog.challegram.util.text.TextWrapper

/**
 * The list row of every page (SettingView, BetterChatView and their switch) in [Expressive]'s look: the icon in its own
 * coloured shape, the switch and the place of the two lines of text. Telegram X's row views ask for all of it here.
 */
object ExpressiveRows {
  /** Whether rows are drawn in the app's own look (one of its four themes, or the wallpaper's colours). */
  @JvmStatic fun on(): Boolean = DeepGlass.on()

  const val HEIGHT = Expressive.ROW_HEIGHT
  /** A row whose line takes two lines. */
  const val HEIGHT_TWO = 65f
  /** Where a row's text starts when it has no icon. */
  const val PLAIN_START = 14f
  const val END = 12f
  /** Baselines of a row's title and its line, and of a title alone, from the row's top. */
  const val TITLE_Y = 20.5f
  const val LINE_Y = 37.5f
  const val SINGLE_Y = 29.5f
  /** Top of a text block that starts where the title does. */
  const val BLOCK_TOP = 4.5f

  /** The grey of a row that only says something: no colour of its own. */
  const val NEUTRAL = 0xFF8E99A4.toInt()

  private class Look(val symbol: Int, val tone: Expressive.Tone?, val shape: Expressive.Shape)

  private val looks = HashMap<Int, Look>()

  private fun add(symbol: Int, tone: Expressive.Tone?, shape: Expressive.Shape, vararg icons: Int) {
    for (i in icons) looks[i] = Look(symbol, tone, shape)
  }

  init {
    val rose = Expressive.Tone.ROSE; val clay = Expressive.Tone.CLAY; val violet = Expressive.Tone.VIOLET; val leaf = Expressive.Tone.LEAF
    val teal = Expressive.Tone.TEAL; val sky = Expressive.Tone.SKY; val amber = Expressive.Tone.AMBER
    val cookie = Expressive.Shape.COOKIE; val soft = Expressive.Shape.SOFT; val clover = Expressive.Shape.CLOVER
    val sun = Expressive.Shape.SUN; val six = Expressive.Shape.SIX
    // What happened
    add(Symbols.CHECK, leaf, cookie, R.drawable.baseline_check_24)
    add(Symbols.CHECK_CIRCLE, leaf, cookie, R.drawable.baseline_check_circle_24)
    add(Symbols.DONE_ALL, leaf, cookie, R.drawable.baseline_done_all_24)
    add(Symbols.ERROR, rose, sun, R.drawable.baseline_error_24, R.drawable.baseline_report_24)
    add(Symbols.WARNING, amber, sun, R.drawable.baseline_warning_24, R.drawable.baseline_sync_problem_24)
    add(Symbols.INFO, sky, cookie, R.drawable.baseline_info_24, R.drawable.sus_info_outline_24)
    add(Symbols.HELP, sky, cookie, R.drawable.baseline_help_24, R.drawable.baseline_help_outline_24)
    add(Symbols.DELETE, rose, soft, R.drawable.baseline_delete_24, R.drawable.baseline_delete_forever_24)
    add(Symbols.LOGOUT, rose, clover, R.drawable.baseline_logout_24)
    add(Symbols.CLOSE, null, cookie, R.drawable.baseline_close_24)
    add(Symbols.CANCEL, null, cookie, R.drawable.baseline_cancel_24)
    // What it does
    add(Symbols.ADD, sky, cookie, R.drawable.baseline_add_24)
    add(Symbols.EDIT, violet, soft, R.drawable.baseline_edit_24)
    add(Symbols.SYNC, teal, sun, R.drawable.baseline_sync_24, R.drawable.baseline_autorenew_24)
    add(Symbols.REFRESH, teal, sun, R.drawable.baseline_refresh_24, R.drawable.baseline_replay_24)
    add(Symbols.UPDATE, teal, sun, R.drawable.baseline_update_24)
    add(Symbols.UNDO, amber, soft, R.drawable.baseline_undo_24)
    add(Symbols.REPLY, sky, soft, R.drawable.baseline_reply_24)
    add(Symbols.SHARE, sky, six, R.drawable.baseline_share_24)
    add(Symbols.CONTENT_COPY, violet, soft, R.drawable.baseline_content_copy_24)
    add(Symbols.OPEN_IN_NEW, sky, six, R.drawable.baseline_open_in_browser_24, R.drawable.baseline_launch_24)
    add(Symbols.DOWNLOAD, teal, cookie, R.drawable.baseline_file_download_24, R.drawable.baseline_cloud_download_24)
    add(Symbols.UPLOAD, teal, cookie, R.drawable.baseline_file_upload_24)
    add(Symbols.BACKUP, sky, soft, R.drawable.baseline_cloud_done_24, R.drawable.baseline_cloud_upload_24)
    add(Symbols.PAUSE, amber, cookie, R.drawable.baseline_pause_24)
    add(Symbols.STOP, rose, cookie, R.drawable.baseline_stop_24)
    add(Symbols.SEARCH, sky, cookie, R.drawable.baseline_search_24)
    add(Symbols.ARCHIVE, clay, soft, R.drawable.baseline_archive_24)
    add(Symbols.CHECKLIST, leaf, six, R.drawable.baseline_playlist_add_check_24)
    add(Symbols.TUNE, violet, six, R.drawable.baseline_tune_24)
    // What it is about
    add(Symbols.MIC, rose, cookie, R.drawable.baseline_mic_24)
    add(Symbols.GRAPHIC_EQ, violet, cookie, R.drawable.baseline_graphic_eq_24)
    add(Symbols.VOLUME_UP, clay, sun, R.drawable.baseline_volume_up_24)
    add(Symbols.MUSIC_NOTE, rose, clover, R.drawable.baseline_music_note_24)
    add(Symbols.PERSON, leaf, cookie, R.drawable.baseline_person_24, R.drawable.baseline_account_circle_24, R.drawable.baseline_person_add_24)
    add(Symbols.GROUP, rose, clover, R.drawable.baseline_group_24, R.drawable.baseline_group_add_24)
    add(Symbols.CONTACT_PAGE, clay, soft, R.drawable.baseline_perm_contact_calendar_24)
    add(Symbols.CALL, leaf, soft, R.drawable.baseline_phone_24, R.drawable.baseline_call_24)
    add(Symbols.MAIL, clay, soft, R.drawable.baseline_email_24)
    add(Symbols.CHAT_BUBBLE, sky, soft, R.drawable.baseline_chat_bubble_24)
    add(Symbols.FORUM, sky, six, R.drawable.baseline_forum_24)
    add(Symbols.NOTIFICATIONS, rose, sun, R.drawable.baseline_notifications_24)
    add(Symbols.SCHEDULE, amber, cookie, R.drawable.baseline_schedule_24, R.drawable.baseline_access_time_24)
    add(Symbols.HISTORY, amber, sun, R.drawable.baseline_history_24)
    add(Symbols.EVENT, violet, six, R.drawable.baseline_today_24, R.drawable.baseline_date_range_24)
    add(Symbols.BEDTIME, violet, cookie, R.drawable.baseline_bedtime_24)
    add(Symbols.KEY, amber, soft, R.drawable.baseline_vpn_key_24)
    add(Symbols.LOCK, amber, soft, R.drawable.baseline_lock_24)
    add(Symbols.SECURITY, sky, cookie, R.drawable.baseline_security_24)
    add(Symbols.POLICY, sky, cookie, R.drawable.baseline_policy_24)
    add(Symbols.GAVEL, amber, six, R.drawable.baseline_gavel_24)
    add(Symbols.LINK, teal, six, R.drawable.baseline_link_24)
    add(Symbols.LINK_OFF, null, six, R.drawable.baseline_link_off_24)
    add(Symbols.EXTENSION, violet, clover, R.drawable.baseline_extension_24)
    add(Symbols.BUILD, clay, six, R.drawable.baseline_build_24)
    add(Symbols.BUG_REPORT, rose, sun, R.drawable.baseline_bug_report_24)
    add(Symbols.CODE, violet, soft, R.drawable.baseline_code_24)
    add(Symbols.DNS, teal, soft, R.drawable.baseline_storage_24)
    add(Symbols.COMPUTER, leaf, soft, R.drawable.baseline_devices_other_24)
    add(Symbols.SMARTPHONE, teal, soft, R.drawable.baseline_system_update_24)
    add(Symbols.SETTINGS, teal, sun, R.drawable.baseline_settings_24)
    add(Symbols.PALETTE, clay, cookie, R.drawable.baseline_palette_24)
    add(Symbols.PUBLIC, sky, cookie, R.drawable.baseline_public_24)
    add(Symbols.LANGUAGE, sky, cookie, R.drawable.baseline_language_24)
    add(Symbols.TRANSLATE, sky, six, R.drawable.baseline_translate_24)
    add(Symbols.LOCATION_ON, clay, clover, R.drawable.baseline_location_on_24)
    add(Symbols.MAP, leaf, six, R.drawable.baseline_map_24)
    add(Symbols.FLIGHT, sky, cookie, R.drawable.baseline_flight_24)
    add(Symbols.DIRECTIONS_CAR, sky, soft, R.drawable.baseline_directions_car_24)
    add(Symbols.HOME, clay, cookie, R.drawable.baseline_home_24)
    add(Symbols.WORK, clay, soft, R.drawable.baseline_work_24)
    add(Symbols.SCHOOL, amber, six, R.drawable.baseline_school_24)
    add(Symbols.FOLDER, leaf, soft, R.drawable.baseline_folder_24, R.drawable.baseline_folder_copy_24, R.drawable.baseline_create_new_folder_24)
    add(Symbols.DESCRIPTION, teal, soft, R.drawable.baseline_description_24, R.drawable.baseline_insert_drive_file_24, R.drawable.baseline_assignment_24)
    add(Symbols.IMAGE, rose, soft, R.drawable.baseline_image_24)
    add(Symbols.FORMAT_QUOTE, violet, soft, R.drawable.baseline_format_quote_close_24)
    add(Symbols.PSYCHOLOGY, violet, Expressive.Shape.FLOWER, R.drawable.baseline_psychology_24)
    add(Symbols.BUBBLE_CHART, teal, sun, R.drawable.baseline_bubble_chart_24)
    add(Symbols.BAR_CHART, teal, soft, R.drawable.baseline_bar_chart_24)
    add(Symbols.MONITOR_HEART, rose, clover, R.drawable.baseline_monitor_heart_24)
    add(Symbols.FAVORITE, rose, clover, R.drawable.baseline_favorite_24)
    add(Symbols.STAR, amber, sun, R.drawable.baseline_star_24)
    add(Symbols.THUMB_UP, leaf, soft, R.drawable.baseline_thumb_up_24)
    add(Symbols.CREDIT_CARD, amber, soft, R.drawable.baseline_credit_card_24)
    add(Symbols.INBOX, sky, soft, R.drawable.baseline_inbox_24)
    add(Symbols.VISIBILITY, sky, soft, R.drawable.baseline_visibility_24)
    add(Symbols.ACCOUNT_BALANCE_WALLET, amber, soft, R.drawable.baseline_account_balance_wallet_24)
    add(Symbols.ALTERNATE_EMAIL, sky, cookie, R.drawable.baseline_alternate_email_24)
    add(Symbols.BLOCK, rose, cookie, R.drawable.baseline_block_24)
    add(Symbols.BOOKMARK, violet, soft, R.drawable.baseline_bookmark_24)
    add(Symbols.CONTENT_CUT, clay, soft, R.drawable.baseline_content_cut_24)
    add(Symbols.DATA_USAGE, teal, cookie, R.drawable.baseline_data_usage_24)
    add(Symbols.EXPLORE, leaf, cookie, R.drawable.baseline_explore_24)
    add(Symbols.VISIBILITY_OFF, null, soft, R.drawable.baseline_eye_off_24)
    add(Symbols.FINGERPRINT, leaf, cookie, R.drawable.baseline_fingerprint_24)
    add(Symbols.TEXT_FIELDS, violet, soft, R.drawable.baseline_format_text_24)
    add(Symbols.MY_LOCATION, sky, cookie, R.drawable.baseline_gps_fixed_24)
    add(Symbols.SWAP_VERT, teal, six, R.drawable.baseline_import_export_24)
    add(Symbols.LABEL, amber, soft, R.drawable.baseline_label_24)
    add(Symbols.LAYERS, violet, six, R.drawable.baseline_layers_24)
    add(Symbols.ROUTER, teal, soft, R.drawable.baseline_router_24)
    add(Symbols.SEND, sky, six, R.drawable.baseline_send_24)
    add(Symbols.SIGNAL_CELLULAR_ALT, leaf, soft, R.drawable.baseline_signal_cellular_alt_24)
    add(Symbols.SWAP_HORIZ, teal, six, R.drawable.baseline_swap_horiz_24)
    add(Symbols.TAG, amber, cookie, R.drawable.baseline_tag_24)
    add(Symbols.VIDEOCAM, rose, soft, R.drawable.baseline_videocam_24)
    add(Symbols.FLAG, rose, clover, R.drawable.deproko_baseline_flag_filled_24)
    add(Symbols.QR_CODE_SCANNER, sky, soft, R.drawable.xt3000_baseline_qrcode_scan_24)
    add(Symbols.CALL_MERGE, violet, six, R.drawable.templarian_baseline_source_merge_24)
    add(Symbols.ANDROID, leaf, cookie, R.drawable.baseline_android_24)
    add(Symbols.CHAT_BUBBLE, sky, soft, R.drawable.baseline_add_comment_24)
  }

  /** The symbol drawn for the drawable [icon], or 0 when it keeps its own picture. */
  @JvmStatic fun symbolOf(icon: Int): Int = looks[icon]?.symbol ?: 0

  /** The tone of [tile] (a page's own colour for a row's icon): the nearest one by hue; null for a grey. */
  @JvmStatic fun toneOfColor(tile: Int): Expressive.Tone? {
    val hsv = FloatArray(3)
    Color.colorToHSV(tile, hsv)
    if (hsv[1] < .22f) return null
    return when {
      hsv[0] < 8f || hsv[0] >= 320f -> Expressive.Tone.ROSE
      hsv[0] < 28f -> Expressive.Tone.CLAY
      hsv[0] < 65f -> Expressive.Tone.AMBER
      hsv[0] < 155f -> Expressive.Tone.LEAF
      hsv[0] < 195f -> Expressive.Tone.TEAL
      hsv[0] < 238f -> Expressive.Tone.SKY
      else -> Expressive.Tone.VIOLET
    }
  }

  private fun toneOf(icon: Int, tile: Int, colorId: Int): Expressive.Tone? {
    if (tile != 0) return toneOfColor(tile)
    when (colorId) {
      ColorId.iconNegative, ColorId.textNegative -> return Expressive.Tone.ROSE
      ColorId.iconPositive -> return Expressive.Tone.LEAF
    }
    val look = looks[icon]
    if (look != null) return look.tone
    if (icon == 0) return null
    // An icon no row had before: always the same tone, by its name (ids change with every build).
    val name = runCatching { UI.getResources().getResourceEntryName(icon) }.getOrDefault("")
    return Expressive.Tone.entries[Math.floorMod(name.hashCode(), Expressive.Tone.entries.size)]
  }

  /**
   * A row's icon [icon] ([drawable], its picture) in its shape around [cx], [cy], [radius] px. [tile] is the page's own
   * colour for it (0: the icon's usual one), [colorId] the theme colour Telegram X's row asked for.
   */
  @JvmStatic fun drawIcon(c: Canvas, drawable: Drawable, icon: Int, cx: Float, cy: Float, radius: Float, tile: Int, colorId: Int, alpha: Float) {
    val tone = toneOf(icon, tile, colorId)
    val roles = Expressive.roles()
    val look = looks[icon]
    Expressive.drawShape(c, look?.shape ?: Expressive.shapeOf(icon.toLong()), cx, cy, radius, tone?.container() ?: roles.surfaceContainerHighest, alpha)
    val on = tone?.on() ?: roles.onSurfaceVariant
    if (look != null) {
      Expressive.drawSymbol(c, look.symbol, cx, cy, radius * 1.08f, Expressive.fade(on, alpha))
      return
    }
    val s = radius * 1.12f / Math.max(1, Math.max(drawable.minimumWidth, drawable.minimumHeight))
    val save = c.save()
    c.scale(s, s, cx, cy)
    Drawables.draw(c, drawable, cx - drawable.minimumWidth / 2f, cy - drawable.minimumHeight / 2f, if (icon == 0) null else Paints.getPorterDuffPaint(Expressive.fade(on, alpha)))
    c.restoreToCount(save)
  }

  /** The theme colour of a section's header ([Expressive.header]), for views that follow the theme by its colours' ids. */
  @JvmStatic fun headerColorId(): Int = if (Expressive.oneUi()) ColorId.textLight else ColorId.textNeutral

  /** The title of a row whose title may take more lines (SettingView.setText). */
  @JvmStatic fun title(text: String): TextWrapper =
    TextWrapper(text, Paints.robotoStyleProvider(Expressive.TITLE_SP), TextColorSets.Regular.NORMAL).addTextFlags(Text.FLAG_ALL_BOLD)

  /** A flat shape with round ends. */
  @JvmStatic fun drawPill(c: Canvas, l: Float, t: Float, r: Float, b: Float, color: Int) {
    rect.set(l, t, r, b)
    fill.color = color
    c.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, fill)
  }

  // ---------------------------------------------------------------- switch

  const val SWITCH_WIDTH = 42f
  const val SWITCH_HEIGHT = 26f

  private val rect = RectF()
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val line = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }

  /**
   * The switch in [l], [t], [r], [b], [on] from 0 to 1 ([left]: on is at the left, in a right-to-left language), [off] how
   * much it is greyed out.
   */
  @JvmStatic fun drawSwitch(c: Canvas, l: Float, t: Float, r: Float, b: Float, on: Float, left: Boolean, off: Float, alpha: Float) {
    val x = Expressive.roles()
    val a = alpha * (1f - .5f * off)
    val h = b - t
    if (Expressive.oneUi()) { // a plain track and a white knob that fills it
      fill.color = Expressive.fade(mix(if (Expressive.isDark()) 0xFF4B4C53.toInt() else 0xFFC6C8CF.toInt(), x.primary, on), a)
      rect.set(l, t, r, b)
      c.drawRoundRect(rect, h / 2f, h / 2f, fill)
      val inset = Expressive.dp(3f)
      val f = if (left) 1f - on else on
      fill.color = Expressive.fade(Color.WHITE, alpha * (1f - .25f * off))
      c.drawCircle(l + h / 2f + (r - l - h) * f, (t + b) / 2f, h / 2f - inset, fill)
      return
    }
    val outline = mix(x.surfaceContainerHighest, x.onSurfaceVariant, .7f)
    fill.color = Expressive.fade(mix(x.surfaceContainerHighest, x.primary, on), a)
    rect.set(l, t, r, b)
    c.drawRoundRect(rect, h / 2f, h / 2f, fill)
    if (on < 1f) {
      val w = Expressive.dp(2f)
      line.strokeWidth = w
      line.color = Expressive.fade(outline, a * (1f - on))
      rect.inset(w / 2f, w / 2f)
      c.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, line)
    }
    val knob = h * (.29f + .09f * on)
    val at = if (left) 1f - on else on
    val cx = l + h / 2f + (r - l - h) * at
    val cy = (t + b) / 2f
    fill.color = Expressive.fade(mix(outline, x.onPrimary, on), a)
    c.drawCircle(cx, cy, knob, fill)
    if (on > .5f) Expressive.drawSymbol(c, Symbols.CHECK, cx, cy, h * .54f, Expressive.fade(x.primary, a * (on - .5f) * 2f))
  }

  private fun mix(a: Int, b: Int, f: Float): Int = androidx.core.graphics.ColorUtils.blendARGB(a, b, f.coerceIn(0f, 1f))
}
