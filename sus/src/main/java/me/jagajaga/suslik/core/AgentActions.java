/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Actions are resolved in the same order as the gateway's item command. */
public final class AgentActions {
  private AgentActions () { }

  public static long askChatId (JSONObject agent) {
    // Draft creation reserves a chat, but the chat list receives its first message on Start.
    return "draft".equals(agent.optString("state")) ? 0 : agent.optLong("chatId", 0);
  }

  public static List<JSONObject> forItem (JSONObject agent, JSONObject item) {
    Map<String, JSONObject> actions = new LinkedHashMap<>();
    for (JSONObject owner : new JSONObject[]{agent, item}) {
      JSONArray entries = owner.optJSONArray("actions");
      if (entries == null) continue;
      for (int i = 0; i < entries.length(); i++) {
        JSONObject action = entries.optJSONObject(i);
        if (action == null) continue;
        String id = action.optString("id", "");
        if (!id.isEmpty() && !actions.containsKey(id)) actions.put(id, action);
      }
    }
    return new ArrayList<>(actions.values());
  }

  public static boolean changesStatus (JSONObject payload) {
    return !payload.optString("setStatus", "").isEmpty();
  }
}
