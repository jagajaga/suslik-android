/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Which keys are required is the server's to say (suslik#23: its AI provider's key, none on a subscription, plus what a
 * switched-on module needs; the bot, Google and WhatsApp never otherwise). The key list's "Required" section is exactly
 * the keys the server marks `required`, and no screen decides it for itself.
 */
public class SecretsRequiredKeysTest {
  @Before public void reset () {
    DemoSecrets.INSTANCE.reset();
  }

  @After public void restore () {
    DemoSecrets.INSTANCE.reset();
  }

  private static JSONObject demo () {
    SecretsClient.Result r = new SecretsClient(DemoSecrets.INSTANCE, "offline").get("/api/v1/secrets");
    assertTrue(r.ok());
    return r.json();
  }

  private static JSONObject secret (String key, Object required) {
    JSONObject s = new JSONObject().put("key", key).put("label", "").put("set", false);
    if (required != null) s.put("required", required);
    return s;
  }

  @Test public void theRequiredSectionIsExactlyTheServersMarks () {
    JSONObject o = new JSONObject().put("secrets", new JSONArray()
      .put(secret("OPENAI_API_KEY", false))
      .put(secret("ELEVENLABS_API_KEY", true))
      .put(secret("TELEGRAM_BOT_TOKEN", null))
      .put(secret("ANTHROPIC_API_KEY", true))
      .put(secret("WHATSAPP_DECRYPTION_KEY", false)));
    assertEquals("the marked ones, in the server's order; unmarked is optional", Arrays.asList("ELEVENLABS_API_KEY", "ANTHROPIC_API_KEY"), Secrets.requiredKeys(o));
    // The same catalog, other marks: the section follows them, whatever the keys are.
    for (int i = 0; i < o.getJSONArray("secrets").length(); i++) o.getJSONArray("secrets").getJSONObject(i).put("required", i == 0);
    assertEquals(Collections.singletonList("OPENAI_API_KEY"), Secrets.requiredKeys(o));
    assertEquals(Collections.emptyList(), Secrets.requiredKeys(new JSONObject()));
    assertEquals(Collections.emptyList(), Secrets.requiredKeys(null));
  }

  @Test public void theDemoIsAnAnthropicServerAndTheKeysOnlyDemoASubscription () {
    assertEquals("an Anthropic-key server: only its key", Collections.singletonList("ANTHROPIC_API_KEY"), Secrets.requiredKeys(demo()));
    DemoSecrets.INSTANCE.setOnlyKeys(true);
    assertEquals("a subscription: nothing required", Collections.emptyList(), Secrets.requiredKeys(demo()));
  }

  @Test public void noScreenDecidesRequiredForItself () throws IOException {
    // Every use of "required" in the Secrets and Connections pages reads the server's mark; none sets one or names a
    // key next to it (a list of "required" keys in the app would be the app deciding).
    Pattern use = Pattern.compile("\"required\"");
    Pattern read = Pattern.compile("optBoolean\\(\"required\"\\)");
    List<String> bad = new ArrayList<>();
    int reads = 0;
    for (String dir : new String[] {"secure", "connect"}) {
      try (Stream<Path> files = Files.list(Paths.get("../app/src/main/java/me/jagajaga/suslik").resolve(dir))) {
        for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".kt"))::iterator) {
          String[] lines = new String(Files.readAllBytes(p), StandardCharsets.UTF_8).split("\n");
          for (int i = 0; i < lines.length; i++) {
            Matcher m = use.matcher(lines[i]);
            while (m.find()) {
              String before = lines[i].substring(0, m.start());
              if (read.matcher(lines[i].substring(Math.max(0, m.start() - 11))).lookingAt()) reads++;
              // parts.add("required") is the word shown on the state line, not a mark.
              else if (!before.endsWith("parts.add(")) bad.add(p.getFileName() + ":" + (i + 1) + ": " + lines[i].trim());
            }
          }
        }
      }
    }
    assertEquals("\"required\" used other than as the server's mark", new ArrayList<String>(), bad);
    assertTrue("the pages read the mark (" + reads + ")", reads >= 3);
    String keys = new String(Files.readAllBytes(Paths.get("../app/src/main/java/me/jagajaga/suslik/secure/SusSecretKeys.kt")), StandardCharsets.UTF_8);
    assertTrue("the key list's section is Secrets.requiredKeys", keys.contains("Secrets.requiredKeys(o)"));
  }
}
