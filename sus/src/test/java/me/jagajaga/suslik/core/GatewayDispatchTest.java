package me.jagajaga.suslik.core;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;

/** Live events that carry only an id: the app fetches the rest over HTTPS. */
public class GatewayDispatchTest {
  private static final class Recorder implements SusBackend.EventListener {
    final List<String> inbox = new ArrayList<>();
    @Override public void onChatUpdated (SusModel.ChatInfo chat) { }
    @Override public void onChatDeleted (long chatId) { }
    @Override public void onMessage (SusModel.MessageInfo message) { }
    @Override public void onTyping (long chatId, boolean active) { }
    @Override public void onConnectionState (boolean connected) { }
    @Override public void onLoggedOut () { }
    @Override public void onInbox (String id) { inbox.add(id); }
    final List<Boolean> bot = new ArrayList<>();
    @Override public void onBotStatus (boolean connected) { bot.add(connected); }
  }

  /** The bot's state: "hello" on connect and "status" on change; an event without it says nothing. */
  @Test
  public void botStatusEvents () throws Exception {
    Recorder r = new Recorder();
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"hello\",\"connected\":true}"), r);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"status\",\"connected\":false}"), r);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"status\"}"), r);
    assertEquals(List.of(true, false), r.bot);
    final int[] calls = {0};
    Runnable l = () -> calls[0]++;
    SusEngine.addBotStatusListener(l);
    try {
      SusEngine.setBotConnected(false);
      SusEngine.setBotConnected(false);
      assertEquals(false, SusEngine.botConnected());
      SusEngine.setBotConnected(true);
      assertEquals(2, calls[0]);
    } finally {
      SusEngine.removeBotStatusListener(l);
      SusEngine.setBotConnected(true);
    }
  }

  @Test
  public void inboxEventPassesTheId () throws Exception {
    Recorder r = new Recorder();
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"inbox\",\"item\":{\"id\":\"nAbc\"}}"), r);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"inbox\",\"item\":{}}"), r);
    GatewayBackend.dispatch(new JSONObject("{\"type\":\"inbox\"}"), r);
    assertEquals(List.of("nAbc"), r.inbox);
  }
}
