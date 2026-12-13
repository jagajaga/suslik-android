/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.memory

import android.content.Context
import android.view.View
import me.jagajaga.suslik.core.Contours
import me.jagajaga.suslik.settings.SusDemo
import me.jagajaga.suslik.settings.addCard
import org.thunderdog.challegram.R
import org.thunderdog.challegram.telegram.Tdlib
import org.thunderdog.challegram.ui.ListItem

/**
 * A new contour's name and description (Add a contour, on the page or in the proposal), or the two contours one is
 * split into: Telegram X's text fields on the page's cards, the hints and the button the answer's words. On the page,
 * Save first shows the server's preview (adding a contour sorts everything again; a split sorts the contour's items
 * again) and asks with its button, and needs the server; in the proposal it only adds to his list, saved later at once.
 * The fields hold at most what the server takes (a name 40 characters, a description 300).
 */
// feature: contours.edit
class SusContourFormController private constructor(
  context: Context, tdlib: Tdlib, private val kind: Kind, private val splitting: Contours.Contour?,
  private val done: ((String, String) -> Unit)?,
) : SusContoursBase(context, tdlib) {
  enum class Kind { ADD, ADD_TO_PROPOSAL, SPLIT }

  companion object {
    /** Add a contour to his saved list (the page). */
    fun add(host: SusContoursBase) = host.navigateTo(SusContourFormController(host.context(), host.tdlib(), Kind.ADD, null, null))

    /** Add a contour to the proposal he is editing: [done] gets its name and description. */
    fun addTo(host: SusContoursBase, done: (String, String) -> Unit) =
      host.navigateTo(SusContourFormController(host.context(), host.tdlib(), Kind.ADD_TO_PROPOSAL, null, done))

    /** Split [c] in two. */
    fun split(host: SusContoursBase, c: Contours.Contour) = host.navigateTo(SusContourFormController(host.context(), host.tdlib(), Kind.SPLIT, c, null))
  }

  override fun getId(): Int = R.id.controller_suslikContourForm
  override fun getName(): CharSequence = w(if (kind == Kind.SPLIT) Contours.W_SPLIT else Contours.W_ADD_CONTOUR).orEmpty()
  override val pageLoads: Boolean get() = false
  override val words: Contours.Words get() = Contours.Words.NONE

  private fun field(id: Int, hint: String?, max: Int) = ListItem(ListItem.TYPE_EDITTEXT_NO_PADDING, id, 0, hint.orEmpty())
    .setStringValue("").setInputFilters(arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(max)))

  private val name1 = field(R.id.edit_suslikContourName1, w(Contours.W_NAME), 40)
  private val description1 = field(R.id.edit_suslikContourDescription1, w(Contours.W_DESCRIPTION), 300)
  private val name2 = field(R.id.edit_suslikContourName2, w(Contours.W_NAME), 40)
  private val description2 = field(R.id.edit_suslikContourDescription2, w(Contours.W_DESCRIPTION), 300)

  override fun items(): List<ListItem> = buildList {
    add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    splitting?.let { c -> addCard(listOf(SusMemoryRows.row(R.id.btn_suslikContourHeader, R.drawable.baseline_label_24, SusMemoryRows.Info(c.name, c.lines().ifEmpty { null }, SusMemoryRows.GREEN)))) }
    if (splitting != null) add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
    addCard(listOf(name1, description1))
    if (kind == Kind.SPLIT) {
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(name2, description2))
    }
    w(Contours.W_SAVE)?.let { save ->
      add(ListItem(ListItem.TYPE_EMPTY_OFFSET_SMALL))
      addCard(listOf(button(R.id.btn_suslikContourFormSave, R.drawable.baseline_check_24, save, SusMemoryRows.GREEN)))
    }
  }

  private fun v(i: ListItem): String = i.stringValue.orEmpty().trim()

  override fun onClick(v: View) {
    if (v.id != R.id.btn_suslikContourFormSave) return
    val n1 = v(name1)
    if (n1.isEmpty()) return
    when (kind) {
      Kind.ADD_TO_PROPOSAL -> {
        done?.invoke(n1, v(description1))
        navigateBack()
      }
      Kind.ADD -> withPreview(Contours.previewAdd(n1, v(description1)), false) {
        sendNow(Contours.add(n1, v(description1))) { _ ->
          if (SusDemo.isActive) android.util.Log.i("Suslik", "contour added: $n1")
          navigateBack()
        }
      }
      Kind.SPLIT -> {
        val c = splitting ?: return
        val n2 = v(name2)
        if (n2.isEmpty()) return
        withPreview(Contours.previewSplit(c, n1, v(description1), n2, v(description2)), false) {
          sendNow(Contours.split(c, n1, v(description1), n2, v(description2))) { _ ->
            if (SusDemo.isActive) android.util.Log.i("Suslik", "contour split: ${c.id} → $n1, $n2")
            navigateBack()
          }
        }
      }
    }
  }

  override fun load() {}
}
