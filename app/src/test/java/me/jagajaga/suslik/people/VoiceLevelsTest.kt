package me.jagajaga.suslik.people

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelsTest {
  @Test
  fun loudestBarIsFullAndQuietStaysVisible() {
    // A quiet half, then speech: the bars follow the loudness.
    val energy = List(500) { 10.0 } + List(500) { 1000.0 }
    val levels = loudnessLevels(energy, 100)
    assertEquals(100, levels.size)
    assertEquals(31, levels.maxOrNull()!!.toInt())
    assertTrue(levels.take(50).all { it in 1..2 })
    assertTrue(levels.drop(50).all { it.toInt() == 31 })
  }

  @Test
  fun shortClipStillFillsEveryBar() {
    val levels = loudnessLevels(listOf(5.0, 50.0, 500.0), 100)
    assertEquals(100, levels.size)
    assertTrue(levels.all { it >= 1 })
    assertEquals(31, levels.last().toInt())
  }

  @Test
  fun silenceIsASliver() {
    assertTrue(loudnessLevels(emptyList(), 10).all { it.toInt() == 1 })
    assertTrue(loudnessLevels(List(20) { 0.0 }, 10).all { it.toInt() == 1 })
  }
}
