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
