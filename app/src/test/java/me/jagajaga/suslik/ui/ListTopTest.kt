package me.jagajaga.suslik.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The chat list at rest at the top under the frosted header: which row shows first (ListTop). */
class ListTopTest {
  private val bar = 275      // the header's height: the list's top padding at 1080 px
  private val row = 206      // a chat row
  private val gap = 31       // the 12 dp under the archive
  private val screen = 2400

  private fun first(vararg rows: IntArray) =
    ListTop.firstShowing(IntArray(rows.size) { rows[it][1] }, IntArray(rows.size) { rows[it][2] }, IntArray(rows.size) { rows[it][0] }, bar, screen)

  @Test
  fun aCollapsedArchiveUnderTheBarIsNotShowing() {
    // Collapsed, the archive's decoration (top -(row + gap), bottom gap) leaves it no height of its own: it sits at the
    // padding's edge, drawn under the bar. The owner's report: it was read as showing, expanded and collapsed again.
    val archive = intArrayOf(0, bar, bar)
    val chat1 = intArrayOf(1, bar, bar + row)
    val chat2 = intArrayOf(2, bar + row, bar + 2 * row)
    assertEquals(1, first(archive, chat1, chat2))
  }

  @Test
  fun anExpandedArchiveAtTheTopShows() {
    assertEquals(0, first(intArrayOf(0, bar, bar + row + gap), intArrayOf(1, bar + row + gap, bar + 2 * row + gap)))
    // Pulled half under the bar: still the first row showing.
    assertEquals(0, first(intArrayOf(0, bar - row / 2, bar + row / 2 + gap), intArrayOf(1, bar + row / 2 + gap, bar + 3 * row / 2 + gap)))
  }

  @Test
  fun rowsScrolledUnderTheBarDoNotCount() {
    // Fully under the bar (bottom at the padding's edge), as Telegram X's list without the bar counted rows above it.
    assertEquals(3, first(intArrayOf(2, bar - row, bar), intArrayOf(3, bar, bar + row), intArrayOf(4, bar + row, bar + 2 * row)))
    // Children in any order.
    assertEquals(3, first(intArrayOf(4, bar + row, bar + 2 * row), intArrayOf(3, bar - 10, bar + row - 10), intArrayOf(2, bar - row - 10, bar - 10)))
  }

  @Test
  fun withoutTheBarItIsTheListsOwnFirstVisibleRow() {
    assertEquals(1, ListTop.firstShowing(intArrayOf(-row, -5, 200), intArrayOf(0, 200, 400), intArrayOf(0, 1, 2), 0, screen))
    assertEquals(-1, ListTop.firstShowing(IntArray(0), IntArray(0), IntArray(0), 0, screen))
  }
}
