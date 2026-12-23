/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core.circles;

import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.DIR;
import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.code;
import static me.jagajaga.suslik.core.circles.CirclesScreensGuardTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;

/**
 * The circles screens say what the owner's circles model does (2026-12-19, the Blocked marker 2026-12-20), read from
 * their code: only a circle marked Blocked says it blocks, on its form and in the list, and one with nothing ticked says
 * calmly that it shares nothing yet; the form goes name, what it shares, people, Urgent; a person's page names every circle they are in and what they get
 * from all of them, or that a list blocks them; someone in no circle is placed from the Questions tab; a part's kind is
 * his to set.
 */
public class CircleSetsScreensGuardTest {
  static String flat (String file) throws IOException {
    return code(read(DIR.resolve(file))).replaceAll("\\s+", " ");
  }

  static String fun (String flat, String start) {
    int i = flat.indexOf(start);
    assertTrue("has " + start, i >= 0);
    int next = flat.indexOf(" private fun ", i + start.length());
    return flat.substring(i, next < 0 ? flat.length() : next);
  }

  @Test public void onlyACircleMarkedBlockedSaysItBlocks () throws IOException {
    String form = flat("SusCircleController.kt");
    assertTrue("the form says it plainly of a circle marked Blocked, from what is on screen",
      form.contains("if (choice.blocked) said(if (oldBlock) \"circle.blocks.old\" else \"circle.blocks\")"));
    assertFalse("nothing ticked is no block", form.contains("values.none { Ticks.on(it) }"));
    assertTrue("nothing ticked yet: the calm line", form.contains("if (!f.sharesAny()) said(\"circle.empty\")"));
    assertTrue("as a warning", form.contains("note(R.id.btn_suslikCircleBlocks, it, SusTextBlock.Tone.BAD"));
    assertTrue("the marker is his switch, in the registry's word",
      form.contains("Ticks.word(lang, \"circle.blocked\")") && form.contains("toggle(R.id.btn_suslikCircleBlocked,") && form.contains("R.id.btn_suslikCircleBlocked -> { blockedEdit = !choice(log).blocked"));
    String list = flat("SusCirclesController.kt");
    assertTrue("the list says it of a circle signed so, and calmly of one that shares nothing yet",
      list.contains("val blocks = log.blocks(c) val what = if (blocks) said(\"circle.blocks.line\") else shares.joinToString(\", \").ifEmpty { said(\"circle.empty.line\") }"));
    assertFalse("never \"Nothing is shared. The question comes to you.\" alone: its people get nothing from any circle", list.contains("\"cell.ask.line\""));
    assertTrue("a member blocked elsewhere is said so on the form", form.contains("log.blockedBy(p).filter { it != circle }"));
  }

  /** The circle's form offers no "Answer automatically": every answer is his to send (the owner's reset, 2026-12-23). */
  @Test public void theFormOffersNoAutomaticAnswers () throws IOException {
    String form = fun(flat("SusCircleController.kt"), "override fun items(");
    assertFalse("no automatic row", form.contains("R.id.btn_suslikCircleAuto,") || form.contains("w(\"autoSwitch\")"));
    assertTrue("Delete stays", form.contains("button(R.id.btn_suslikCircleDelete,"));
  }

  /**
   * Rule U7: every list of people's names on the circles pages is capped visibly (CircleWords.names, tested), never
   * joined whole: the People row, a circle's people, who a circle blocks, a proposal's people and who it leaves out.
   */
  @Test public void peoplesNamesAreCappedVisibly () throws IOException {
    for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) java.nio.file.Files.list(DIR)::iterator) {
      if (!p.toString().endsWith(".kt")) continue;
      String c = code(read(p)).replaceAll("\\s+", " ");
      assertFalse(p + " joins people's names whole", c.matches("(?s).*joinToString\\(\", \"\\) \\{ (\\w+ -> )?personName\\(.*"));
    }
    String page = flat("SusCirclesController.kt");
    assertTrue(page.contains("private fun names(people: List<String>): String = cw.names(people.map { personName(it) })"));
    assertTrue(page.contains("cw.counted(\"circle.count\", people.size.toLong())?.let { n -> if (people.isEmpty()) n else n + \": \" + names(people) }"));
    for (String use : new String[] {"peopleLine(log.people())", "val who = peopleLine(members)", "\"circle.blockedPeople.line\", \"people\" to names(b)",
      "\"proposal.leftOut\", \"people\" to names(b)", "val suggested = names(people)"}) assertTrue(use, page.contains(use));
  }

  /**
   * Rule U5: a blocked person's "Share more" widenings show as held while a circle blocks them: the card says so first,
   * and each row says Held, in grey, not in the colour of a live one. Unblocked, they read as before.
   */
  @Test public void aBlockedPersonsWideningsShowAsHeld () throws IOException {
    String page = flat("SusAskersController.kt");
    // the header over what they get wraps: in Russian it is longer than a line (review of #81)
    assertTrue(page.contains("said(\"person.together\")?.let { addHeader(it, wrap = true) }"));
    String list = code(read(DIR.resolve("../settings/SusList.kt"))).replaceAll("\\s+", " ");
    assertTrue(list.contains("add(ListItem(if (wrap) ListItem.TYPE_HEADER_MULTILINE else ListItem.TYPE_HEADER, 0, 0, text, false)"));
    String card = page.substring(page.indexOf("val widenings = log.widenings(pe)"), page.indexOf("w(\"previewAsk\""));
    assertTrue(card, card.contains("val held = log.blockedBy(pe).isNotEmpty() val heldWord = if (held) said(\"held\") else null"));
    assertTrue(card, card.contains("addCard(listOfNotNull(if (held) said(\"widenings.held\")?.let { note(R.id.btn_suslikAskerWideningsHeld, it, SusTextBlock.Tone.BAD) } else null) + widenings.map { r ->"));
    assertTrue(card, card.contains("val tone = if (held) SusMemoryRows.GREY else SusMemoryRows.PURPLE"));
    assertTrue(card, card.contains("cw.get(\"widen.contour\", \"contour\", contourName(contour, null)).orEmpty(), heldWord, tone, r)"));
    assertTrue(card, card.contains("listOfNotNull(cw.precision(b[\"precision\"] as? String ?: \"none\"), heldWord).joinToString(\"\\u00a0· \"), tone, r)"));
    assertFalse("no row in a live colour of its own", card.contains("SusMemoryRows.PURPLE, r)"));
    for (String lang : new String[] {"en", "ru"}) {
      assertTrue(lang, CircleWords.of(lang).said("widenings.held") != null && CircleWords.of(lang).said("held") != null);
    }
  }

  /** Rule S5: the members sheet's list is Save.picked's (tested: keeps whom the sheet does not show), never its own. */
  @Test public void theMembersSheetKeepsWhomItDoesNotShow () throws IOException {
    String form = flat("SusCircleController.kt");
    String sheet = fun(form, "internal fun members()");
    assertTrue(sheet, sheet.contains("peopleEdit = Save.picked(all, ticked, chosen)"));
    assertFalse(sheet, sheet.contains("filter"));
    // set only there, cleared after a Save, and by the demo's captures
    assertTrue(form.split("peopleEdit = ", -1).length - 1 == 3 && form.contains("peopleEdit = null") && form.contains("if (people != null) peopleEdit = people"));
  }

  /** Nor "Tell me right away": desk-core never makes a blocked person's question urgent (PROTOCOL §4). */
  @Test public void aBlockedCircleOffersNoUrgent () throws IOException {
    String form = flat("SusCircleController.kt");
    assertTrue("one urgent switch", form.split(java.util.regex.Pattern.quote("toggle(R.id.btn_suslikCircleUrgent,"), -1).length == 2);
    assertTrue("left out when the circle on screen is Blocked", form.contains("if (!choice.blocked) w(\"urgent\")?.let {"));
    // shown and saved as Save.formUrgent has it (tested: off with Blocked, and off again when a block ends), never as signed
    assertTrue(form.contains("private fun urgent(log: CircleLog): Boolean = Save.formUrgent(log, circle, isNew(), urgentEdit, choice(log))"));
    assertFalse(form.contains("log.circleUrgent(circle)"));
    assertTrue(form.contains("Save.circleFacts(log, circle, isNew(), nameEdit ?: if (isNew()) newName else null, urgent(log), facts(log), peopleEdit,"));
    // a Save that turns it off where no switch shows says so above Save (Save.turnsUrgentOffUnseen, tested)
    String save = form.substring(form.indexOf("if (mayApprove() && pending(log) != null) w(\"save\")?.let {"));
    save = save.substring(0, save.indexOf("SusMemoryRows.GREEN)))") + 1);
    assertTrue(save, save.contains("val urgentOff = Save.turnsUrgentOffUnseen(log, circle, isNew(), urgentEdit, choice)"));
    assertTrue(save, save.contains("addCard(listOfNotNull(if (urgentOff) said(\"circle.urgentOff\", \"switch\" to w(\"urgent\").orEmpty())?.let { note(R.id.btn_suslikCircleUrgentOff, it) } else null,"));
  }

  /**
   * The form's choice is Save.formChoice's (tested: blocking as signed stays Blocked), not its own; an old-form block
   * says why it blocks.
   */
  @Test public void theFormShowsABlockAsSigned () throws IOException {
    String form = flat("SusCircleController.kt");
    assertTrue(form.contains("if (blockedEdit ?: signed.blocked) return FactTicks.blockedOnes()") && form.contains("private fun choice(log: CircleLog): Ticks.Choice = Ticks.Choice(null, null, facts(log).blocked)"));
    assertFalse("no choice of its own", form.contains("Ticks.Choice(signed.levels"));
    assertTrue(form.contains("val oldBlock = blockedEdit == null && !isNew() && log.policyOp(circle) == \"policy.set\" && log.blocks(circle)")
      && form.contains("said(if (oldBlock) \"circle.blocks.old\" else \"circle.blocks\")"));
  }

  /** Who a circle blocks is said where they are listed or offered: a proposal's card (left out), a circle's row, a first ask. */
  @Test public void whoACircleBlocksIsSaidWhereTheyAreListed () throws IOException {
    String list = flat("SusCirclesController.kt");
    assertTrue("the card leaves them out", list.contains("val (people, left) = proposalPeople(log, p)") && list.contains("said(\"proposal.leftOut\"")
      && list.contains("{ accept(p, name, people) }"));
    assertTrue(fun(list, "private fun proposalPeople(").contains("val left = Save.blocked(log, named) return (named - left.toSet()) to left"));
    assertTrue("a circle's row", list.contains("Save.blocked(log, members)") && list.contains("said(\"circle.blockedPeople.line\"")
      && list.contains("listOfNotNull(what, who, stopped, old).joinToString("));
    String asks = flat("SusAsksController.kt");
    assertTrue("Choose a circle", asks.contains("if (log.blocks(c)) said(\"first.choose.blocked\", \"circle\" to n)") && asks.contains("pickMany(said(\"first.choose\") ?: return, labels,"));
    assertTrue("a suggested circle that blocks", asks.contains("if (log.blocks(suggested)) said(\"circle.blocks.line\")"));
  }

  /** The row that changes a circle's people says what it does, not "Members" again under the "Members" heading. */
  @Test public void theMembersRowSaysWhatItDoes () throws IOException {
    String form = flat("SusCircleController.kt");
    assertTrue(form.contains("said(\"members.edit\")?.let { button(R.id.btn_suslikCircleMembers,"));
    assertFalse("not the heading's word", form.contains("w(\"members\")?.let { button(R.id.btn_suslikCircleMembers,"));
  }

  @Test public void aPersonPageHasAllTheirCirclesAndWhatTheyGetTogether () throws IOException {
    String page = flat("SusAskersController.kt");
    assertFalse("no one circle per person", page.contains("circleOf("));
    assertTrue(page.contains("val circles = log.circlesOf(pe)") && page.contains("together(log, pe, circles)"));
    String together = fun(page, "private fun MutableList<ListItem>.together(");
    assertTrue("blocked first: nothing from any circle", together.contains("val blocked = log.blockedBy(pe) if (circles.isEmpty() || blocked.isNotEmpty())")
      && together.contains("said(\"person.blocked\"") && together.contains("said(\"person.noCircle\")"));
    assertTrue("else the union of their circles", together.contains("Ticks.together(circles.map { log.ticks(it) })"));
    String pick = fun(page, "private fun pickCircles(");
    assertTrue("several circles ticked at once", pick.contains("pickMany(") && pick.contains("Save.personCircles(log, pe, want)"));
    assertTrue("someone in none is placed", pick.contains("if (now.isEmpty()) want.takeIf { it.isNotEmpty() }?.let { Save.place(log, pe, it) }"));
  }

  @Test public void someoneInNoCircleIsPlacedFromTheQuestionsTab () throws IOException {
    String asks = flat("SusAsksController.kt");
    assertTrue("their cards are on the tab", asks.contains("val toPlace = firstAsks()") && asks.contains("for (rows in toPlace) {"));
    String cards = fun(asks, "private fun firstAsks(");
    assertTrue(cards.contains("optJSONArray(\"first_asks\")"));
    assertTrue("Yes takes only a circle of his that the server suggested", cards.contains("it in log.circles() && log.circlesOf(pe).isEmpty()"));
    assertTrue("Choose a circle", cards.contains("said(\"first.choose\")") && cards.contains("chooseCircles(pe)"));
    assertTrue("placed through the place route", flat("SusAsksController.kt").contains("Save.place(log, pe, circles)"));
  }

  /**
   * Circles of ticked facts: the Circles tab is the circles and New circle. No part kinds, no proposed circles, no
   * "Suslik found N parts" Confirm card (a topic's name is signed in a circle's own Save).
   */
  @Test public void theCirclesTabIsTheCirclesOnly () throws IOException {
    String tab = fun(flat("SusCirclesController.kt"), "override fun items(");
    String circles = tab.substring(tab.indexOf("if (part == Part.CIRCLES) {"), tab.indexOf("return@buildList", tab.indexOf("if (part == Part.CIRCLES) {")));
    assertTrue(circles.contains("circlesList(log)"));
    for (String gone : new String[] {"partKinds(", "proposalCards(", "contourNames("}) assertFalse("not on the Circles tab: " + gone, circles.contains(gone));
    assertFalse("no Confirm card in settings either", tab.contains("contourNames("));
    assertFalse("no home time zone row", tab.contains("R.id.btn_suslikCirclesHome"));
  }

  @Test public void aCardNothingSharedAnswersSaysItOnce () throws IOException {
    String asks = flat("SusAsksController.kt");
    assertTrue(asks.contains("val noFacts = suggestion?.state == \"failed\" && suggestion.why == \"no_facts\""));
    assertTrue("its head says when it came, no second \"write it yourself\"", asks.contains("noFacts -> came else ->"));
    assertTrue("no \"can't answer this kind of question\" under it", asks.contains("if (template && !noFacts) rows += leftOutRows(c, mine)"));
  }

  @Test public void topicsAndFactsAreTickBoxes () throws IOException {
    String base = flat("SusCirclesBase.kt");
    String bind = base.substring(base.indexOf("ListItem.TYPE_CHECKBOX_OPTION_REVERSE -> {"));
    bind = bind.substring(0, bind.indexOf("view.contentDescription"));
    assertTrue("a fact wraps, never cut with an ellipsis", bind.contains("view.setAllowMultiLineName(true)"));
    assertTrue("a row that opens shows a chevron", bind.contains("view.setDrawModifier(if (c.opens) chevron else null)"));
    assertTrue("its box is a target of its own, at least 48 dp", base.contains("const val CHECK_COLUMN_DP = 60")
      && base.contains("android.widget.FrameLayout.LayoutParams(org.thunderdog.challegram.tool.Screen.dp(CHECK_COLUMN_DP.toFloat()), android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.Gravity.START)")
      && bind.contains("box.visibility = if (c.opens && !c.off) View.VISIBLE else View.GONE") && bind.contains("box.setOnClickListener { toggled(item) }"));
    assertTrue("an off row is dimmed, its box too, and not tappable", bind.contains("view.findCheckBox()?.alpha = if (c.off) OFF_TEXT_ALPHA else 1f")
      && bind.contains("if (c.off) { view.setDisabledAlpha(OFF_TEXT_ALPHA) view.setEnabled(false) }"));
    assertTrue("the line over a tick box runs the card's width (no icon column to start at)",
      base.contains("this[i].viewType == ListItem.TYPE_CHECKBOX_OPTION_REVERSE) this[i - 1] = ListItem(ListItem.TYPE_SEPARATOR_FULL)"));
    String form = flat("SusCircleController.kt");
    assertTrue("a topic: its box, its count, and it opens its facts",
      form.contains("check(R.id.btn_suslikCircleTopic, contourName(id, contourHint(a, id)), id in f.parts, grouped(\"circle.facts.count\", counts?.optLong(id) ?: 0L), opens = true, payload = id)"));
    assertTrue("the facts page's topic is a tick box too", form.contains("addCard(listOf(check(R.id.btn_suslikCircleTopic, editor.topicName(topic), on)))"));
    assertTrue("a fact of an unticked topic is off: never shown as shared",
      form.contains("check(R.id.btn_suslikCircleFact, x.text, f.has(topic, x.ref, x.isPrivate), off = !on, payload = x)"));
    assertFalse("no switch for a topic", form.contains("topicRow(") || base.contains("TYPE_VALUED_SETTING_COMPACT_WITH_TOGGLER"));
  }

  @Test public void theFormGoesNameWhatItSharesPeopleUrgent () throws IOException {
    String form = fun(flat("SusCircleController.kt"), "override fun items(");
    int name = form.indexOf("R.id.btn_suslikCircleName"), shares = form.indexOf("topics(a, log, facts)"), blocked = form.indexOf("R.id.btn_suslikCircleBlocked"),
      people = form.indexOf("R.id.btn_suslikCircleMembers"), urgent = form.indexOf("R.id.btn_suslikCircleUrgent");
    assertTrue("name, what it shares, the marker, people, Urgent: " + name + " " + shares + " " + blocked + " " + people + " " + urgent,
      name > 0 && name < shares && shares < blocked && blocked < people && people < urgent);
    assertFalse("the names from Memory wait with his parts on the list, not on a circle's form", form.contains("contourNames("));
    String list = flat("SusCirclesController.kt");
    assertFalse("no Confirm card for the parts Suslik found: their names are signed in a circle's Save", list.contains("contourNames(circles?.optJSONArray(\"contours\"))"));
  }

  /**
   * The hub's tabs stay inside their strip: a tab that grows after the padding was fitted (its counter coming in) is
   * fitted again, or the selected pill ran past the strip and was cut square (capture hubCircles, 2026-12-20).
   */
  @Test public void tabsAreFittedAgainWhenATabGrows () throws IOException {
    String top = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("../app/src/main/java/org/thunderdog/challegram/navigation/ViewPagerTopView.java")),
      java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    int relayout = top.indexOf("private void relayout () {");
    assertTrue(relayout > 0);
    String body = top.substring(relayout, top.indexOf("}", top.indexOf("requestLayout();", relayout)));
    assertTrue("relayout fits the padding to the items as they are now",
      body.contains("if (suslikFitWidth > 0 && items != null && !items.isEmpty()) { this.itemPadding = suslikFittedPadding();"));
    assertTrue("before the widths it lays out", body.indexOf("suslikFittedPadding()") < body.indexOf("calculateTotalWidth()"));
  }
}
