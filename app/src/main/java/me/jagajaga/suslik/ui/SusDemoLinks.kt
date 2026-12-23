/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.ui

import me.jagajaga.suslik.inbox.InboxItem
import me.jagajaga.suslik.inbox.SusInbox
import me.jagajaga.suslik.notify.SusNotifier
import org.thunderdog.challegram.MainActivity
import org.thunderdog.challegram.R

/**
 * Demo-only pages for the emulator captures (suslik://settings/demo-…): the side menu open over Chats, the sample
 * notifications of design 13, the meeting chat of design 18. Nothing here runs outside the offline demo.
 */
object SusDemoLinks {
  fun open(activity: MainActivity, page: String): Boolean {
    if (!me.jagajaga.suslik.settings.SusDemo.isActive) return false
    // demo-circles-…-ru: the same circles page in Russian (the demo answers with desk-core's ru words, as a server does
    // for a Russian phone, and the app reads its ru card words); any other circles page is back in the phone's language
    if (page.startsWith("demo-circles-open-") || page.startsWith("demo-circles-show-")) {
      val ru = page.endsWith("-ru")
      demoLocale(ru)
      if (ru) return openPage(activity, page.removeSuffix("-ru"))
    }
    return openPage(activity, page)
  }

  private var phoneLocale: java.util.Locale? = null

  /** Which circles demo page is open: a page's delayed steps run only while it is the newest. */
  private var circlesGen = 0

  /**
   * The Questions tab as the side menu opens it (design 07: the tab is the cards, never a page of its own): the Circles
   * hub on Questions as a section; its page, for the captures to scroll.
   */
  private fun questionsTab(activity: MainActivity, tdlib: org.thunderdog.challegram.telegram.Tdlib): me.jagajaga.suslik.circles.SusAsksController? {
    val page = me.jagajaga.suslik.circles.SusCirclesHubController.page(activity, tdlib, me.jagajaga.suslik.circles.SusCirclesHubController.Tab.QUESTIONS)
    me.jagajaga.suslik.ui.SusDrawer.openSection(activity, page)
    return (page as? me.jagajaga.suslik.circles.SusCirclesHubController)?.questionsPage()
  }

  private fun demoLocale(ru: Boolean) {
    val phone = phoneLocale ?: java.util.Locale.getDefault().also { phoneLocale = it }
    java.util.Locale.setDefault(if (ru) java.util.Locale("ru", "RU") else phone)
    SusTime.demoLocale = if (ru) java.util.Locale("ru", "RU") else null
  }

  private fun openPage(activity: MainActivity, page: String): Boolean {
    if (TidyDemo.open(activity, page)) return true // feature: chats.folders.tidy
    if (NewThreadDemo.open(activity, page)) return true // feature: chats.new_thread
    if (OrganiserDemo.open(activity, page)) return true // feature: chats.organiser
    // The server the update demo downloads from (the captures pass their own; nothing is built in).
    if (page.startsWith("demo-update-server=")) {
      SusUpdater.demoServer = page.substringAfter('=')
      return true
    }
    // feature: updates
    // Settings ▸ Updates with the server behind (v1.2.0, v1.3.0 out), already on the newest release, or on a
    // development build with its changes by day.
    if (page == "demo-updates" || page == "demo-updates-current" || page == "demo-updates-dev") {
      me.jagajaga.suslik.core.DemoUpdates.variant = when (page) {
        "demo-updates-current" -> me.jagajaga.suslik.core.DemoUpdates.Variant.CURRENT
        "demo-updates-dev" -> me.jagajaga.suslik.core.DemoUpdates.Variant.DEV
        else -> me.jagajaga.suslik.core.DemoUpdates.Variant.BEHIND
      }
      me.jagajaga.suslik.core.DemoUpdates.reset()
      activity.navigation().navigateTo(me.jagajaga.suslik.settings.SusUpdatesController(activity, activity.currentTdlib()))
      return true
    }
    // Settings ▸ Updates ▸ Local changes, with the server behind: v1.3.0 waits on a blocked change; -asked with its
    // rework asked 40 minutes ago, -ready with the reworked version kept.
    if (page == "demo-local-changes" || page == "demo-local-changes-asked" || page == "demo-local-changes-ready") {
      me.jagajaga.suslik.core.DemoUpdates.variant = me.jagajaga.suslik.core.DemoUpdates.Variant.BEHIND
      me.jagajaga.suslik.core.DemoUpdates.reset()
      if (page != "demo-local-changes") me.jagajaga.suslik.core.DemoUpdates.reworkAt = System.currentTimeMillis() / 1000L - 40 * 60
      me.jagajaga.suslik.core.DemoUpdates.reworked = page == "demo-local-changes-ready"
      activity.navigation().navigateTo(me.jagajaga.suslik.settings.SusLocalChangesController(activity, activity.currentTdlib()))
      return true
    }
    // The Memory page with the memory import in one of the demo server's states (core DemoMemoryImport: importing,
    // paused, subscription, subscription-paused, between-runs, stalled, done, monthly, waiting, off); later visits keep it.
    if (page.startsWith("demo-memory-import-")) {
      if (!me.jagajaga.suslik.core.DemoMemoryImport.setState(page.removePrefix("demo-memory-import-"))) return false
      me.jagajaga.suslik.memory.SusMemoryBadge.forget()
      (activity.navigation().currentStackItem as? me.jagajaga.suslik.memory.SusMemoryController)?.refreshNow()
        ?: me.jagajaga.suslik.memory.SusMemoryController.open(activity)
      return true
    }
    // feature: contours.review, contours.edit, contours.floors
    // The demo server's Memory ▸ Contours in one of the page's states (core DemoContours: start, proposing, proposal,
    // floors, labelling, ready; off answers 404 like a server without circles); suslik://memory/contours opens it.
    // feature: asks.list, circles.edit
    // The demo front desk in one of its states (core DemoCircles: ready, enrol, forged, empty, off); suslik://asks and
    // suslik://settings/circles open it.
    // demo-circles-open-<screen>: one circles screen straight away, in the ready world (the captures): asks, hub (Circles
    // from the side menu, on Questions), hubCircles (on its Circles tab), menu (Circles under the open side menu, its
    // badge), circle, auto,
    // people, person, tomas (Tomas' page: his passkey flagged as copied), tomasCopied (its row tapped), ines (Ines' page:
    // her phone not confirmed), confirm, confirmSend, confirmWrong, confirmRight (Confirm it's Ines: the numbers, before
    // any is sent, a wrong tap, the right one), confirmSendSheet and confirmRightSheet (their signing sheets open),
    // confirmElsewhere (a number another device sent), confirmRemoved, inesCard (Questions at Ines' card from that phone), confirmTaken (Dana's key named under Ines'
    // invite), confirmUnknown (a key that is not the one named), invite, approvers,
    // approversNewCode (a new recovery code made, not yet saved), approversOffline (Remove device refused offline), approversOpenedOffline (the page with no network), enrol, batch (Send N ready), edit (Dana's card), settings (Circles settings, the hub's gear),
    // travel (Memory ▸ Travel), trip (its candidate trip's sheet), addTrip (a new trip: its page under the first-day
    // picker), editTrip (the candidate trip's page), reinvited (People who can ask after Re-invite
    // everyone), settingsHome (Settings ▸ Circles down at his name and zone; -in-unnamed: neither signed yet),
    // setUpNumber (Settings ▸ Circles down at the set-up number), settingsPause (down at Pause all answers), pause (Pause
    // all answers asked), summary (the daily summary's sheet), quiet (the quiet hours' sheet), quietPicker (their first time picker), ownerHome (the set-up's last step), timeZone (its list), history (Dana's asks and answers), declined (Dana's first card declined just now: Tell Dana no), preview (What would Dana get?).
    // newCircleFound (-in-foundDone: a part Suslik found ticked, no other step), members (the circle's list to tick), editChanged (his text, and the draft that changed under it),
    // stuck (a change the server keeps failing on). With -in-<state> a screen
    // opens in that state: demo-circles-open-circle-in-nonames.
    // a sheet or field another capture left open would sit over the next screen
    if (page.startsWith("demo-circles-open-") || page.startsWith("demo-circles-show-")) {
      for (i in 0 until 4) activity.currentPopupWindow?.hideWindow(false) ?: break
      // and the side menu another capture ("menu") left open
      activity.getDrawer()?.takeIf { it.isVisible }?.close(0f, null)
    }
    if (page.startsWith("demo-circles-open-")) {
      val tdlib = activity.currentTdlib()
      // each page starts online: an offline capture before it may not have put the network back yet, and its timers
      // (the tap, the way back online) are for its own page only
      val gen = ++circlesGen
      if (me.jagajaga.suslik.settings.SusDemo.net(activity.applicationContext) != "normal") me.jagajaga.suslik.settings.SusDemo.setNet(activity.applicationContext, "normal")
      val inState = page.substringAfter("-in-", "ready")
      if (!me.jagajaga.suslik.core.circles.DemoCircles.setState(inState)) return false
      me.jagajaga.suslik.circles.SusCirclesStore.demoReset(activity)
      val dana = "pe_dana2kir"
      val c: org.thunderdog.challegram.navigation.ViewController<*> = when (val screen = page.removePrefix("demo-circles-open-").substringBefore("-in-")) {
        "asks" -> questionsTab(activity, tdlib) ?: return false
        // Circles as the side menu opens it (a top-level section, the menu button): on Questions, or on its Circles tab
        "hub", "hubCircles" -> {
          me.jagajaga.suslik.circles.SusCirclesHubController.open(activity,
            if (screen == "hub") me.jagajaga.suslik.circles.SusCirclesHubController.Tab.QUESTIONS else me.jagajaga.suslik.circles.SusCirclesHubController.Tab.CIRCLES)
          return true
        }
        // Circles with the side menu open over it: the menu's Circles badge beside the Questions tab's. Opened as the
        // side menu opens it (a top-level section): only those pages have the menu, so a pushed page kept it shut.
        "menu" -> {
          me.jagajaga.suslik.circles.SusCirclesHubController.open(activity)
          activity.getDrawer()?.let { d -> org.thunderdog.challegram.tool.UI.post({ d.open() }, 2500) }
          return true
        }
        "circle" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_close3fr")
        // Close friends' first ticked topic opened: its facts, each a tick box (-in-facts)
        "circleFacts" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_close3fr").also { c ->
          var tries = 0
          fun open() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoOpenFacts() && ++tries < 30) org.thunderdog.challegram.tool.UI.post({ open() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ open() }, 1500)
        }
        // Work, saved in the registry's form; a new circle with nothing ticked yet (it would block its people); Blocked
        // (-in-blocking: a circle that shares nothing, Tomas on it)
        "workCircle" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_work5col")
        "newCircle" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_neigh4bo", if (java.util.Locale.getDefault().language == "ru") "Соседи" else "Neighbours")
        "blockedCircle" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_block9ed")
        // the kind switches and the found parts' Confirm are gone (a circle of ticked facts): a new circle as it opens
        "newCircleAvailability", "newCircleFound" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_neigh4bo", if (java.util.Locale.getDefault().language == "ru") "Соседи" else "Neighbours")
        // the old-form circle that shares nothing (-in-oldblock): its form, saying why it blocks
        "oldBlock" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_oldbk4ex")
        // the signing sheets: Blocked switched off (-in-blocking; -in-blockurgent: with "Tell me right away" still on as
        // signed, which the Save signs off), Work
        // marked Blocked, the old-form block switched off or saved as it reads (-in-oldblock); Tomas taken out of Blocked
        // on its members sheet, Ines put on it beside him (-in-blocking); and Add this circle on a proposal that leaves
        // Tomas out (-in-blocking)
        "blockedOffSign", "workBlockedSign", "oldBlockOffSign", "oldBlockKeepSign", "blockedRemoveSign", "blockedAddSign" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib,
          when (screen) { "workBlockedSign" -> "tc_work5col"; "blockedOffSign", "blockedRemoveSign", "blockedAddSign" -> "tc_block9ed"; else -> "tc_oldbk4ex" }).also { c ->
          var tries = 0
          fun sign() {
            if (c.isDestroyed || gen != circlesGen) return
            val blocked = when (screen) { "workBlockedSign" -> true; "oldBlockKeepSign", "blockedRemoveSign", "blockedAddSign" -> null; else -> false }
            val people = when (screen) { "blockedRemoveSign" -> emptyList(); "blockedAddSign" -> listOf("pe_tomas7ve", "pe_ines4ort"); else -> null }
            if (!c.demoSign(blocked, people) && ++tries < 30) org.thunderdog.challegram.tool.UI.post({ sign() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ sign() }, 1500)
        }
        "acceptProposal" -> me.jagajaga.suslik.circles.SusCirclesController(activity, tdlib, "acceptProposal", me.jagajaga.suslik.circles.SusCirclesController.Part.CIRCLES)
        // the Questions tab with Nina's first question on top (-in-place), and its Choose a circle sheet open
        "place", "placeChoose" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun open() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoPlace(screen == "placeChoose") && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ open() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ open() }, 1000)
        }
        // Ines' page: in Close friends and Work, and what she gets from both together
        "ines" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, "pe_ines4ort")
        "members" -> me.jagajaga.suslik.circles.SusCircleController(activity, tdlib, "tc_close3fr").also { c ->
          org.thunderdog.challegram.tool.UI.post({ if (!c.isDestroyed && gen == circlesGen) c.members() }, 2500)
        }
        // a change that fails three times: it says so, and what can be done
        "stuck" -> (questionsTab(activity, tdlib) ?: return false).also {
          me.jagajaga.suslik.core.circles.DemoCircles.setState("failing")
          val box = me.jagajaga.suslik.circles.SusCirclesStore.outbox(activity)
          box?.add(me.jagajaga.suslik.core.circles.Circles.Write("POST", me.jagajaga.suslik.core.circles.Circles.CHANGES, "{}", "quiet", "Quiet hours: 22:00–07:00"))
          for (i in 1L..3L) org.thunderdog.challegram.tool.UI.post({ if (gen == circlesGen) box?.wake() }, i * 600)
        }
        "auto" -> me.jagajaga.suslik.circles.SusCircleAutoController(activity, tdlib, "tc_close3fr")
        "people" -> me.jagajaga.suslik.circles.SusAskersController(activity, tdlib)
        "person" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, dana)
        // Tomas, on Blocked (-in-blocking); -in-blockwiden: with "Share more" remembered for him, shown held
        "tomas" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, "pe_tomas7ve")
        // Tomas' page with his copied passkey's row tapped once the page has its devices: Revoke and Re-invite
        "tomasCopied" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, "pe_tomas7ve").also { c ->
          var tries = 0
          fun tap() {
            if (c.isDestroyed) return
            if (c.demoTapCopied()) android.util.Log.i("Suslik", "tap copied: true")
            else if (++tries < 20) org.thunderdog.challegram.tool.UI.post({ tap() }, 500) else android.util.Log.i("Suslik", "tap copied: false")
          }
          org.thunderdog.challegram.tool.UI.post({ tap() }, 1500)
        }
        // feature: askers.confirm
        // "Confirm it's Ines" (design 13) for the phone that opened her invite: confirm once his fingerprint sent its
        // number (the three to choose from), confirmSend before any number, confirmWrong after a wrong tap, confirmRight
        // once the right one is tapped and signed; confirmSendSheet and confirmRightSheet stop at the signing sheet of
        // "Send the number" and of the right number. confirmElsewhere: the number was signed by another of his devices.
        "confirm", "confirmSend", "confirmWrong", "confirmRight", "confirmSendSheet", "confirmRightSheet", "confirmElsewhere", "confirmRemoved" ->
          me.jagajaga.suslik.core.circles.DemoCircles.inesPhone().let { (asker, cred) ->
          when (screen) {
            "confirmSend", "confirmSendSheet" -> Unit
            "confirmElsewhere" -> me.jagajaga.suslik.core.circles.DemoCircles.inesNumberSentElsewhere()
            "confirmRemoved" -> me.jagajaga.suslik.core.circles.DemoCircles.inesPhoneRemoved()
            else -> me.jagajaga.suslik.core.circles.DemoCircles.inesNumberSent(screen == "confirmRight")
          }
          me.jagajaga.suslik.circles.SusConfirmPhoneController(activity, tdlib, asker, cred).also { c ->
            val act: (() -> Boolean)? = when (screen) {
              "confirmWrong" -> { { c.demoTap(right = false) } }
              "confirmRightSheet" -> { { c.demoTap(right = true) } }
              "confirmSendSheet" -> { { c.demoSend() } }
              else -> null
            }
            if (act != null) {
              var tries = 0
              fun tap() {
                if (c.isDestroyed || gen != circlesGen) return
                if (!act() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ tap() }, 500)
              }
              org.thunderdog.challegram.tool.UI.post({ tap() }, 1500)
            }
          }
        }
        // the screen for a key it can't take: Dana's confirmed laptop named under Ines' invite, or a key that is not the one named
        "confirmTaken", "confirmUnknown" -> me.jagajaga.suslik.core.circles.DemoCircles.inesPhone().let { (asker, cred) ->
          if (screen == "confirmTaken") me.jagajaga.suslik.core.circles.DemoCircles.danaPhone().let { (sha, pub) -> me.jagajaga.suslik.circles.SusConfirmPhoneController(activity, tdlib, asker, sha, pub) }
          else me.jagajaga.suslik.circles.SusConfirmPhoneController(activity, tdlib, asker, cred, me.jagajaga.suslik.core.circles.DemoCircles.devicePub())
        }
        "ines" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, "pe_ines4ort")
        "invite" -> me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, null)
        // the person page as "Can ask my Suslik" leaves it: the name field over the new link and its QR
        "link" -> me.jagajaga.suslik.core.circles.DemoCircles.reinviteLinks().let { links ->
          me.jagajaga.suslik.circles.SusAskerController(activity, tdlib, dana, links[dana] ?: links.values.firstOrNull())
        }
        "approvers" -> me.jagajaga.suslik.circles.SusApproversController(activity, tdlib)
        // New recovery code made (design 05's card, tick and Continue, as at set-up): the code shown, not yet saved
        "approversNewCode" -> me.jagajaga.suslik.circles.SusApproversController(activity, tdlib).also { c ->
          var tries = 0
          fun show() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoNewCode() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ show() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ show() }, 1000)
        }
        // an enrolled phone that had the page online opens it again with no network: its kept list under the app's
        // "Offline · updated …", then Remove device tapped there (its toast with the bar); back online later
        "approversOpenedOffline" -> {
          val ctx = activity.applicationContext
          val online = me.jagajaga.suslik.circles.SusApproversController(activity, tdlib)
          activity.navigation().navigateTo(online)
          var tries = 0
          fun reopen() {
            if (online.isDestroyed || gen != circlesGen) return
            if (!online.demoLoaded()) { if (++tries < 20) org.thunderdog.challegram.tool.UI.post({ reopen() }, 250); return }
            me.jagajaga.suslik.settings.SusDemo.setNet(ctx, "offline")
            val c = me.jagajaga.suslik.circles.SusApproversController(activity, tdlib)
            activity.navigation().navigateTo(c)
            org.thunderdog.challegram.tool.UI.post({
              if (gen == circlesGen) android.util.Log.i("Suslik", "opened offline: loaded ${c.demoLoaded()}, remove ${!c.isDestroyed && c.demoRemoveOffline()}")
            }, 2600) // about 3.7 s after the link, as approversOffline taps: the capture lands inside the toast's 3.5 s
            org.thunderdog.challegram.tool.UI.post({ if (gen == circlesGen) me.jagajaga.suslik.settings.SusDemo.setNet(ctx, "normal") }, 12_000)
          }
          org.thunderdog.challegram.tool.UI.post({ reopen() }, 700)
          return true
        }
        // Remove device on this phone's key once the network went down: its refusal ("needs your server"), then back online
        "approversOffline" -> me.jagajaga.suslik.circles.SusApproversController(activity, tdlib).also { c ->
          var tries = 0
          fun tap() {
            if (c.isDestroyed || gen != circlesGen) return
            if (c.demoRemoveOffline()) {
              android.util.Log.i("Suslik", "remove offline: true")
              org.thunderdog.challegram.tool.UI.post({ if (gen == circlesGen) me.jagajaga.suslik.settings.SusDemo.setNet(activity.applicationContext, "normal") }, 1500)
            } else if (++tries < 20) org.thunderdog.challegram.tool.UI.post({ tap() }, 500) else android.util.Log.i("Suslik", "remove offline: false")
          }
          // late enough that the capture (3 s after the link, then its dump) lands inside the toast's 3.5 s
          org.thunderdog.challegram.tool.UI.post({ tap() }, 3500)
        }
        // the questions a removal ends with: another device still signed in (the demo's Pixel 8), or this phone
        "signOut", "signOutHere" -> me.jagajaga.suslik.circles.SusApproversController(activity, tdlib).also { c ->
          var tries = 0
          fun ask() {
            if (c.isDestroyed || gen != circlesGen) return
            if (c.demoLoaded()) c.demoSignOut(screen == "signOutHere")
            else if (++tries < 20) org.thunderdog.challegram.tool.UI.post({ ask() }, 300) else android.util.Log.i("Suslik", "sign out: false")
          }
          org.thunderdog.challegram.tool.UI.post({ ask() }, 1000)
        }
        // Settings ▸ Devices: every signed-in device with when it was added and last seen
        "devices" -> me.jagajaga.suslik.settings.SusDevicesController(activity, tdlib)
        // Asks scrolled to its first card (the "reasons" state's: Tomas' four days the day signer found none for)
        "firstCard" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun scroll() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoScrollToFirstCard() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ scroll() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ scroll() }, 1000)
        }
        // Asks scrolled to Ines' card: a first ask from her phone, not confirmed yet ("Confirm it's Ines" and Decline only)
        "inesCard" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun scroll() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoScrollToAsk("ak_INESBOOK0000004") && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ scroll() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ scroll() }, 1000)
        }
        // Asks scrolled to a card of the circle of facts (-in-facts): Dana's answer "From 3 facts", or Tomas' with no answer
        "danaFacts", "tomasFacts" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          val ask = if (screen == "danaFacts") "ak_DANATENNIS000006" else "ak_TOMASBUDGET00007"
          fun scroll() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoScrollToAsk(ask) && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ scroll() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ scroll() }, 1000)
        }
        // Asks scrolled to the digest's "Calendar changes since you last looked" card, with "Seen all"
        "seenCard" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun scroll() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoScrollToQuestion() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ scroll() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ scroll() }, 1000)
        }
        // Dana's dinner question declined just now (suslik#250): quiet, kept a while for "Tell Dana no", at the top
        "declined" -> {
          me.jagajaga.suslik.core.circles.DemoCircles.answer("POST", me.jagajaga.suslik.core.circles.Circles.DISMISS, "{\"asks\":[\"ak_DANAAVAIL00000001\"]}")
          (questionsTab(activity, tdlib) ?: return false).also { c ->
            var tries = 0
            fun scroll() {
              if (c.isDestroyed || gen != circlesGen) return
              if (!c.demoScrollToFirstCard() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ scroll() }, 300)
            }
            org.thunderdog.challegram.tool.UI.post({ scroll() }, 1000)
          }
        }
        // a card held with its person, its More open: Release hold first
        "heldMore" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun open() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoMoreHeld() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ open() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ open() }, 1000)
        }
        // "Send the parts I can answer" tapped on the first card that has it: the sheet with what it sends and leaves out
        "partsSheet" -> (questionsTab(activity, tdlib) ?: return false).also { c ->
          var tries = 0
          fun open() {
            if (c.isDestroyed || gen != circlesGen) return
            if (!c.demoSendParts() && ++tries < 20) org.thunderdog.challegram.tool.UI.post({ open() }, 300)
          }
          org.thunderdog.challegram.tool.UI.post({ open() }, 1000)
        }
        "enrol" -> me.jagajaga.suslik.circles.SusCirclesEnrolController(activity, tdlib)
        // the one-tap set-up (in enrolApp: the server takes it), Turn on circles tapped: the recovery code (design 05);
        // turnOnSaving (in enrolAppSlow): the code saved, the set-up still saving on the server (design 03)
        "turnOn" -> me.jagajaga.suslik.circles.SusCirclesEnrolController(activity, tdlib, oneTap = true)
        "turnOnSaving" -> me.jagajaga.suslik.circles.SusCirclesEnrolController(activity, tdlib, oneTap = true, demo = "saving")
        "settings" -> me.jagajaga.suslik.circles.SusCirclesController(activity, tdlib)
        // the set-up's last step: his name and home time zone, neither signed yet; and the zones' list
        "ownerHome" -> {
          me.jagajaga.suslik.core.circles.DemoCircles.setState("unnamed")
          me.jagajaga.suslik.circles.SusCirclesStore.demoReset(activity)
          me.jagajaga.suslik.circles.SusOwnerHomeController(activity, tdlib, me.jagajaga.suslik.circles.SusOwnerHomeController.Ask.BOTH)
        }
        // the same last step as the one-tap set-up shows it (design 06): step 3 of 3, his name prefilled and labelled
        "ownerHomeSetUp" -> {
          me.jagajaga.suslik.core.circles.DemoCircles.setState("unnamed")
          me.jagajaga.suslik.circles.SusCirclesStore.demoReset(activity)
          me.jagajaga.suslik.circles.SusOwnerHomeController(activity, tdlib, me.jagajaga.suslik.circles.SusOwnerHomeController.Ask.BOTH, setUp = true)
        }
        "timeZone" -> me.jagajaga.suslik.circles.SusTimeZoneController(activity, tdlib, me.jagajaga.suslik.core.circles.DemoCircles.asksAnswer(), "Europe/Lisbon")
        "settingsHome", "setUpNumber", "settingsPause", "pause", "summary", "quiet", "quietPicker" -> me.jagajaga.suslik.circles.SusCirclesController(activity, tdlib, screen)
        // Memory ▸ Travel, and its candidate trip's sheet, a new trip's page, the candidate's page
        "travel" -> me.jagajaga.suslik.circles.SusTravelController(activity, tdlib)
        "trip", "addTrip", "editTrip" -> me.jagajaga.suslik.circles.SusTravelController(activity, tdlib, screen)
        "history" -> me.jagajaga.suslik.circles.SusAskerHistoryController(activity, tdlib, dana)
        "reinvited" -> me.jagajaga.suslik.circles.SusAskersController(activity, tdlib, me.jagajaga.suslik.core.circles.DemoCircles.reinviteLinks())
        "batch", "edit", "editChanged", "preview" -> {
          val today = me.jagajaga.suslik.core.When.today()
          val cards = me.jagajaga.suslik.core.circles.DemoCircles.verifiedCards(today)
          val words = me.jagajaga.suslik.core.circles.DemoCircles.asksAnswer()
          when (screen) {
            "batch" -> me.jagajaga.suslik.circles.SusAsksBatchController(activity, tdlib, cards.filter { it.ready }, words)
            "edit" -> me.jagajaga.suslik.circles.SusAskEditController(activity, tdlib, cards.firstOrNull { it.ask() == "ak_DANAAVAIL00000001" } ?: return false, words)
            "editChanged" -> {
              val ask = "ak_DANAAVAIL00000001"
              val was = cards.firstOrNull { it.ask() == ask } ?: return false
              me.jagajaga.suslik.core.circles.DemoCircles.setState("days")
              me.jagajaga.suslik.circles.SusCirclesStore.ownTexts(activity).put(ask, me.jagajaga.suslik.core.circles.OwnTexts.Kind.WHOLE, "Yes, after lunch suits me best.", System.currentTimeMillis())
              me.jagajaga.suslik.circles.SusAskEditController(activity, tdlib, was, words)
            }
            else -> me.jagajaga.suslik.circles.SusAskPreviewController(activity, tdlib, me.jagajaga.suslik.core.circles.DemoCircles.previewAnswer(), words)
          }
        }
        else -> return false
      }
      // the Questions tab is opened as the side menu opens it, in the hub (questionsTab): never pushed on its own
      if (c !is me.jagajaga.suslik.circles.SusAsksController) activity.navigation().navigateTo(c)
      return true
    }
    // demo-circles-show-<state>: that state, then its screen (enrol: setting circles up; stopped: Settings ▸ Circles;
    // forged, empty, held, parts: Asks); demo-circles-show-<state>-settings: that state's Settings ▸ Circles (empty: no trips
    // and no calendars yet).
    if (page.startsWith("demo-circles-show-")) {
      val settings = page.endsWith("-settings")
      val state = page.removePrefix("demo-circles-show-").removeSuffix("-settings")
      if (!me.jagajaga.suslik.core.circles.DemoCircles.setState(state)) return false
      me.jagajaga.suslik.circles.SusCirclesStore.demoReset(activity)
      val tdlib = activity.currentTdlib()
      // the new state's log is read and verified first: a page opened before it would show the old world for the
      // seconds the slow emulator takes (Settings without Stop all release in the stopped capture)
      me.jagajaga.suslik.circles.SusCirclesStore.refresh(activity, tdlib) {
        when {
          state.startsWith("enrol") && !settings -> activity.navigation().navigateTo(me.jagajaga.suslik.circles.SusCirclesEnrolController(activity, tdlib))
          state == "stopped" || settings -> activity.navigation().navigateTo(me.jagajaga.suslik.circles.SusCirclesController(activity, tdlib))
          else -> { questionsTab(activity, tdlib) }
        }
      }
      return true
    }
    if (page.startsWith("demo-circles-")) return me.jagajaga.suslik.core.circles.DemoCircles.setState(page.removePrefix("demo-circles-"))
    if (page.startsWith("demo-contours-")) return me.jagajaga.suslik.core.DemoContours.setState(page.removePrefix("demo-contours-"))
    // feature: memory.page
    // The Memory page's demo states, set without opening anything (the side menu's badge is checked first): calm
    // (importing, every source fresh: no badge), attention (importing; Telegram's import on and its backup 8 days
    // behind: its row under "Needs you", and the badge), paused (the same, paused by its cap: Telegram is behind only
    // because of the pause, so no row and no badge) and reset (the demo's start: importing, Telegram's import off, so
    // its backup is nobody's worry). A backup is only behind for a source he turned on.
    if (page == "demo-memory-calm" || page == "demo-memory-attention" || page == "demo-memory-paused" || page == "demo-memory-reset") {
      me.jagajaga.suslik.core.DemoMemoryImport.setState(if (page == "demo-memory-paused") "paused" else "importing")
      me.jagajaga.suslik.core.DemoGraphs.setHealthFresh(page == "demo-memory-calm")
      if (page == "demo-memory-attention" || page == "demo-memory-paused") me.jagajaga.suslik.core.DemoConnect.INSTANCE.demoImported("telegram")
      if (page == "demo-memory-reset") {
        me.jagajaga.suslik.core.DemoConnect.INSTANCE.reset()
        me.jagajaga.suslik.core.DemoMemorySources.reset()
      }
      me.jagajaga.suslik.connect.SusConnect.reset()
      me.jagajaga.suslik.memory.SusMemoryBadge.forget()
      (activity.navigation().currentStackItem as? me.jagajaga.suslik.memory.SusMemoryController)?.refreshNow()
      return true
    }
    // feature: memory.sources
    // The sources' server out of reach and back (the offline captures: the kept answer, the queue, Remove off).
    if (page == "demo-memory-sources-offline" || page == "demo-memory-sources-online") {
      me.jagajaga.suslik.core.DemoMemorySources.setOffline(page.endsWith("offline"))
      return true
    }
    // A source's setup page over Memory, as Data health's row opens it (the captures of each source):
    // demo-memory-source-<id>.
    if (page.startsWith("demo-memory-source-")) {
      val id = page.removePrefix("demo-memory-source-")
      val tdlib = activity.currentTdlib()
      if (activity.navigation().currentStackItem !is me.jagajaga.suslik.memory.SusMemoryController) me.jagajaga.suslik.memory.SusMemoryController.open(activity)
      tdlib.client().send(me.jagajaga.suslik.core.SusFunctions.Api("GET", me.jagajaga.suslik.core.MemorySources.PATH, null)) { r ->
        val all = (r as? org.drinkless.tdlib.TdApi.Text)?.let { runCatching { me.jagajaga.suslik.core.MemorySources.parseAll(it.text) }.getOrNull() }
        org.thunderdog.challegram.tool.UI.post({
          // offline: what the phone kept, as Data health's row opens it
          val kept = if (all == null) me.jagajaga.suslik.memory.SusSourcesStore.kept(activity) else null
          val list = all ?: kept?.all ?: return@post
          val s = list.get(id) ?: return@post
          if (all != null) me.jagajaga.suslik.memory.SusSourcesStore.keepList(activity, (r as org.drinkless.tdlib.TdApi.Text).text)
          activity.navigation().currentStackItem?.navigateTo(me.jagajaga.suslik.memory.SusSourceController(activity, tdlib, s, list,
            kept?.savedAt ?: System.currentTimeMillis(), all == null))
        }, 600)
      }
      return true
    }
    // feature: settings.backups
    // Where backups go's form over Settings ▸ Backups (the demo server working, this phone set up for signed changes),
    // at a step of SusBackupDestinationController.demo: hetzner, digitalocean, other, checking, fill, fill-wrong. With
    // the form open, the step is taken there.
    if (page.startsWith("demo-backups-dest-")) {
      val step = page.removePrefix("demo-backups-dest-")
      (activity.navigation().currentStackItem as? me.jagajaga.suslik.settings.SusBackupDestinationController)?.let { return it.demo(step) }
      me.jagajaga.suslik.core.DemoBackups.INSTANCE.setVariant("working")
      me.jagajaga.suslik.core.DemoSecrets.INSTANCE.enrol(me.jagajaga.suslik.secure.SusPhoneKey.ensure()!!, "Pixel")
      me.jagajaga.suslik.secure.SusSecrets.reset()
      val backups = me.jagajaga.suslik.settings.SusBackupsController(activity, activity.currentTdlib())
      activity.navigation().navigateTo(backups)
      org.thunderdog.challegram.tool.UI.post({
        val form = me.jagajaga.suslik.settings.SusBackupDestinationController.of(backups, me.jagajaga.suslik.connect.SusConnect.overview?.backup)
        form.demo(step)
        backups.navigateTo(form)
      }, 1_200)
      return true
    }
    when (page) {
      // feature: settings.backups
      // Settings ▸ Backups in one of the demo server's states (core DemoBackups.VARIANTS), e.g. demo-backups-partial;
      // demo-backups-key[-copied|-ask]: the key sheet from a real export of the demo server, this phone set up first.
      in Regex("demo-backups-(.+)").let { r -> listOfNotNull(page.takeIf { it.matches(r) }) } -> {
        val v = page.removePrefix("demo-backups-")
        val key = v == "key" || v.startsWith("key-")
        if (!me.jagajaga.suslik.core.DemoBackups.INSTANCE.setVariant(if (key) "key" else v)) return false
        if (key) {
          me.jagajaga.suslik.core.DemoSecrets.INSTANCE.enrol(me.jagajaga.suslik.secure.SusPhoneKey.ensure()!!, "Pixel")
          me.jagajaga.suslik.secure.SusSecrets.reset()
        }
        // the page loads the summary itself when it opens; one already open loads it again
        val open = activity.navigation().currentStackItem as? me.jagajaga.suslik.settings.SusBackupsController
        val c = open ?: me.jagajaga.suslik.settings.SusBackupsController(activity, activity.currentTdlib()).also { activity.navigation().navigateTo(it) }
        open?.reload()
        if (key) me.jagajaga.suslik.secure.SusKeySheet.demoOpen(c, v.removePrefix("key").removePrefix("-"))
      }
      // Settings → Secrets (secure/): back to the seeded server and a phone not set up; test values in the open form
      // (adb typing drops characters); every tap after that is a real one.
      "demo-secrets-reset" -> {
        me.jagajaga.suslik.core.DemoSecrets.INSTANCE.reset()
        me.jagajaga.suslik.core.DemoSecrets.shot = runCatching { activity.assets.open("demo/secrets-shot.png").use { it.readBytes() } }.getOrNull()
        me.jagajaga.suslik.secure.SusPhoneKey.forget()
        me.jagajaga.suslik.secure.SusSecrets.reset()
      }
      // A set-up server's Secrets: API keys only (`only: ["keys"]`), payments and self-administration unpublished.
      "demo-secrets-only-keys" -> {
        me.jagajaga.suslik.core.DemoSecrets.INSTANCE.setOnlyKeys(true)
        me.jagajaga.suslik.secure.SusSecrets.reset()
      }
      // Settings ▸ Connections (connect/): the demo connector's starting states (Google connected, WhatsApp needs its key,
      // Telegram and the bot not signed in, meeting notes off, Tailscale switching on); then states only a person on the
      // other side makes (the account's two-step password, the first message to the bot), test values in the open form,
      // and the WhatsApp key set.
      "demo-connect-reset" -> {
        me.jagajaga.suslik.core.DemoConnect.INSTANCE.reset()
        me.jagajaga.suslik.connect.SusConnect.reset()
      }
      // More connectors and the setup step (connect/SusConnectors.kt, SusSetup.kt): test values in the open form (a
      // server that does not answer with -down), the server out of reach and back, the step's "skipped" forgotten.
      "demo-connector-fill", "demo-connector-fill-down" -> when (val c = activity.navigation().currentStackItem) {
        is me.jagajaga.suslik.connect.SusConnectorController -> if (!c.fillDemo()) return false
        is me.jagajaga.suslik.connect.SusExtensionSheetController -> if (!c.fillDemo()) return false
        is me.jagajaga.suslik.connect.SusCustomMcpController -> c.fillDemo(page.endsWith("-down"))
        else -> return false
      }
      // Out of reach as after a restart: this run's answer forgotten, so the pages draw the phone's copy ("As of …").
      "demo-connect-offline" -> {
        me.jagajaga.suslik.core.DemoConnect.offline = true
        me.jagajaga.suslik.connect.SusConnect.reset()
      }
      "demo-connect-online" -> me.jagajaga.suslik.core.DemoConnect.offline = false
      // feature: connect.extensions
      // One demo extension per sign-in kind in Add a service (ids demo-<kind>, and demo-oauth2-owner), so every kind's
      // block can be seen: as the server has them (the kinds it has not built answer 501: "not available yet" on that
      // block), with -built every kind signing in, and -off back to the catalogue's alone.
      "demo-every-kind", "demo-every-kind-built", "demo-every-kind-off" -> {
        me.jagajaga.suslik.core.DemoConnect.everyKind = page != "demo-every-kind-off"
        me.jagajaga.suslik.core.DemoConnect.allBuilt = page == "demo-every-kind-built"
        me.jagajaga.suslik.connect.SusConnect.reset()
      }
      // How runs end (core DemoExtensions.runEnds): the no-sign-in demo extension's runs (suslik://settings/ext-demo-none)
      // done with a count, partly done, skipped and failed; his own LinkedIn module's last run partly done. -off: as before.
      "demo-run-ends", "demo-run-ends-off" -> {
        me.jagajaga.suslik.core.DemoConnect.runEnds = page == "demo-run-ends"
        me.jagajaga.suslik.core.DemoConnect.everyKind = page == "demo-run-ends"
        me.jagajaga.suslik.connect.SusConnect.reset()
      }
      // Oura signed out: its sheet shows the ways to sign in (the browser, a personal token).
      "demo-connector-oura-off" -> me.jagajaga.suslik.core.DemoConnect.INSTANCE.ouraSignedOut()
      "demo-setup-reset" -> {
        activity.getSharedPreferences("suslik_connect", android.content.Context.MODE_PRIVATE).edit().apply {
          activity.getSharedPreferences("suslik_connect", android.content.Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith("skipped:") || it.startsWith("setup_offered:") }.forEach { remove(it) }
        }.apply()
      }
      "demo-connect-telegram-password" -> if (!me.jagajaga.suslik.core.DemoConnect.INSTANCE.askTelegramPassword()) return false
      "demo-connect-bot-message" -> if (!me.jagajaga.suslik.core.DemoConnect.INSTANCE.botMessaged()) return false
      "demo-connect-fill" -> if ((activity.navigation().currentStackItem as? me.jagajaga.suslik.connect.SusConnectionController)?.fillDemo() != true) return false
      // feature: connect.whatsapp
      // WhatsApp connected with two phones (the second a Business phone with its own account, not signed in yet).
      "demo-connect-whatsapp-phones" -> {
        me.jagajaga.suslik.core.DemoConnect.INSTANCE.demoPhones()
        me.jagajaga.suslik.connect.SusConnect.reset()
      }
      // feature: connect.google_setup
      // The guided Google setup from a server where Google was never set up; a client in the open form (right, or with
      // a secret Google refuses); a step shown directly; the Calendar API found off by the next check.
      "demo-google-fresh" -> {
        me.jagajaga.suslik.core.DemoConnect.INSTANCE.googleFresh()
        me.jagajaga.suslik.connect.SusGoogleSetup.reset(activity)
        me.jagajaga.suslik.secure.SusSecrets.reset()
      }
      "demo-google-fill", "demo-google-fill-wrong" -> if ((activity.navigation().currentStackItem as? me.jagajaga.suslik.connect.SusGoogleSetupController)
          ?.fillDemo(page.endsWith("-wrong")) != true) return false
      "demo-google-calendar-off" -> me.jagajaga.suslik.core.DemoConnect.INSTANCE.googleCalendarOff(true)
      in Regex("demo-google-step-[a-z]+").let { r -> listOfNotNull(page.takeIf { it.matches(r) }) } ->
        if ((activity.navigation().currentStackItem as? me.jagajaga.suslik.connect.SusGoogleSetupController)?.demoStep(page.removePrefix("demo-google-step-")) != true) return false
      // The first-run import offer over the demo's folder suggestions, offered again (the captures of the chat list).
      "demo-import-offer" -> {
        me.jagajaga.suslik.ui.SusFolderSuggestionsBanner.demoPreferImport = true
        activity.getSharedPreferences("suslik_folders", android.content.Context.MODE_PRIVATE).edit().remove("import_offer_dismissed").apply()
        me.jagajaga.suslik.ui.SusFolderSuggestionsBanner.refreshLive()
      }
      // What a person does outside the app: Yes in Telegram ("Log in to a new device?"), with or without a cloud password
      // after it; the WhatsApp key copied in WhatsApp (64 characters 0-9 a-f in groups of 4, as WhatsApp shows them, and a line break).
      "demo-connect-telegram-yes" -> if (!me.jagajaga.suslik.core.DemoConnect.INSTANCE.telegramConfirmed(false)) return false
      "demo-connect-telegram-yes-password" -> if (!me.jagajaga.suslik.core.DemoConnect.INSTANCE.telegramConfirmed(true)) return false
      "demo-connect-copy-key" -> {
        val key = (1..16).joinToString(" ") { i -> String.format(java.util.Locale.ROOT, "%04x", (i * 7919) % 65536) }.let { it.substring(0, 39) + "\n" + it.substring(40) }
        (activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
          .setPrimaryClip(android.content.ClipData.newPlainText("WhatsApp", key))
      }
      "demo-connect-whatsapp-key" -> me.jagajaga.suslik.core.DemoSecrets.INSTANCE.markSet("WHATSAPP_DECRYPTION_KEY", "9e1f")
      "demo-secrets-fill-card" -> (activity.navigation().currentStackItem as? me.jagajaga.suslik.secure.SusCardController)?.fillDemo() ?: return false
      "demo-secrets-fill-limits" -> (activity.navigation().currentStackItem as? me.jagajaga.suslik.secure.SusLimitsController)?.fillDemo() ?: return false
      // A value for the key page open now: a well-formed test value, or one the host would refuse (to see the check).
      "demo-secrets-fill-value", "demo-secrets-fill-bad" -> (activity.navigation().currentStackItem as? me.jagajaga.suslik.secure.SusSecretKeyController)
        ?.fillDemo(if (page.endsWith("-bad")) "xapp-1-A0DEMO-0000-demo" else "demo-value-WXYZ") ?: return false
      // The real folder watcher in the demo (CI: a recording put into MediaStore with the app in the background and
      // Doze forced; the time to the upload request is read from logcat). Uploads go to a closed local port.
      "demo-upload-watch", "demo-upload-watch-instant" -> {
        val ctx = activity.applicationContext
        me.jagajaga.suslik.settings.SusDemo.useWatcher(ctx)
        me.jagajaga.meetingsync.Prefs(ctx).existingAsked = true
        me.jagajaga.suslik.meetings.SusUploads.setEnabled(ctx, true)
        me.jagajaga.suslik.meetings.SusUploads.setInstant(ctx, page.endsWith("-instant"))
      }
      // Recordings kept for their own account (meetingsync UploadOwner): Sent from this phone with two held rows, the
      // Don't send sheet of the first, and the question after another account signed in (three invented recordings).
      "demo-upload-held", "demo-upload-held-sheet", "demo-upload-switched" -> {
        me.jagajaga.suslik.settings.SusDemo.seedHeld(activity.applicationContext)
        val c = me.jagajaga.suslik.settings.SusUploadsController(activity, activity.currentTdlib())
        activity.navigation().navigateTo(c)
        when (page) {
          "demo-upload-held-sheet" -> org.thunderdog.challegram.tool.UI.post({ c.demoHeldSheet() }, 1500)
          "demo-upload-switched" -> org.thunderdog.challegram.tool.UI.post({ c.demoSwitched(3) }, 1500)
        }
      }
      "demo-upload-instant-off" -> me.jagajaga.suslik.meetings.SusUploads.setInstant(activity.applicationContext, false)
      "demo-upload-timeline" -> android.util.Log.i("Suslik", "upload timeline: " + me.jagajaga.suslik.meetings.SusUploads.diagnostics(activity))
      // The cache captures and the offline gate: reads slow, failing at once (no network) or timing out (feature cache.offline).
      "demo-net-normal", "demo-net-slow", "demo-net-offline", "demo-net-hang" -> me.jagajaga.suslik.settings.SusDemo.setNet(activity.applicationContext, page.removePrefix("demo-net-"))
      "demo-battery-ok", "demo-battery-optimized" -> me.jagajaga.suslik.settings.SusDemo.setBatteryOk(activity, page == "demo-battery-ok")
      // The menu checks (smoke page "menus"): the sample data again, kept from here on across restarts, as a server would.
      "demo-menus-reset" -> {
        // The long-press menu itself, as the owner opens it: Telegram X shows a chat preview on hold unless this is off.
        org.thunderdog.challegram.unsorted.Settings.instance().setNeedPreviewChatsOnHold(false)
        me.jagajaga.suslik.core.FakeBackend.resetMenuState()
        activity.currentTdlib().stressTest(1)
      }
      // The card checks (smoke page cards-pick): the sample cards open again, nothing ticked or unfolded by the app.
      "demo-cards-reset" -> {
        me.jagajaga.suslik.core.CardDraft.forgetAll()
        me.jagajaga.suslik.core.CardFold.forgetAll()
        me.jagajaga.suslik.core.FakeBackend.stopMenuState()
        activity.currentTdlib().stressTest(1)
      }
      "demo-menus-preview" -> org.thunderdog.challegram.unsorted.Settings.instance().setNeedPreviewChatsOnHold(true)
      "demo-menus-off" -> {
        org.thunderdog.challegram.unsorted.Settings.instance().setNeedPreviewChatsOnHold(true)
        me.jagajaga.suslik.core.FakeBackend.stopMenuState()
        activity.currentTdlib().stressTest(1)
      }
      // Folders (smoke page "folders"): the tabs in order, and the tab menu of the tab on screen.
      "demo-folders-tab-0", "demo-folders-tab-1", "demo-folders-tab-2", "demo-folders-tab-3", "demo-folders-tab-4" -> {
        val main = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MainController ?: return false
        main.suslikSelectTab(page.removePrefix("demo-folders-tab-").toInt())
      }
      "demo-folders-tabs", "demo-folders-tabmenu" -> {
        val main = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MainController ?: return false
        if (page == "demo-folders-tabs") main.suslikLogTabs() else return main.suslikOpenTabMenu()
      }
      "demo-menus-where" -> {
        val top = activity.navigation().currentStackItem
        val list = top as? org.thunderdog.challegram.ui.ChatsController
          ?: (top as? org.thunderdog.challegram.ui.MainController)?.suslikCurrentChats()
        list?.suslikDemoRows() ?: android.util.Log.i("Suslik", "menus rows end list=none")
      }
      "demo-menu" -> {
        SusDrawer.openChats(activity)
        activity.getDrawer()?.let { d -> org.thunderdog.challegram.tool.UI.post({ d.open() }, 600) }
      }
      // feature: deeplinks
      // A late answer: he is in "Chat A" when an Inbox item's chat comes back 1.7 s after the tap (a notification's,
      // judged by time), so it offers "Week plan is ready · Open" instead of moving him.
      // "-long": the item whose chat has a long title (seeded on its first open), which wraps to two lines.
      "demo-open-late", "demo-open-late-long" -> chatIdByTitle(activity, "Chat A").takeIf { it != 0L }?.let {
        activity.suslikOpenChat(it, 0)
        me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 1700
        val item = if (page.endsWith("-long")) "demo-long" else "demo1"
        org.thunderdog.challegram.tool.UI.post({ SusInbox.open(activity, item) }, 400)
        org.thunderdog.challegram.tool.UI.post({ me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 0 }, 5000)
      }
      // CI's links gate (.github/scripts/links.sh). An Inbox item opened from its page in 3 s, its chat back 6 s after
      // that (judged by touches only: typing on the soft keyboard meanwhile makes it late); one opened now, back in 4 s
      // (the activity is recreated meanwhile); a notification's tap of "Chat A" (with this sign-in) in 2.5 s.
      "demo-open-typed" -> {
        me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 6000
        org.thunderdog.challegram.tool.UI.post({ SusInbox.open(activity, "demo1", inList = true) }, 3000)
        org.thunderdog.challegram.tool.UI.post({ me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 0 }, 4000)
      }
      "demo-open-wait" -> {
        me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 4000
        SusInbox.open(activity, "demo1", inList = true)
        org.thunderdog.challegram.tool.UI.post({ me.jagajaga.suslik.core.FakeBackend.inboxOpenDelayMs = 0 }, 1000)
      }
      "demo-tap-later" -> {
        val app = activity.applicationContext
        val chat = chatIdByTitle(activity, "Chat A")
        val signIn = me.jagajaga.suslik.core.SusEngine.signIn()?.id
        org.thunderdog.challegram.tool.UI.post({ app.startActivity(SusLinks.intent(app, me.jagajaga.suslik.core.SusLink.chat(chat, 0), signIn)) }, 2500)
      }
      // A "Reply not sent" of "Chat A" shown for this sign-in, and leaving the demo (back to sign-in).
      "demo-notify-unsent" -> me.jagajaga.suslik.notify.SusNotificationActions.demoUnsent(activity.applicationContext, chatIdByTitle(activity, "Chat A"))
      "demo-leave" -> activity.currentTdlib().signOut()
      // One at a time: Android bundles two of an app's notifications into a collapsed group.
      "demo-notify-inbox", "demo-notify-chat" -> {
        activity.getSystemService(android.app.NotificationManager::class.java)?.cancelAll()
        if (page == "demo-notify-chat") {
          SusNotifier.demoReply(chatIdByTitle(activity, "Chat A"), "Chat A", "Answer 1: Company A, Company B, Company C.")
        } else {
          SusInbox.show(activity.applicationContext, InboxItem("demo-notify", "Reminder 1", "Due today. Want me to draft the email?",
            "reminder", false, null, listOf("draft" to "Draft it", "snooze" to "Snooze 1h"), System.currentTimeMillis() / 1000, false))
        }
      }
      // A naming in progress (SusNaming) through the demo's naming job, frozen for the captures: Voice #412 named
      // Frederico Rios mid-way on People → Voices to name; Speaker 3's voice named Conrad Doyle while its meetings are
      // relabelled, on Conrad's page; "-live": not frozen.
      "demo-naming-voices", "demo-naming-voices-live", "demo-naming-person", "demo-naming-person-live" -> {
        val naming = me.jagajaga.suslik.people.SusNaming
        naming.demoReset()
        val voices = page.startsWith("demo-naming-voices")
        me.jagajaga.suslik.meetings.MeetingsDemo.freezeNext = if (page.endsWith("-live")) null else if (voices) 4000L else 6900L
        val (voice, label, person, name) = if (voices) listOf("v_u412", "Voice #412", "v_frederico", "Frederico Rios")
          else listOf("v_u3", "Speaker 3", "v_conrad", "Conrad Doyle")
        naming.start("name", me.jagajaga.suslik.core.VoiceNaming.Asked.voice("name", voice, person, name), "/v1/voices/$voice/name",
          org.json.JSONObject().put("name", name).put("person_id", person), name, label)
        me.jagajaga.suslik.meetings.MeetingsDemo.freezeNext = null
        activity.navigation().navigateTo(if (voices) me.jagajaga.suslik.people.SusVoicesController(activity, activity.currentTdlib())
          else me.jagajaga.suslik.people.SusPersonController(activity, activity.currentTdlib()).setPerson(person, "meetings"))
      }
      "demo-naming-reset" -> me.jagajaga.suslik.people.SusNaming.demoReset()
      // Meetings with a demo day's list (MeetingsDemo.day): imports dated in another zone, one undated.
      "demo-meetings-day" -> {
        me.jagajaga.suslik.meetings.MeetingsDemo.day = true
        me.jagajaga.suslik.ui.SusDrawer.openSection(activity, me.jagajaga.suslik.meetings.SusMeetingsController(activity, activity.currentTdlib()))
      }
      // The person page's voice fixes (People): a sample's option sheet, and the voice picker of "Same voice as…".
      "demo-voice-sample" -> {
        val c = me.jagajaga.suslik.people.SusPersonController(activity, activity.currentTdlib()).setPerson(me.jagajaga.suslik.people.PeopleDemo.BLAKE, "info")
        activity.navigation().navigateTo(c)
        org.thunderdog.challegram.tool.UI.post({ c.demoSampleSheet() }, 1500)
      }
      "demo-voice-merge" -> {
        val p = me.jagajaga.suslik.people.PeopleDemo.person(me.jagajaga.suslik.people.PeopleDemo.BLAKE)
        activity.navigation().navigateTo(me.jagajaga.suslik.people.SusVoicePickerController(activity, activity.currentTdlib())
          .setup(p, "Same voice as…",
            "${p.name} and the voice you pick become one: samples, meetings and names together.") {})
      }
      // The update download (Settings → Updates): the real published APK, slowed down so a capture lands mid-way;
      // "-cut" drops the connection at 35 %, "-retry" then resumes it with a range.
      "demo-update", "demo-update-cut", "demo-update-retry" -> {
        SusUpdater.demoStart(activity, page != "demo-update-retry", if (page == "demo-update-cut") 0.35f else 0f)
        if (activity.navigation().currentStackItem !is me.jagajaga.suslik.settings.SusUpdatesController) {
          activity.navigation().navigateTo(me.jagajaga.suslik.settings.SusUpdatesController(activity, activity.currentTdlib()))
        }
      }
      // Liquid glass captures (design/liquid-coverage.md): one surface each. Chat details in "Trip to Varmond" (three
      // days of messages, two unread): reply/edit bar, selection, search, emoji panel, attach menu, chat actions sheet,
      // the "hold to record" tooltip, scrolled up (scroll-to-bottom button, date pills); and the app-wide ones.
      "demo-surface-searchhere" -> (activity.navigation().currentStackItem ?: return false).suslikDemoOpenSearch()
      "demo-surface-toast" -> org.thunderdog.challegram.tool.UI.showToast("Copied to the clipboard", android.widget.Toast.LENGTH_LONG)
      "demo-surface-alert" -> (activity.navigation().currentStackItem ?: return false).openAlert(R.string.Confirm,
        "Sign out of Suslik on this phone? Your chats stay on the server.", { _, _ -> })
      "demo-surface-rename" -> chatIdByTitle(activity, "Trip to Varmond").takeIf { it != 0L }?.let { SusActions.rename(activity.navigation().currentStackItem ?: return false, it) }
      "demo-surface-more" -> (activity.navigation().currentStackItem ?: return false).showMore(intArrayOf(R.id.btn_suslikUpdates, R.id.btn_suslikLogout),
        arrayOf("Check for updates", "Sign out"), 0)
      "demo-surface-options" -> (activity.navigation().currentStackItem ?: return false).showOptions(
        "Trip to Varmond",
        intArrayOf(R.id.btn_suslikUpdates, R.id.btn_suslikLogout, R.id.btn_suslikUpdates),
        arrayOf("Rename", "Export as Markdown",
          "Delete chat"),
        intArrayOf(org.thunderdog.challegram.navigation.ViewController.OptionColor.NORMAL, org.thunderdog.challegram.navigation.ViewController.OptionColor.NORMAL,
          org.thunderdog.challegram.navigation.ViewController.OptionColor.RED),
        intArrayOf(R.drawable.baseline_edit_24, R.drawable.baseline_share_24, R.drawable.baseline_delete_24)) { _, _ -> true }
      // Replies (emulator check, smoke page "reply"): where the bubbles are, in logcat ("reply geometry: …").
      // Empties the open chat's message field (a word adb typed late must not run into the next step's text).
      "demo-reply-clear-input" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikDemoClearInput() ?: return false
      "demo-reply-where", "demo-reply-where-newest" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikDemoReplyGeometry(page.endsWith("-newest")) ?: return false
      "demo-meeting-chat" -> chatIdByTitle(activity, "Meeting 1").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // A plain chat with the bot (no static subtitle: the title centred), and the same chat while the bot types.
      // Read aloud (SusReadAloud, demo: no audio, the state on a timer): the reading chat with its newest answer playing,
      // or paused after 2 s.
      "demo-read-aloud", "demo-read-aloud-paused" -> chatIdByTitle(activity, "Reading demo").takeIf { it != 0L }?.let {
        activity.suslikOpenChat(it, 0)
        org.thunderdog.challegram.tool.UI.post({
          val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return@post
          val a = c.manager.adapter ?: return@post
          val m = (0 until a.messageCount).asSequence().mapNotNull { a.getMessage(it) }.firstOrNull { it.suslikHasAnswerRow() } ?: return@post
          SusReadAloud.stopAll()
          SusAnswerRow.readAloud(m)
          if (page.endsWith("-paused")) org.thunderdog.challegram.tool.UI.post({ SusAnswerRow.readAloud(m) }, 2500)
        }, 2500)
      }
      "demo-reading" -> chatIdByTitle(activity, "Reading demo").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      "demo-chat", "demo-chat-typing" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let {
        activity.suslikOpenChat(it, 0)
        if (page == "demo-chat-typing") org.thunderdog.challegram.tool.UI.post({ me.jagajaga.suslik.core.FakeBackend.demoTyping("Code review", 20_000) }, 1500)
      }
      // Drafts (sus Drafts): the capture types them for real; this empties them first, so each pass starts clean.
      "demo-drafts-clear" -> {
        val tdlib = activity.currentTdlib()
        for (id in 101L..150L) if (tdlib.chat(id)?.draftMessage != null) tdlib.client().send(org.drinkless.tdlib.TdApi.SetChatDraftMessage(id, null, null)) { }
      }
      // Failed sends (CI): the demo chat the failure checks write in.
      "demo-send-chat" -> chatIdByTitle(activity, "Chat A").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // The menu of the newest failed message in the open chat, as a tap opens it (the CI emulator lags so much that
      // adb's taps often arrive as long-presses).
      "demo-send-menu" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        val lm = c.manager.layoutManager
        var best: org.thunderdog.challegram.component.chat.MessageView? = null
        for (i in 0 until lm.childCount) {
          val v = lm.getChildAt(i)
          val mv = v as? org.thunderdog.challegram.component.chat.MessageView
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.filterIsInstance<org.thunderdog.challegram.component.chat.MessageView>().firstOrNull() }
          val m = mv?.message ?: continue
          if (m.isFailed && (best == null || m.id > best.message.id)) best = mv
        }
        best?.suslikOpenMenu() ?: return false
      }
      // The owner's "the reply never appears after I come back" (sus CatchUp): opens "Code review" and sends from
      // code (adb typing is unreliable). The demo's live stream then pauses 2 s after Home, as with Google push.
      // "-wait": the bot answers 20 s later, while the app is away; "-stream": the answer streams for ~10 s and is cut
      // mid-way.
      // Owner messages the bot has not got (gateway delivery): one failed (red mark, Resend), one waiting (clock).
      "demo-delivery" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let {
        activity.suslikOpenChat(it, 0)
        org.thunderdog.challegram.tool.UI.post({ me.jagajaga.suslik.core.FakeBackend.demoDelivery("Code review") }, 1500)
      }
      // A photo sent the way the owner sent his (0.29.1.46714, chat 101): Telegram X's own path
      // (MessagesController.sendPhotoCompressed, a generated photo from the camera's private folder), uploaded slowly
      // enough to see the progress. Then the bot's photo (received: downloaded), a client restart (Telegram X closes an
      // unused TDLib client and starts a new one in the same process), and the phone losing its copies.
      "demo-photo" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        me.jagajaga.suslik.core.FakeBackend.demoUploadStepMs = 900
        activity.suslikOpenChat(chatId, 0)
        org.thunderdog.challegram.tool.UI.post({
          val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController
          val file = demoPhoto(org.thunderdog.challegram.U.generatePicturePath(true), false)
          lastDemoPhoto = file
          android.util.Log.i("Suslik", "demo photo: sending ${file.length()} bytes")
          c?.sendPhotoCompressed(file.path, null, false)
        }, 2500)
      }
      // The same photo picked the way a phone without storage permission hands it over (owner, 0.29.1.47672: system
      // photo picker / gallery or screenshot share): a content:// URI from MediaStore, sent as Telegram X's share does
      // (MainController.addShareUri), so Telegram X's generator has to read the URI.
      "demo-photo-share" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        me.jagajaga.suslik.core.FakeBackend.demoUploadStepMs = 900
        activity.suslikOpenChat(chatId, 0)
        org.thunderdog.challegram.tool.UI.post({
          val tmp = demoPhoto(java.io.File(activity.cacheDir, "share-src.jpg"), false)
          val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "Screenshot_20261103_101500_Suslik.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
          }
          val uri = activity.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
          if (uri == null) {
            android.util.Log.i("Suslik", "demo photo share: MediaStore insert failed")
          } else {
            activity.contentResolver.openOutputStream(uri)?.use { out -> tmp.inputStream().use { it.copyTo(out) } }
            tmp.delete()
            val path = uri.toString()
            val opts = org.thunderdog.challegram.loader.ImageReader.getImageSize(path)
            val inSample = org.thunderdog.challegram.loader.ImageReader.calculateInSampleSize(opts, 1280, 1280)
            val input = org.thunderdog.challegram.filegen.PhotoGenerationInfo.newFile(path, 0)
            val photo = org.drinkless.tdlib.TdApi.InputMessagePhoto(org.drinkless.tdlib.TdApi.InputPhoto(input, null, null, null, opts.outWidth / inSample, opts.outHeight / inSample), null, false, null, false)
            android.util.Log.i("Suslik", "demo photo share: sending ${uri.scheme} ${opts.outWidth}x${opts.outHeight}")
            // Through Tdlib.sendMessage like the app's share: Telegram X adds the sending bubble from the answer.
            activity.currentTdlib().sendMessage(chatId, null, null, org.drinkless.tdlib.TdApi.MessageSendOptions(), photo)
          }
        }, 6000) // after the chat has loaded (an earlier send races the first history load on the slow emulator)
      }
      // Attaching (ui/SusPaste, the system picker, one message for the bot). "-clip" opens the chat and puts a screenshot
      // on the real clipboard: the check long-presses the field and taps the system's Paste ("-paste" is the same menu
      // item when the system shows none). "-keyboard" is what a keyboard does: commitContent on the field's input
      // connection. "-picker" opens the real system picker on Downloads, holding 3 pictures and a PDF. "-big" attaches a
      // file over a lowered upload limit and a small one; "-nolimit" restores it. "-text" puts text on the clipboard.
      "demo-attach", "demo-attach-clip" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        me.jagajaga.suslik.core.FakeBackend.demoUploadStepMs = 350
        activity.suslikOpenChat(chatId, 0)
        org.thunderdog.challegram.tool.UI.post({
          val uri = demoPick(activity, "Screenshot_20261105_101500.png", "image/png", 0)
          val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
          cm.setPrimaryClip(android.content.ClipData.newUri(activity.contentResolver, "Screenshot", uri))
          android.util.Log.i("Suslik", "demo attach: screenshot on the clipboard")
        }, 4000)
      }
      "demo-attach-files", "demo-attach-limits" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        me.jagajaga.suslik.core.FakeBackend.demoUploadStepMs = 350
        activity.suslikOpenChat(chatId, 0)
      }
      "demo-attach-text" -> {
        val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("text", "plain text from the clipboard"))
      }
      "demo-attach-paste" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikInputView()?.onTextContextMenuItem(android.R.id.paste)
      "demo-attach-keyboard" -> {
        val input = (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikInputView()
        val uri = demoPick(activity, "sticker.webp", "image/webp", 1)
        val info = android.view.inputmethod.EditorInfo()
        val connection = input?.onCreateInputConnection(info)
        val done = connection != null && androidx.core.view.inputmethod.InputConnectionCompat.commitContent(connection, info,
          androidx.core.view.inputmethod.InputContentInfoCompat(uri, android.content.ClipDescription("sticker", arrayOf("image/webp")), null), 0, null)
        android.util.Log.i("Suslik", "demo attach: the field took the keyboard's picture: $done")
      }
      "demo-attach-picker" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.let { c ->
        demoPick(activity, "suslik-pick-1.jpg", "image/jpeg", 2)
        demoPick(activity, "suslik-pick-2.png", "image/png", 3)
        demoPick(activity, "suslik-pick-3.webp", "image/webp", 4)
        demoPick(activity, "suslik-pick-отчёт.pdf", "application/pdf", 5)
        SusAttach.openFiles(activity,
          android.provider.DocumentsContract.buildRootUri("com.android.providers.downloads.documents", "downloads")) { uris ->
          android.util.Log.i("Suslik", "demo attach: the picker gave ${uris.size} files")
          SusPaste.attachFiles(c, uris)
        }
      }
      "demo-attach-big" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.let { c ->
        me.jagajaga.suslik.core.FakeBackend.demoUploadLimit(1L shl 20)
        val big = demoPick(activity, "suslik-pick-big.mov", "video/quicktime", 6)
        val small = demoPick(activity, "suslik-pick-small.jpg", "image/jpeg", 7)
        SusPaste.attachFiles(c, listOf(big, small))
      }
      // Past the gateway's limit of a message: 20 go as one, 2 are failed bubbles with the error, Resend sends them.
      "demo-attach-many" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.let { c ->
        SusPaste.attachFiles(c, (1..22).map { demoPick(activity, "suslik-many-$it.jpg", "image/jpeg", it) })
      }
      "demo-attach-nolimit" -> me.jagajaga.suslik.core.FakeBackend.demoUploadLimit(4096L shl 20)
      // The "+" check (smoke page attach-plus): a picture for the system photo picker and a PDF for the file picker, newest
      // on the phone so both pickers show them first.
      "demo-attach-seed" -> {
        demoPick(activity, "suslik-plus-photo.jpg", "image/jpeg", 3)
        demoPick(activity, "suslik-plus-report.pdf", "application/pdf", 5)
        android.util.Log.i("Suslik", "demo attach: seeded the pickers")
      }
      "demo-photo-bot" -> {
        val file = demoPhoto(java.io.File(activity.cacheDir, "bot-photo.jpg"), true)
        android.util.Log.i("Suslik", "demo bot photo: " + me.jagajaga.suslik.core.FakeBackend.demoBotPhoto("Code review", file, 1280, 960))
      }
      // A bot reply whose file is attached a few seconds after its text (the gateway's late transcript row): the
      // bubble must become the file. Logs what the chat shows for it ("late file bubble: …").
      "demo-late-file" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        activity.suslikOpenChat(chatId, 0)
        val file = java.io.File(activity.cacheDir, "late-report.pdf")
        file.writeBytes("%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\ntrailer<</Root 1 0 R>>\n%%EOF\n".toByteArray())
        org.thunderdog.challegram.tool.UI.post({
          android.util.Log.i("Suslik", "late file: sent " + me.jagajaga.suslik.core.FakeBackend.demoBotLateFile("Code review", file, "PDF is ready, 6 pages.", 3000))
          org.thunderdog.challegram.tool.UI.post({
            val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return@post
            val a = c.manager.adapter ?: return@post
            val m = (0 until a.messageCount).asSequence().mapNotNull { a.getMessage(it) }.filter { !it.isOutgoing }.maxByOrNull { it.id }
            android.util.Log.i("Suslik", "late file bubble: " + (m?.javaClass?.simpleName ?: "none") + " " + (m?.message?.content?.javaClass?.simpleName ?: ""))
          }, 7000)
        }, 2500)
      }
      // The sent-photo check (smoke page sent-photo, part of the publish gate): the owner's screenshot (pushed into
      // MediaStore by the check, a 1440x3120 JPEG named with spaces) sent through the real UI. "-chat" opens the chat
      // with an upload slow enough to see the sending bubble; "-clip" puts the screenshot on the clipboard as the
      // screenshot toolbar's Copy does (the check then long-presses the field and taps the system's Paste); "-keyboard"
      // is a keyboard's screenshot suggestion (commitContent). "-where" logs where the newest sent photo is drawn.
      // "-pause": the live stream drops 1 s after the app leaves the front and comes back with it (a reconnect).
      "demo-sent-photo-chat" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let {
        me.jagajaga.suslik.core.FakeBackend.demoUploadStepMs = 4_000 // 20 s of sending: time to look at it on the slow CI emulator
        me.jagajaga.suslik.core.FakeBackend.keepMessages()
        activity.suslikOpenChat(it, 0)
      }
      "demo-sent-photo-clip", "demo-sent-photo-keyboard" -> {
        val uri = newestScreenshot(activity) ?: run {
          android.util.Log.i("Suslik", "sent photo: no screenshot in MediaStore")
          return false
        }
        if (page.endsWith("-clip")) {
          val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
          cm.setPrimaryClip(android.content.ClipData.newUri(activity.contentResolver, "Screenshot", uri))
          android.util.Log.i("Suslik", "sent photo: screenshot on the clipboard")
        } else {
          val input = (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikInputView()
          val info = android.view.inputmethod.EditorInfo()
          val connection = input?.onCreateInputConnection(info)
          val done = connection != null && androidx.core.view.inputmethod.InputConnectionCompat.commitContent(connection, info,
            androidx.core.view.inputmethod.InputContentInfoCompat(uri, android.content.ClipDescription("Screenshot", arrayOf("image/jpeg")), null), 0, null)
          android.util.Log.i("Suslik", "sent photo: the field took the keyboard's screenshot: $done")
        }
      }
      "demo-bubble-where" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikDemoBubbleGeometry() ?: run {
        android.util.Log.i("Suslik", "bubble: no chat open")
      }
      "demo-photo-where" -> (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikDemoPhotoGeometry() ?: run {
        android.util.Log.i("Suslik", "sent photo: no chat open")
      }
      "demo-sent-photo-pause" -> me.jagajaga.suslik.core.FakeBackend.demoPauseAfterMs = 1_000
      "demo-photo-restart" -> activity.currentTdlib().stressTest(1)
      "demo-photo-gone" -> {
        lastDemoPhoto?.delete()
        activity.currentTdlib().client().send(me.jagajaga.suslik.core.SusFunctions.Api("POST", "local:clear-cache", null)) { }
        android.util.Log.i("Suslik", "demo photo: the phone's copies deleted")
      }
      "demo-resume-wait", "demo-resume-stream" ->chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        val stream = page == "demo-resume-stream"
        me.jagajaga.suslik.core.FakeBackend.demoPauseAfterMs = 2_000
        me.jagajaga.suslik.core.FakeBackend.demoReplyDelayMs = if (stream) 800 else 20_000
        activity.suslikOpenChat(chatId, 0)
        val text = if (stream) "Walk me through the upload handler step by step: offsets, retries, checksums, what the server " +
          "stores after each chunk, how a cut connection resumes, and what the phone shows meanwhile. Then the same for downloads, " +
          "then for voice notes, and finish with the three things most likely to break on a train with a weak signal, in order." else "Are you still there?"
        org.thunderdog.challegram.tool.UI.post({
          val input = org.drinkless.tdlib.TdApi.InputMessageText(org.drinkless.tdlib.TdApi.FormattedText(text, arrayOf()), null, true)
          activity.currentTdlib().client().send(org.drinkless.tdlib.TdApi.SendMessage(chatId, null, null, null, null, input)) { }
        }, 2500)
      }
      // The chat's newest bot reply is hidden on the server while the stream is paused (no event): back in front, the
      // catch-up must take it off the open chat (sus CatchUp.gone; resume.sh mode "hidden").
      "demo-resume-hidden" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { chatId ->
        me.jagajaga.suslik.core.FakeBackend.demoPauseAfterMs = 2_000
        me.jagajaga.suslik.core.FakeBackend.demoHideOnPauseChat = chatId
        activity.suslikOpenChat(chatId, 0)
      }
      // Thinking steps (ui/SusThinking*): the bot working in "Code review" — live (about 11 s of steps, then the reply),
      // or frozen at <ms> for a still ("-expanded" opens the steps list); past 10800 ms it ends with the reply and its pill.
      // suslik://settings/demo-send-fail-<mode>: how the demo server fails the next sends (FakeBackend.setSendFailure:
      // off, 400, 503, 503x2, net, lost…), to see a failed bubble, its menu, Resend and the automatic retry.
      // Interactive cards (design/mockups/interactive): one demo chat per mockup; "pick" is the owner's 24-row card.
      "demo-widget", "demo-widget-probe", "demo-widget-frames", "demo-widget-bot" -> {
        val title = when (page) { "demo-widget-probe" -> "Widget sandbox"; "demo-widget-frames" -> "Widget frames"; "demo-widget-bot" -> "Bot sudoku"; else -> "Sudoku" }
        val chat = chatIdByTitle(activity, title).takeIf { it != 0L } ?: return false
        activity.suslikOpenChat(chat, 0)
      }
      // The CI flow's eyes: the live page's place on screen, in the log (smoke page widget-flow).
      "demo-widget-where" -> me.jagajaga.suslik.ui.widgets.SusWidgetHost.logWhere()
      "demo-widget-crash" -> me.jagajaga.suslik.ui.widgets.SusWidgetHost.killRenderer()
      "demo-cards-checklist", "demo-cards-confirm", "demo-cards-choice", "demo-cards-form", "demo-cards-answered", "demo-cards-pick" -> {
        val title = when (page) {
          "demo-cards-confirm" -> "Promotions cleanup"
          "demo-cards-choice" -> "Follow-up with Blake"
          "demo-cards-form" -> "Dinner on Thursday"
          "demo-cards-answered" -> "Inbox since Friday"
          "demo-cards-pick" -> "Утренние дайджесты писем"
          else -> "Mail triage"
        }
        val chat = chatIdByTitle(activity, title).takeIf { it != 0L } ?: return false
        activity.suslikOpenChat(chat, 0)
      }
      // The demo draft reply card (smoke page cards-draft): the chat, and its Edit's editor over it.
      "demo-cards-draft", "demo-cards-draft-edit" -> {
        val chat = chatIdByTitle(activity, "Встреча с Орловыми по поводу сада").takeIf { it != 0L } ?: return false
        activity.suslikOpenChat(chat, 0)
        if (page == "demo-cards-draft-edit") org.thunderdog.challegram.tool.UI.post({
          val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController
          val id = me.jagajaga.suslik.core.TdFactory.toTdMessageId(4)
          val card = me.jagajaga.suslik.core.SusEngine.heldCard(chat, id, "c_abcdef012345")
          if (c != null && card != null) me.jagajaga.suslik.ui.cards.SusCardEdit.open(c, chat, id, card)
          else android.util.Log.i("Suslik", "card edit: no chat or card on screen")
        }, 2500)
      }
      // Where the lowest card on screen has its controls (smoke pages cards-pick, cards-all, cards-tap), one log line
      // each: "cards at top Y bottom Y answered B", "cards at fold X Y <words>", "cards at item0 X Y", "cards at submit X Y".
      // Graphs (smoke page graphs-flow): where the dots of the graph on screen are, to tap them for real.
      // The live meeting screen (smoke page "live"): a room with a fed transcript and an answer, the Mac on a call
      // followed here, a phone call on, nothing live; Stop; where its rows are.
      "demo-live-room", "demo-live-mac", "demo-live-call", "demo-live-idle" -> {
        me.jagajaga.suslik.live.SusLive.demo(activity, page.removePrefix("demo-live-"))
        me.jagajaga.suslik.live.SusLiveController.open(activity)
      }
      "demo-live-stop" -> me.jagajaga.suslik.live.SusLive.demo(activity, "stop")
      "demo-live-where" -> (activity.navigation().currentStackItem as? me.jagajaga.suslik.live.SusLiveController)?.logWhere() ?: return false
      "demo-graph-where" -> (activity.navigation().currentStackItem as? me.jagajaga.suslik.graphs.SusGraphsController)?.logWhere() ?: return false
      "demo-cards-where" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        val lines = cardWhere(c.getWrapUnchecked())
        if (lines.isEmpty()) android.util.Log.i("Suslik", "cards at: none on screen")
        for (l in lines) android.util.Log.i("Suslik", "cards at $l")
      }
      // "Forward to" for the newest message of the chat on screen (smoke page forward-sheet).
      "demo-forward" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        val a = c.manager.adapter ?: return false
        val m = (0 until a.messageCount).asSequence().mapNotNull { a.getMessage(it) }.maxByOrNull { it.id } ?: return false
        SusMessageActions.forward(c, arrayOf(m.message))
      }
      // Tables and code at the bubble's width (smoke page "tables"): the chat, and where a link drawn on a bubble is.
      "demo-tables" -> chatIdByTitle(activity, "Tables and code").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // The bot's links to its workspace documents (smoke page "workspace").
      // feature: notes
      "demo-workspace-chat" -> chatIdByTitle(activity, "Mutual connections").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      // A drag over a bot bubble in a chat too short to scroll (smoke page "tables"): it must not open the message menu.
      "demo-short-chat" -> chatIdByTitle(activity, "Code review").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      "demo-where-bot" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        val lm = c.manager.layoutManager
        var found = false
        for (i in 0 until lm.childCount) {
          val v = lm.getChildAt(i) ?: continue
          val mv = v as? org.thunderdog.challegram.component.chat.MessageView
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.firstOrNull { it is org.thunderdog.challegram.component.chat.MessageView } as? org.thunderdog.challegram.component.chat.MessageView }
            ?: continue
          val msg = mv.message ?: continue
          if (msg.isOutgoing) continue
          val o = (msg as? org.thunderdog.challegram.data.TGMessageText)?.suslikTextOrigin() ?: intArrayOf(40, mv.height - 120) // a captioned photo: on the caption
          val at = IntArray(2)
          mv.getLocationOnScreen(at)
          val canScroll = c.messagesView.canScrollVertically(1) || c.messagesView.canScrollVertically(-1)
          android.util.Log.i("Suslik", "bot bubble text at ${at[0] + o[0] + 40} ${at[1] + o[1] + 20} (${msg.javaClass.simpleName}, list can scroll: $canScroll)")
          found = true
          break
        }
        if (!found) android.util.Log.i("Suslik", "bot bubble: none on screen (${c.chat?.title}, ${lm.childCount} rows: ${(0 until lm.childCount).joinToString { i -> ((lm.getChildAt(i) as? org.thunderdog.challegram.component.chat.MessageView)?.message?.let { it.javaClass.simpleName + (if (it.isOutgoing) " out" else " in") }) ?: "?" }})")
      }
      // Every glass-header page at its very top (smoke page "topgap"): the first row starts below the header.
      "demo-open-files" -> SusDrawer.openSection(activity, me.jagajaga.suslik.files.SusFilesController(activity, activity.currentTdlib()))
      "demo-top-gap" -> {
        val c = activity.navigation().currentStackItem ?: return false
        val root = c.wrapUnchecked ?: return false
        val lists = ArrayList<androidx.recyclerview.widget.RecyclerView>()
        fun walk(v: android.view.View) {
          if (v is androidx.recyclerview.widget.RecyclerView && v.isShown) lists.add(v)
          if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        val list = lists.maxByOrNull { it.width.toLong() * it.height } ?: run {
          android.util.Log.i("Suslik", "top gap ${c.javaClass.simpleName}: no list"); return true
        }
        val lm = list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val reversed = lm?.reverseLayout == true
        val n = list.adapter?.itemCount ?: 0
        if (n > 0) list.scrollToPosition(if (reversed) n - 1 else 0)
        list.postDelayed({ list.scrollBy(0, -1_000_000) }, 500) // as far up as it goes
        list.postDelayed({
          val nav = root.parent as? android.view.View
          val navAt = IntArray(2)
          nav?.getLocationOnScreen(navAt)
          val headerBottom = navAt[1] + (nav?.paddingTop ?: 0)
          var first = Int.MAX_VALUE
          val at = IntArray(2)
          for (i in 0 until list.childCount) {
            val ch = list.getChildAt(i)
            if (ch.height == 0) continue
            ch.getLocationOnScreen(at)
            first = minOf(first, at[1])
          }
          android.util.Log.i("Suslik", "top gap ${c.javaClass.simpleName}: first $first header $headerBottom (pad ${list.paddingTop}, can scroll up ${list.canScrollVertically(-1)})")
        }, 1500)
      }
      // The page on screen scrolled to its end by its list's accessibility scroll action, as a screen reader scrolls
      // (smoke's page#end captures): no touch is injected, so a dropped motion event can never land as a tap on a row.
      // The shared invite-name vectors (smoke pushes vectors/invite_name.json to the app's external files) run through
      // the phone's own ICU grapheme clusters: smoke reads the verdict from the log.
      "demo-invite-name-vectors" -> {
        me.jagajaga.suslik.circles.SusCirclesStore.inviteClusters()
        val f = java.io.File(activity.getExternalFilesDir(null), "invite_name.json")
        val diff = runCatching { me.jagajaga.suslik.core.circles.InviteName.differences(org.json.JSONObject(f.readText())) }
        diff.getOrNull()?.forEach { android.util.Log.i("Suslik", "invite name differs: $it") }
        android.util.Log.i("Suslik", "invite name vectors: " + (diff.getOrNull()?.let { "${it.size} differ" } ?: "unread (${diff.exceptionOrNull()?.javaClass?.simpleName})"))
      }
      // the Asks page with its first card held as a whole (suspended, no_approval) at the top: smoke's page#held
      "demo-scroll-held" -> {
        val c = activity.navigation().currentStackItem as? me.jagajaga.suslik.circles.SusAsksController ?: return false
        android.util.Log.i("Suslik", "scroll held: " + c.demoScrollToHeld())
      }
      "demo-scroll-end" -> {
        val c = activity.navigation().currentStackItem ?: return false
        val root = c.wrapUnchecked ?: return false
        val lists = ArrayList<androidx.recyclerview.widget.RecyclerView>()
        fun walk(v: android.view.View) {
          if (v is androidx.recyclerview.widget.RecyclerView && v.isShown) lists.add(v)
          if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        val list = lists.maxByOrNull { it.width.toLong() * it.height } ?: return false
        var steps = 0
        fun step() {
          if (steps < 40 && list.canScrollVertically(1) && list.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null)) {
            steps++
            list.postDelayed({ step() }, 150)
          } else {
            android.util.Log.i("Suslik", "scroll end ${c.javaClass.simpleName}: $steps steps, at the end: ${!list.canScrollVertically(1)}")
          }
        }
        step()
      }
      "demo-tables-bottom" -> { // the newest message, as a chat opens
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        c.manager.layoutManager.scrollToPosition(0)
      }
      "demo-tables-top" -> { // the first (oldest) message: the narrow table that fits
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        val n = c.manager.adapter?.itemCount ?: 0
        if (n > 0) {
          c.manager.layoutManager.scrollToPosition(n - 1)
          // As far as it goes, after the jump has been laid out (and older messages it loaded): clear of the header.
          c.messagesView.postDelayed({
            val lm = c.manager.layoutManager
            for (i in 0 until lm.childCount) {
              val mv = lm.getChildAt(i) as? org.thunderdog.challegram.component.chat.MessageView ?: continue
              val t = mv.message as? org.thunderdog.challegram.data.TGMessageText ?: continue
              if (t.text?.text?.contains("Item 3") != true) continue
              c.messagesView.scrollBy(0, mv.top - c.messagesView.height / 4) // the narrow table well clear of the header
              break
            }
          }, 800)
        }
      }
      "demo-tables-where-open", "demo-tables-where-full", "demo-tables-where-gradle", "demo-tables-where-skill",
      "demo-tables-where-report" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        // gradle: the cut build-log line; skill: the skill named in Code review's "💾 Learned" notice (smoke page skill-notice);
        // report: the message-456 link in "Mutual connections" (smoke page workspace)
        val word = if (page.endsWith("-open")) "Open" else if (page.endsWith("-full")) "Full" else if (page.endsWith("-skill")) "community"
          else if (page.endsWith("-report")) "mutual" else "gradle"
        val lm = c.manager.layoutManager
        var found = false
        for (i in 0 until lm.childCount) {
          val v = lm.getChildAt(i) ?: continue
          val mv = v as? org.thunderdog.challegram.component.chat.MessageView
            ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).map { g.getChildAt(it) }.firstOrNull { it is org.thunderdog.challegram.component.chat.MessageView } as? org.thunderdog.challegram.component.chat.MessageView }
            ?: continue
          val m = mv.message as? org.thunderdog.challegram.data.TGMessageText ?: continue
          val p = m.suslikLinkPoint(word) ?: continue
          val at = IntArray(2)
          mv.getLocationOnScreen(at)
          val list = IntArray(2)
          c.messagesView.getLocationOnScreen(list)
          val y = at[1] + p[1]
          // Only a link inside the list's visible part counts (a view being laid out or animated away does not).
          if (!mv.isAttachedToWindow || y < list[1] + mv.resources.displayMetrics.density * 72 || y > list[1] + c.messagesView.height - mv.resources.displayMetrics.density * 24) {
            android.util.Log.i("Suslik", "tables link $word skipped at ${at[0] + p[0]} $y (view top ${at[1]}, list ${list[1]}..${list[1] + c.messagesView.height})")
            // Bring it to the middle of the list; the next ask finds it there, once the list is still.
            if (mv.isAttachedToWindow) c.messagesView.scrollBy(0, y - (list[1] + c.messagesView.height / 2))
            continue
          }
          val state = if (c.messagesView.scrollState == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) "idle" else "moving"
          android.util.Log.i("Suslik", "tables link $word $state at ${at[0] + p[0]} $y")
          found = true
          break
        }
        if (!found) android.util.Log.i("Suslik", "tables link $word: none on screen")
      }
      // Text selection in a long reply (smoke page "selection", SusSelectionDemo): the chat, a text size, where a word is.
      "demo-select-chat" -> chatIdByTitle(activity, SusSelectionDemo.title()).takeIf { it != 0L }?.let { SusSelectionDemo.open(activity, it) } ?: return false
      // Inline chips at the end of a line (smoke page "chipwrap", SusChipWrapDemo): the chat, where the reply's lines are.
      "demo-chipwrap-chat" -> chatIdByTitle(activity, SusChipWrapDemo.title()).takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) } ?: return false
      "demo-chipwrap-where-top", "demo-chipwrap-where-bottom" -> SusChipWrapDemo.where(activity, page.removePrefix("demo-chipwrap-where-"))
      // Comments on selected text (smoke page "comments"): in "Trip to Varmond", for the chat on screen once it is open.
      "demo-comments-chat" -> chatIdByTitle(activity, "Trip to Varmond").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) }
      "demo-comments-clear", "demo-comments-seed", "demo-comments-select", "demo-comments-compose", "demo-comments-sheet",
      "demo-comments-options", "demo-comments-edit", "demo-comments-send", "demo-comments-where" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        return me.jagajaga.suslik.ui.comments.SusComments.demo(c, page.removePrefix("demo-comments-"))
      }
      // feature: chats.sync.drafts
      // A draft changed here and on another device (smoke page "draft-versions"): the chat, two versions of an invented
      // draft in it (-seed short ones, -seed-long, -seed-sent: sent here meanwhile, -seed-files: files on the Mac),
      // the Compare sheet, where the tray is.
      "demo-draft-versions-chat" -> chatIdByTitle(activity, "Week plan").takeIf { it != 0L }?.let { activity.suslikOpenChat(it, 0) } ?: return false
      "demo-draft-versions-seed", "demo-draft-versions-seed-long", "demo-draft-versions-seed-sent", "demo-draft-versions-seed-files",
      "demo-draft-versions-sheet", "demo-draft-versions-where" -> {
        val c = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController ?: return false
        return SusDraftVersions.demo(c, page.removePrefix("demo-draft-versions-"))
      }
      // Visual QA captures: the gateway's bot away ("Bot offline" under a chat's title) and back.
      "demo-bot-offline", "demo-bot-online" -> me.jagajaga.suslik.core.FakeBackend.demoBot(page == "demo-bot-online")
      // Visual QA captures: fixes of data problems made with no network (Memory: "waiting to sync"), and the network back.
      "demo-people-offline", "demo-people-online" -> me.jagajaga.suslik.core.FakeBackend.demoPeopleReachable(page == "demo-people-online")
      else -> if (page.startsWith("demo-select-font-")) {
        return SusSelectionDemo.font(activity, page.removePrefix("demo-select-font-").toFloatOrNull() ?: return false)
      } else if (page.startsWith("demo-select-where-")) {
        SusSelectionDemo.where(activity, android.net.Uri.decode(page.removePrefix("demo-select-where-")))
      } else if (page.startsWith("demo-graph-")) {
        // Circles (smoke page graphs-zoom): demo-graph-zoom-2.5, demo-graph-focus-<circle id>, demo-graph-select-<node id>.
        val graphs = activity.navigation().currentStackItem as? me.jagajaga.suslik.graphs.SusGraphsController ?: return false
        graphs.demoGraph(page.removePrefix("demo-graph-"))
      } else if (page.startsWith("demo-files-set-")) {
        // Files (smoke page "files"): "demo-files-set-sort=name", "…-type=pdf", "…-q=seat 12A", "…-clear" on the open list.
        val files = activity.navigation().currentStackItem as? me.jagajaga.suslik.files.SusFilesController ?: return false
        files.demoSet(page.removePrefix("demo-files-set-"))
      } else if (page.startsWith("demo-find")) {
        // Universal search with this query in the field (adb typing drops characters): "demo-find" alone empties it.
        val top = activity.navigation().currentStackItem ?: return false
        top.suslikDemoSearch(page.removePrefix("demo-find").removePrefix("-"))
      } else if (page.startsWith("demo-surface-")) {
        val what = page.removePrefix("demo-surface-")
        val chat = chatIdByTitle(activity, "Trip to Varmond").takeIf { it != 0L } ?: return false
        val current = activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController
        if (current != null && current.chatId == chat) return current.suslikDemoSurface(what)
        activity.suslikOpenChat(chat, 0)
        if (what != "chat") org.thunderdog.challegram.tool.UI.post({
          (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.suslikDemoSurface(what)
        }, 3500)
      } else if (page.startsWith("demo-background")) {
        // Background work (ui/SusBackgroundCards): in "Chat A", a task running for 6 min 12 s with a
        // helper, after a done and a failed one; -expanded opens its steps and Stop, -sheet shows the done one's sheet,
        // -list stays on the chat list ("working in background…").
        val chat = chatIdByTitle(activity, "Chat A").takeIf { it != 0L } ?: return false
        SusBackgroundCards.demoExpanded = page.contains("-expanded")
        me.jagajaga.suslik.core.FakeBackend.demoBackground("Chat A", 6 * 60_000L + 12_000L, true)
        if (!page.contains("-list")) org.thunderdog.challegram.tool.UI.post({
          activity.suslikOpenChat(chat, 0)
          if (page.contains("-sheet")) org.thunderdog.challegram.tool.UI.post({ SusBackgroundCards.demoSheet() }, 3000)
        }, 800)
      } else if (page.startsWith("demo-thinking")) {
        val chat = chatIdByTitle(activity, "Code review").takeIf { it != 0L } ?: return false
        val frozen = Regex("-at-(\\d+)").find(page)?.groupValues?.get(1)?.toLongOrNull() ?: -1L
        SusThinkingDecoration.demoExpanded = page.contains("-expanded")
        activity.suslikOpenChat(chat, 0)
        org.thunderdog.challegram.tool.UI.post({
          me.jagajaga.suslik.core.FakeBackend.demoThinking("Code review",
            "What came out of the dinner with Victor?", frozen)
          if (page.contains("-sheet")) org.thunderdog.challegram.tool.UI.post({
            (activity.navigation().currentStackItem as? org.thunderdog.challegram.ui.MessagesController)?.let { c ->
              me.jagajaga.suslik.core.ThinkingSteps.latest(chat)?.let { SusThinkingSheet.show(c, it) }
            }
          }, 5000)
        }, 1500)
      } else if (page.startsWith("demo-send-fail-")) {
        me.jagajaga.suslik.core.FakeBackend.setSendFailure(page.removePrefix("demo-send-fail-"))
        android.util.Log.i("Suslik", "demo send failure: ${page.removePrefix("demo-send-fail-")}")
      } else {
        return false
      }
    }
    return true
  }

  private var lastDemoPhoto: java.io.File? = null

  /** The newest picture under Pictures/Screenshots (the sent-photo check pushes one there), as a content:// URI. */
  /**
   * The screenshot the sent-photo check pushed (.github/scripts/sent-photo.sh: into this app's own files folder,
   * sent-photo/), put into the phone's Screenshots as a new picture of its name. The app reads no other app's
   * pictures (no storage permission), so it adds the one a keyboard or the clipboard would hand it.
   */
  private fun newestScreenshot(activity: MainActivity): android.net.Uri? {
    val source = java.io.File(activity.getExternalFilesDir(null), "sent-photo").listFiles()
      ?.filter { it.isFile && it.name.endsWith(".jpg") }?.maxByOrNull { it.lastModified() } ?: return null
    val resolver = activity.contentResolver
    val store = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    resolver.delete(store, android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(source.name))
    val values = android.content.ContentValues().apply {
      put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, source.name)
      put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
      put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/Screenshots")
    }
    val uri = resolver.insert(store, values) ?: return null
    resolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
    return uri
  }

  /** A numbered picture (or a PDF, or a 2 MB file) in the phone's shared storage, replacing an older one of that name. */
  private fun demoPick(activity: MainActivity, name: String, mime: String, number: Int): android.net.Uri {
    val resolver = activity.contentResolver
    val store = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
    resolver.delete(store, android.provider.MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(name))
    val values = android.content.ContentValues().apply {
      put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
      put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download")
    }
    val uri = resolver.insert(store, values)!!
    resolver.openOutputStream(uri)!!.use { out ->
      when {
        mime == "application/pdf" -> {
          val pdf = android.graphics.pdf.PdfDocument()
          val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create())
          page.canvas.drawText("Suslik demo report", 72f, 96f, android.graphics.Paint().apply { textSize = 24f })
          pdf.finishPage(page)
          pdf.writeTo(out)
          pdf.close()
        }
        mime.startsWith("video/") -> out.write(ByteArray(2 shl 20))
        else -> {
          val w = if (number % 2 == 0) 1080 else 1280
          val h = if (number == 0) 2400 else if (number % 2 == 0) 1440 else 960
          val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
          val canvas = android.graphics.Canvas(bitmap)
          val palette = intArrayOf(0xFF3949AB.toInt(), 0xFFD81B60.toInt(), 0xFF00897B.toInt(), 0xFFF4511E.toInt(), 0xFF5E35B1.toInt(), 0xFF43A047.toInt(), 0xFF6D4C41.toInt(), 0xFF546E7A.toInt())
          canvas.drawColor(palette[number % palette.size])
          val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = minOf(w, h) / 2f
          }
          canvas.drawText(number.toString(), w / 2f, h / 2f + paint.textSize / 3f, paint)
          val format = when (mime) {
            "image/png" -> android.graphics.Bitmap.CompressFormat.PNG
            "image/webp" -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
            else -> android.graphics.Bitmap.CompressFormat.JPEG
          }
          bitmap.compress(format, 90, out)
          bitmap.recycle()
        }
      }
    }
    return uri
  }

  /** A camera-sized JPEG with bands and a disc, so a capture shows at once whether the picture is drawn. */
  private fun demoPhoto(file: java.io.File, landscape: Boolean): java.io.File {
    val w = if (landscape) 1280 else 960
    val h = if (landscape) 960 else 1280
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val colors = if (landscape) intArrayOf(0xFF2E7D32.toInt(), 0xFFF9A825.toInt(), 0xFF00838F.toInt()) else intArrayOf(0xFFE65100.toInt(), 0xFF6A1B9A.toInt(), 0xFF00897B.toInt())
    val band = h / colors.size + 1
    for (i in colors.indices) {
      paint.color = colors[i]
      canvas.drawRect(0f, (i * band).toFloat(), w.toFloat(), ((i + 1) * band).toFloat(), paint)
    }
    paint.color = 0xFFFFFFFF.toInt()
    canvas.drawCircle(w / 2f, h / 2f, minOf(w, h) / 4f, paint)
    file.parentFile?.mkdirs()
    java.io.FileOutputStream(file).use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
    bitmap.recycle()
    return file
  }

  /** The lowest drawn card in the chat's views: where its controls are on screen ([SusCardBlock.where]). */
  private fun cardWhere(v: android.view.View?): List<String> {
    var best: List<String> = emptyList()
    var bestY = Int.MIN_VALUE
    fun walk(x: android.view.View?) {
      if (x is org.thunderdog.challegram.component.chat.MessageView) {
        val w = x.message?.susCard?.where() ?: return
        val y = w.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: return
        if (y > bestY) { bestY = y; best = w }
        return
      }
      if (x is android.view.ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
    }
    walk(v)
    return best
  }

  private fun chatIdByTitle(activity: MainActivity, title: String): Long {
    val tdlib = activity.currentTdlib()
    for (id in 101L..150L) if (tdlib.chat(id)?.title == title) return id
    return 0L
  }

}
