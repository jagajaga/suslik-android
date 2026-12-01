/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sign-in's "Try the demo" and Settings' "Leave the demo" (feature: auth.sign_in), worded as on the Mac and iPhone. */
class SusTryDemoTest {
  @Test fun theWordsAreTheAppleAppsWordsInSentenceCase() {
    assertEquals("Try the demo", SusStrings.get(SusStrings.TRY_DEMO))
    assertEquals("Leave the demo", SusStrings.get(SusStrings.LEAVE_DEMO))
  }

  @Test fun theSignInNoLongerAsksToTypeDemo() {
    assertFalse(SusStrings.get(SusStrings.LOGIN_FOOTER).contains("demo"))
  }

  private fun source(path: String): String {
    val roots = listOf(File("src/main/java"), File("app/src/main/java"))
    val root = roots.first { File(it, path).exists() }
    return File(root, path).readText()
  }

  @Test fun theSignInHasTheButtonAndItOpensTheDemo() {
    val login = source("me/jagajaga/suslik/ui/SusLoginController.java")
    assertTrue("the row is on the sign-in", login.contains("R.id.btn_suslikTryDemo, R.drawable.baseline_explore_24, SusStrings.get(SusStrings.TRY_DEMO)"))
    val click = login.substringAfter("public void onClick (View v) {")
    assertTrue("a tap signs in to the demo", click.substringBefore("btn_suslikPasskey").let { it.contains("btn_suslikTryDemo") && it.contains("signInDemo()") })
  }

  @Test fun settingsLeavesTheDemoWithoutAsking() {
    val settings = source("me/jagajaga/suslik/settings/SusSettingsController.kt")
    assertTrue(settings.contains("if (SusDemo.isActive) SusStrings.LEAVE_DEMO else SusStrings.SIGN_OUT"))
    assertTrue(settings.contains("if (SusDemo.isActive) { tdlib.signOut(); return }"))
  }
}
