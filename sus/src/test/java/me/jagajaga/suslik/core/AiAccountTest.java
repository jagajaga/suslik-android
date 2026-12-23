// SPDX-License-Identifier: GPL-3.0-or-later
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static me.jagajaga.suslik.core.AiAccount.Mode.*;
import static org.junit.Assert.*;

public class AiAccountTest {
  @Test public void keepTheConfirmedAccountUntilTheSwitchFinishes () throws Exception {
    AiAccount.Status status = new AiAccount.Status();
    JSONObject current = new JSONObject().put("selected", "claude").put("ready", new JSONArray().put("claude").put("codex"));
    status.update(current);
    status.start("use", CODEX);
    assertTrue(status.busy);
    assertEquals(CODEX, status.target);
    assertEquals(CLAUDE, status.account.selected);
    status.update(new JSONObject().put("busy", "use"));
    assertTrue(status.busy);
    assertEquals(CLAUDE, status.account.selected);
    assertEquals(CODEX, status.target);
    status.update(current.put("selected", "codex"));
    assertFalse(status.busy);
    assertNull(status.target);
    assertEquals(CODEX, status.account.selected);
  }

  @Test public void reopenedDuringSwitchOrPairing () throws Exception {
    AiAccount.Status status = new AiAccount.Status();
    status.update(new JSONObject().put("busy", "use").put("target", "codex").put("ready", new JSONArray()).put("chat", "claude"));
    assertTrue(status.busy);
    assertEquals(CODEX, status.target);
    assertNull(status.account.selected);
    assertEquals(CLAUDE, status.account.chat);
    status.update(new JSONObject().put("busy", "connect"));
    assertTrue(status.busy);
    assertNull(status.target);
    assertEquals(CLAUDE, status.account.chat);
  }


  @Test public void ticketIsOnlyReadFromTheOwnerEntryAndNeverKept () throws Exception {
    String token = new String(new char[43]).replace('\0', 'a');
    JSONObject link = new JSONObject().put("url", "https://example.test/secure/app" + AiAccount.CONTROL + "#" + token);
    JSONObject row = new JSONObject().put("id", AiAccount.ID).put("link", link);
    JSONArray rows = new JSONArray().put(row).put(new JSONObject().put("id", "other").put("link", "keep"));
    JSONObject response = new JSONObject().put("connections", new JSONArray()).put("extensions", rows)
      .put("more", new JSONObject().put("connectors", rows));
    String cached = Connect.cacheable(response);
    assertNotNull(cached);
    assertFalse(cached.contains(token));
    assertTrue(cached.contains("keep"));
    assertEquals(token, AiAccount.entry(row));
    assertNull(AiAccount.entry(row.put("id", "other")));
    assertNull(AiAccount.entry(row.put("id", AiAccount.ID).put("link", new JSONObject().put("url", "https://example.test/#" + token))));
    assertNull(AiAccount.ticket(token + "a"));
    assertNull(AiAccount.ticket(token.substring(1)));
  }

  private static AiAccount current () throws Exception {
    return new AiAccount(new JSONObject().put("ready", new JSONArray().put("claude").put("codex").put("codex-key"))
      .put("selected", "claude").put("circle", new JSONObject()));
  }

  @Test public void editsStayLocalAndAddingKeysRequiresFreshConsent () throws Exception {
    AiAccount saved = current();
    AiAccount a = new AiAccount(saved);
    assertEquals(CLAUDE, a.order.get(0));
    a.add(CODEX);
    a.add(CODEX);
    a.add(CLAUDE_KEY);
    assertEquals(2, a.order.size());
    a.enabled = true;
    assertNull(a.problem());
    assertTrue(saved.order.isEmpty());
    a.add(CODEX_KEY);
    assertNotNull(a.problem());
    assertThrows(IllegalStateException.class, a::circle);
    a.paid = true;
    java.util.Collections.swap(a.order, 0, 1);
    assertEquals("codex", a.circle().getJSONArray("order").get(0));
    assertTrue(a.circle().getBoolean("paid"));
    a.order.remove(CODEX_KEY);
    assertFalse(a.circle().getBoolean("paid"));
    a.add(CODEX_KEY);
    assertFalse(a.paid);
  }

  @Test public void allowTurningOffAnUnavailableCircle () throws Exception {
    AiAccount a = new AiAccount(current());
    a.enabled = true;
    assertNotNull(a.problem());
    a.add(CODEX);
    a.limits = false;
    assertNotNull(a.problem());
    a.outages = true;
    assertNull(a.problem());
    a.connected.remove(CODEX);
    assertNotNull(a.problem());
    a.enabled = false;
    assertFalse(a.circle().getBoolean("enabled"));
    a.enabled = true;
    a.order.remove(CLAUDE);
    assertNotNull(a.problem());
  }
}
