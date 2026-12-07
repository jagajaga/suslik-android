package me.jagajaga.suslik.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.sun.net.httpserver.HttpServer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Settings → Secrets (suslik-gateway docs/API.md "Secrets"): the exact text the phone signs, the errors the screens
 * branch on, the apply they follow, the checks as he types, what he typed being gone after sending, the HTTP line,
 * and the demo server that plays the gateway and the host.
 */
public class SecretsTest {
  // ---- the golden vector
  //
  // A key made only for this test (it signs nothing anywhere else). The signatures below were made by node's crypto
  // over these exact payload texts and checked with the deployed gateway's own verifier, suslik-gateway src/secrets.js
  // verifySignature + keyId at e9910c8 (PR #51): both true, keyId 8c6f8c389eb08d68 (S2 re-made with openssl over the
  // current P2 after its sample name, address and monthly limit changed; same key, same check). A payload this phone builds from
  // the same inputs must be the same bytes, or the gateway and the host would check a different text.
  static final String TEST_PKCS8 = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgghB6oX6uCmCHOsvXKlyTGZbBu29rhyzqqPzbvfPvbJWhRANCAAQSPYFcpAGOaS5Q0liNQb5ziFkpd2JgrbcXW4tBtkro+dCPcv0ycECoP5cGc7NmbG3LDHYQsFxaOwZJfhoUZCpm";
  static final String TEST_SPKI = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEEj2BXKQBjmkuUNJYjUG+c4hZKXdiYK23F1uLQbZK6PnQj3L9MnBAqD+XBnOzZmxtywx2ELBcWjsGSX4aFGQqZg==";
  static final String P1 = "{\"id\":\"3f9c2a7be1d04c55a8e1\",\"op\":\"secret.set\",\"args\":{\"key\":\"TEST_DUMMY_KEY\",\"value\":\"not-a-real-value-1234\"},\"ts\":1763553600000,\"nonce\":\"q8Zr1xV0bP3mK7tYw2Lc9A\",\"device\":42}";
  static final String S1 = "MEUCIQCLZVlCtaii0TCK+7XqxYF+3uaZs4ArYfE2bvc6Y+FnjgIgOpjwJaV3eJAVbj9SdPeXy4Mm4rwdzKB1HamGiNzxdOY=";
  static final String P2 = "{\"id\":\"0123456789abcdef0123\",\"op\":\"pay.save\",\"args\":{\"card\":{\"address\":{\"city\":\"Paris\",\"line1\":\"12 Rue Exemple\"},\"exp\":\"11/31\",\"name\":\"Адриан \\\"А\\\" \\\\ /\\u2028\"},\"enabled\":true,\"monthly\":\"400\",\"per_payment\":null},\"ts\":1763553600001,\"nonce\":\"n0nce_n0nce-n0nce_9\",\"device\":7}";
  static final String S2 = "MEYCIQC6++i4mkRTsE8UVVYU20YNlcm5l8C7fllnmLbj1BZXtgIhANCd6vjbniKF17VfvS/ggWN17QKy8NH0A3FpVQb1OaYE";

  static PrivateKey testPrivate () throws Exception {
    return KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(TEST_PKCS8)));
  }

  static PublicKey testPublic () throws Exception {
    return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(TEST_SPKI)));
  }

  static boolean verify (PublicKey key, String text, String sigB64) throws Exception {
    Signature s = Signature.getInstance("SHA256withECDSA");
    s.initVerify(key);
    s.update(text.getBytes(StandardCharsets.UTF_8));
    return s.verify(Base64.getDecoder().decode(sigB64));
  }

  static String sign (PrivateKey key, String text) throws Exception {
    Signature s = Signature.getInstance("SHA256withECDSA");
    s.initSign(key);
    s.update(text.getBytes(StandardCharsets.UTF_8));
    return Base64.getEncoder().encodeToString(s.sign());
  }

  @Test public void thePayloadIsTheGoldenText () throws Exception {
    String p1 = Secrets.payload("3f9c2a7be1d04c55a8e1", "secret.set",
      new JSONObject().put("value", "not-a-real-value-1234").put("key", "TEST_DUMMY_KEY"), 1763553600000L, "q8Zr1xV0bP3mK7tYw2Lc9A", 42);
    assertEquals(P1, p1);
    // Nested objects with their keys in any order, a null, a boolean, Cyrillic, quotes, a backslash, "/" and U+2028.
    JSONObject card = new JSONObject().put("name", "Адриан \"А\" \\ /\u2028").put("exp", "11/31")
      .put("address", new JSONObject().put("line1", "12 Rue Exemple").put("city", "Paris"));
    String p2 = Secrets.payload("0123456789abcdef0123", "pay.save",
      new JSONObject().put("per_payment", JSONObject.NULL).put("monthly", "400").put("enabled", true).put("card", card), 1763553600001L, "n0nce_n0nce-n0nce_9", 7);
    assertEquals(P2, p2);
    assertEquals("the signed text parses back to what was meant", "Адриан \"А\" \\ /\u2028",
      new JSONObject(p2).getJSONObject("args").getJSONObject("card").getString("name"));
  }

  @Test public void theGatewaysSignaturesCheckHereAndOursCheckTheSameWay () throws Exception {
    assertTrue(verify(testPublic(), P1, S1));
    assertTrue(verify(testPublic(), P2, S2));
    assertFalse("one byte changed", verify(testPublic(), P1.replace("1234", "1235"), S1));
    String ours = sign(testPrivate(), P1);                       // what the keystore does: SHA256withECDSA, DER
    assertTrue(verify(testPublic(), P1, ours));
    assertEquals(0x30, Base64.getDecoder().decode(ours)[0]);     // DER SEQUENCE, as the gateway's dsaEncoding 'der'
    assertEquals("8c6f8c389eb08d68", Secrets.keyId(TEST_SPKI));  // = gateway keyId = host fingerprint
    assertEquals(TEST_SPKI, Base64.getEncoder().encodeToString(testPublic().getEncoded())); // publicKey.encoded is the SPKI
  }

  @Test public void theBodyCarriesThePayloadTextItself () throws Exception {
    JSONObject b = new JSONObject(Secrets.body(P2, TEST_SPKI, S2));
    assertEquals(P2, b.getString("payload"));
    assertEquals(TEST_SPKI, b.getString("key"));
    assertEquals(S2, b.getString("sig"));
    assertFalse(new JSONObject(Secrets.body(P1, TEST_SPKI, null)).has("sig"));
  }

  @Test public void idsAndNoncesAreWhatTheGatewayTakes () {
    SecureRandom r = new SecureRandom();
    for (int i = 0; i < 50; i++) {
      assertTrue(Secrets.newId(r).matches("^[a-f0-9]{16,32}$"));
      assertTrue(Secrets.newNonce(r).matches("^[A-Za-z0-9_-]{16,64}$"));
    }
    assertFalse(Secrets.newNonce(r).equals(Secrets.newNonce(r)));
    // The host's fingerprint of a key (selfadmin/appops.py): hashlib.sha256(bytes(range(91))).hexdigest()[:16]
    byte[] range = new byte[91];
    for (int i = 0; i < range.length; i++) range[i] = (byte) i;
    assertEquals("58d29459b2130a2e", Secrets.keyId(range));
  }

  @Test public void exactlyTheThreeThatTakePowerAwayAreUnsigned () {
    assertEquals(25, Secrets.OPS.size());
    List<String> unsigned = new ArrayList<>();
    for (String op : Secrets.OPS) if (!Secrets.needsSignature(op)) unsigned.add(op);
    assertEquals(Arrays.asList("pay.off", "approval.deny", "selfadmin.lock"), unsigned);   // = overview stepUp.unsigned
    assertTrue(Secrets.carriesTyped("secret.set", new JSONObject()));
    assertTrue(Secrets.carriesTyped("card.save", new JSONObject()));
    assertFalse(Secrets.carriesTyped("pay.save", new JSONObject()));
    assertFalse(Secrets.carriesTyped("secret.clear", new JSONObject()));
    assertTrue("a connector's token typed on the approval sheet", Secrets.carriesTyped("connector.approve", Secrets.approveArgs("p1", "d1", "abc")));
    assertFalse("a keyless connector's approval carries nothing typed", Secrets.carriesTyped("connector.approve", Secrets.approveArgs("p1", "d1", null)));
    for (String op : new String[] {"connector.approve", "connector.on", "connector.delete", "addon.rollback"}) assertTrue(op + " is signed", Secrets.needsSignature(op));
  }

  @Test public void aConnectorsTokenTravelsBesideTheSignedPayloadWithOnlyItsHashInside () throws Exception {
    // sha256("abc"): the contract's lowercase hex of the token's UTF-8 bytes
    assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Secrets.sha256Hex("abc"));
    JSONObject args = Secrets.approveArgs("p1", "d1", "abc");
    assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", args.getString("secretHash"));
    assertFalse("the token is not an arg", args.has("secret"));
    String payload = Secrets.payload("0123456789abcdef0123", "connector.approve", args, 1L, "nonce-nonce-nonce-1", 3);
    assertFalse("the token is not in what is signed", payload.contains("\"abc\""));
    JSONObject body = new JSONObject(Secrets.body(payload, "KEY", "SIG", "abc"));
    assertEquals("abc", body.getString("secret"));
    assertEquals(payload, body.getString("payload"));
    String keyless = Secrets.payload("0123456789abcdef0123", "connector.approve", Secrets.approveArgs("p1", "d1", null), 1L, "nonce-nonce-nonce-1", 3);
    assertFalse("without a token neither field is sent", Secrets.body(keyless, "KEY", "SIG", null).contains("secret") || keyless.contains("secret"));
    assertFalse(Secrets.approveArgs("p1", "d1", "").has("secretHash"));
    assertFalse(Secrets.approveArgs("p1", "d1", null).has("secretHash"));
  }

  @Test public void staleAndLostApprovalsSayToSignAgain () throws Exception {
    Secrets.Problem stale = Secrets.problem(409, "{\"error\":\"The proposal changed since you read it\",\"code\":\"stale\"}", null, "");
    assertEquals(Secrets.Action.STALE, stale.action);
    for (String code : new String[] {"stale", "mismatch", "lost"}) {
      Secrets.Change c = Secrets.change(new JSONObject("{\"id\":\"x\",\"state\":\"done\",\"ok\":false,\"code\":\"" + code + "\",\"message\":\"m\"}"));
      assertTrue(code, c.mustSignAgain());
      assertFalse(c.ok());
      assertEquals(code, c.code);
    }
    assertFalse("a connector's own refusal is shown, not re-signed", Secrets.change(new JSONObject("{\"id\":\"x\",\"state\":\"done\",\"ok\":false,\"code\":\"bad_value\",\"message\":\"m\"}")).mustSignAgain());
    assertFalse(Secrets.change(new JSONObject("{\"id\":\"x\",\"state\":\"done\",\"ok\":true,\"message\":\"m\"}")).mustSignAgain());
  }

  @Test public void enrolledMeansTheOverviewListsThisKey () throws Exception {
    JSONObject o = new JSONObject().put("devices", new JSONArray().put(new JSONObject().put("id", "8c6f8c389eb08d68")));
    assertTrue(Secrets.enrolled(o, TEST_SPKI));
    assertFalse(Secrets.enrolled(new JSONObject().put("devices", new JSONArray()), TEST_SPKI));
    assertFalse(Secrets.enrolled(o, null));
  }

  // ---- errors: the server's own sentence, and what to do

  private static String err (String code, String message) throws Exception {
    return new JSONObject().put("error", message).put("code", code).toString();
  }

  @Test public void everyErrorCodeLeadsSomewhere () throws Exception {
    Object[][] cases = {
      {400, "bad_request", Secrets.Action.SHOW}, {400, "unknown_op", Secrets.Action.SHOW},
      {400, "step_up_expired", Secrets.Action.CONFIRM_AGAIN}, {401, "step_up_required", Secrets.Action.CONFIRM_AGAIN},
      {401, "step_up_invalid", Secrets.Action.CONFIRM_AGAIN}, {401, "device_not_enrolled", Secrets.Action.ENROLL},
      {403, "owner_only", Secrets.Action.HIDE}, {403, "wrong_device", Secrets.Action.SHOW},
      {409, "replayed", Secrets.Action.CONFIRM_AGAIN}, {429, "rate_limited", Secrets.Action.WAIT},
      {501, "not_enabled", Secrets.Action.HIDE}, {502, "panel_error", Secrets.Action.LATER}, {503, "panel_unreachable", Secrets.Action.LATER},
    };
    for (Object[] c : cases) {
      Secrets.Problem p = Secrets.problem((Integer) c[0], err((String) c[1], "Sentence for " + c[1]), null, "fallback");
      assertEquals((String) c[1], c[2], p.action);
      assertEquals((String) c[1], "Sentence for " + c[1], p.message);              // shown as the server wrote it
      assertEquals(c[1], p.code);
    }
  }

  @Test public void aStepUp401IsNotASignOutButAPlain401Is () throws Exception {
    assertEquals(Secrets.Action.CONFIRM_AGAIN, Secrets.problem(401, err("step_up_required", "x"), null, "").action);
    assertEquals(Secrets.Action.SIGN_IN, Secrets.problem(401, "{\"error\":\"Not signed in\"}", null, "").action);
  }

  @Test public void rateLimitsSayHowLong () throws Exception {
    String body = new JSONObject().put("error", "Too many changes; try again later").put("code", "rate_limited").put("retryAfterSec", 42).toString();
    assertEquals(42, Secrets.problem(429, body, "42", "").retryAfterSec);
    assertEquals(17, Secrets.problem(429, err("rate_limited", "x"), "17", "").retryAfterSec);   // header only
    assertEquals(Secrets.Action.WAIT, Secrets.problem(429, "<html>", "5", "").action);
  }

  @Test public void noAnswerAtAllIsTryLaterWithOurWords () {
    Secrets.Problem p = Secrets.problem(0, null, null, "No connection to your server");
    assertEquals(Secrets.Action.LATER, p.action);
    assertEquals("No connection to your server", p.message);
    assertEquals(Secrets.Action.LATER, Secrets.problem(502, "<html>bad gateway</html>", null, "HTTP 502").action);
    assertEquals("HTTP 502", Secrets.problem(502, "<html>bad gateway</html>", null, "HTTP 502").message);
  }

  // ---- the apply

  @Test public void aChangeMovesFromStagedToAppliedOrFailed () throws Exception {
    assertEquals(Secrets.Phase.WAITING, Secrets.change(new JSONObject("{\"id\":\"a\",\"state\":\"waiting\"}")).phase);
    Secrets.Change refused = Secrets.change(new JSONObject("{\"id\":\"a\",\"state\":\"done\",\"ok\":false,\"message\":\"not set up: wrong code\"}"));
    assertEquals(Secrets.Phase.REFUSED, refused.phase);
    assertEquals("not set up: wrong code", refused.message);
    assertTrue(refused.settled());
    assertFalse(refused.ok());
    assertEquals(Secrets.Phase.DONE, Secrets.change(new JSONObject("{\"id\":\"a\",\"state\":\"done\",\"ok\":true,\"message\":\"Saved.\"}")).phase);
    String staged = "{\"id\":\"a\",\"state\":\"done\",\"ok\":true,\"message\":\"Saved.\",\"apply\":{\"state\":\"%s\",\"keys\":[\"OPENAI_API_KEY\"],\"message\":\"m\"}}";
    Secrets.Change s = Secrets.change(new JSONObject(String.format(staged, "staged")));
    assertEquals(Secrets.Phase.STAGED, s.phase);
    assertFalse("ok: true for a secret is only staged: keep following", s.settled());
    assertEquals(Arrays.asList("OPENAI_API_KEY"), s.keys);
    assertFalse(Secrets.change(new JSONObject(String.format(staged, "applying"))).settled());
    assertEquals(Secrets.Phase.APPLIED, Secrets.change(new JSONObject(String.format(staged, "applied"))).phase);
    assertTrue(Secrets.change(new JSONObject(String.format(staged, "applied"))).settled());
    Secrets.Change failed = Secrets.change(new JSONObject(String.format(staged, "failed")));
    assertEquals(Secrets.Phase.FAILED, failed.phase);
    assertTrue(failed.settled());
    assertFalse(failed.ok());
    assertEquals("m", failed.applyMessage);
  }

  @Test public void followingPollsEverySecondThenEveryTwoForThreeMinutes () {
    assertEquals(1000, Secrets.nextPollMs(0));
    assertEquals(1000, Secrets.nextPollMs(29_999));
    assertEquals(2000, Secrets.nextPollMs(30_000));
    assertEquals(2000, Secrets.nextPollMs(179_999));
    // past the close follow it goes on slowly until an outcome, for up to half an hour
    assertEquals(15_000, Secrets.nextPollMs(180_000));
    assertEquals(-1, Secrets.nextPollMs(30 * 60_000));
  }

  // ---- what he types

  @Test public void valuesTheHostWouldRefuseAreCaughtAsHeTypes () {
    assertNull(Secrets.valueProblem("OPENAI_API_KEY", "sk-abc", ""));
    assertEquals("empty", Secrets.valueProblem("OPENAI_API_KEY", "", ""));
    assertEquals("control", Secrets.valueProblem("OPENAI_API_KEY", "sk-a\nb", ""));
    assertEquals("control", Secrets.valueProblem("OPENAI_API_KEY", "sk-a\u2028b", ""));
    char[] big = new char[8193];
    Arrays.fill(big, 'a');
    assertEquals("too_long", Secrets.valueProblem("OPENAI_API_KEY", new String(big), ""));
    assertNull(Secrets.valueProblem("OPENAI_API_KEY", new String(big, 0, 8192), ""));
    assertEquals("format", Secrets.valueProblem("ANTHROPIC_API_KEY", "sk-proj-1", "^sk-ant-"));
    assertNull(Secrets.valueProblem("ANTHROPIC_API_KEY", "sk-ant-1", "^sk-ant-"));
    assertNull("a pattern Java cannot read is left to the host", Secrets.valueProblem("X", "v", "(?P<n>x)"));
  }

  @Test public void slackAndGoogleMixUpsNameTheRightField () {
    String user = "xoxp-1234567890-1234567890-abcdefABCDEF";
    assertNull(Secrets.valueProblem("SLACK_USER_TOKEN_WORK", user, ""));      // a new workspace: the built-in pattern
    assertEquals("slack_app_token", Secrets.valueProblem("SLACK_USER_TOKEN_WORK", "xapp-1-A0-1-abc", ""));
    assertEquals("slack_bot_token", Secrets.valueProblem("SLACK_USER_TOKEN_WORK", "xoxb-1-2-abc", ""));
    assertEquals("slack_cut_token", Secrets.valueProblem("SLACK_USER_TOKEN_WORK", "xoxp-12345", ""));
    assertEquals("slack_token_elsewhere", Secrets.valueProblem("SLACK_CLIENT_ID_WORK", user, ""));
    assertEquals("slack_token_elsewhere", Secrets.valueProblem("OPENAI_API_KEY", user, ""));
    assertNull(Secrets.valueProblem("SLACK_CLIENT_ID_WORK", "1234567890.1234567890", ""));
    assertEquals("format", Secrets.valueProblem("SLACK_CLIENT_ID_WORK", "12345", ""));
    assertNull(Secrets.valueProblem("SLACK_CLIENT_SECRET_WORK", "0123456789abcdef0123456789abcdef", ""));
    assertEquals("format", Secrets.valueProblem("SLACK_CLIENT_SECRET_WORK", "0123456789ABCDEF0123456789ABCDEF", ""));
    assertEquals("google_client_id", Secrets.valueProblem("GOOGLE_OAUTH_CLIENT_SECRET", "123-abc.apps.googleusercontent.com", ""));
    assertEquals("google_token", Secrets.valueProblem("GOOGLE_OAUTH_CLIENT_SECRET", "ya29.a0Af", ""));
    assertEquals("format", Secrets.valueProblem("GOOGLE_OAUTH_CLIENT_ID", "GOCSPX-abc", ""));
  }

  @Test public void nicknamesAndLinks () {
    assertEquals("my_work", Secrets.label(" My-Work "));
    assertTrue(Secrets.labelOk("personal", "^[a-z][a-z0-9_]{0,15}$"));
    assertFalse(Secrets.labelOk("1work", "^[a-z][a-z0-9_]{0,15}$"));
    assertFalse(Secrets.labelOk("a234567890123456x", ""));
    assertEquals("https://suslik.example.com/secure/secrets/?oauth=start&label=work",
      Secrets.connectUrl("https://suslik.example.com/secure/secrets/?oauth=start&label={label}", "work"));
    assertNull(Secrets.connectUrl(null, "work"));
    assertArrayEquals(new String[] {"SLACK_USER_TOKEN_WORK", "SLACK_CLIENT_ID_WORK", "SLACK_CLIENT_SECRET_WORK"}, Secrets.slackKeys("work"));
    assertTrue(Secrets.openable("https://suslik.example.com/secure/secrets/?oauth=start&label=work"));
    for (String bad : new String[] {"http://suslik.example.com/secure/secrets/?oauth=start", "http://x", "intent://x#Intent;end", "javascript:alert(1)", "file:///sdcard", "https://", null}) {
      assertFalse(String.valueOf(bad), Secrets.openable(bad));
    }
  }

  // ---- what he typed is gone once sent

  @Test public void takingTheValueBlanksTheFieldsAndKeepsNothing () {
    SecretDraft d = new SecretDraft();
    d.put("value", "sk-live-SECRET-1234");
    d.put("other", "kept");
    assertEquals("sk-live-SECRET-1234", d.peek("value"));
    List<String> wiped = new ArrayList<>();
    AtomicReference<String> seenWhileWiping = new AtomicReference<>();
    Map<String, String> sent = d.take(f -> { wiped.add(f); seenWhileWiping.set(d.peek(f)); }, "value", "missing");
    assertEquals("sk-live-SECRET-1234", sent.get("value"));
    assertEquals("", sent.get("missing"));
    assertEquals(Arrays.asList("value", "missing"), wiped);              // every taken field blanked on screen
    assertEquals("", seenWhileWiping.get());                             // already gone from here when the screen is wiped
    assertFalse(d.has("value"));
    assertEquals("", d.peek("value"));
    assertTrue(d.has("other"));
    assertFalse(d.toString().contains("SECRET"));
    assertFalse(d.toString().contains("kept"));
    List<String> cleared = new ArrayList<>();
    d.clear(cleared::add);
    assertTrue(d.isEmpty());
    assertEquals(Arrays.asList("other"), cleared);
  }

  @Test public void anEmptyFieldForgetsWhatWasTyped () {
    SecretDraft d = new SecretDraft();
    d.put("value", "abc");
    d.put("value", "");
    assertFalse(d.has("value"));
    assertTrue(d.isEmpty());
  }

  // ---- over HTTP

  private HttpServer server;
  private final AtomicReference<String> lastAuth = new AtomicReference<>();
  private final AtomicReference<String> lastBody = new AtomicReference<>();

  @Before public void fresh () {
    DemoSecrets.INSTANCE.reset();
    DemoSecrets.clock = System::currentTimeMillis;
    DemoSecrets.shot = null;
  }

  @After public void stop () {
    if (server != null) server.stop(0);
    DemoSecrets.clock = System::currentTimeMillis;
  }

  private String startServer () throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", ex -> {
      lastAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
      lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      String p = ex.getRequestURI().getPath();
      byte[] out;
      int status = 200;
      String type = "application/json";
      switch (p) {
        case "/api/v1/secrets/changes":
          status = 401; out = "{\"error\":\"Confirm on this device first (fingerprint, face or passcode)\",\"code\":\"step_up_required\"}".getBytes(StandardCharsets.UTF_8); break;
        case "/api/v1/secrets/payments":
          status = 429; ex.getResponseHeaders().add("Retry-After", "31");
          out = "{\"error\":\"Too many changes; try again later\",\"code\":\"rate_limited\"}".getBytes(StandardCharsets.UTF_8); break;
        case "/api/v1/secrets/selfadmin/aaaaaaaaaaaaaaaa/diff":
          type = "text/plain; charset=utf-8"; out = "--- a\n+++ b\n".getBytes(StandardCharsets.UTF_8); break;
        case "/api/v1/secrets/selfadmin/aaaaaaaaaaaaaaaa/shot":
          type = "image/png"; out = new byte[] {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2}; break;
        default:
          out = "{\"thisDevice\":{\"id\":42,\"name\":\"Pixel\"}}".getBytes(StandardCharsets.UTF_8);
      }
      ex.getResponseHeaders().add("Content-Type", type);
      ex.sendResponseHeaders(status, out.length);
      try (OutputStream o = ex.getResponseBody()) { o.write(out); }
    });
    server.start();
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  @Test public void overHttpTheCodeTheTextAndThePictureComeThrough () throws Exception {
    SecretsClient c = new SecretsClient(SecretsClient.http(startServer() + "/", "tok-123"), "offline");
    SecretsClient.Result o = c.get("/api/v1/secrets");
    assertTrue(o.ok());
    assertEquals(42, o.json().getJSONObject("thisDevice").getLong("id"));
    assertEquals("Bearer tok-123", lastAuth.get());
    SecretsClient.Result step = c.post("/api/v1/secrets/changes", Secrets.body(P1, TEST_SPKI, null));
    assertFalse(step.ok());
    assertEquals("step_up_required", step.problem.code);
    assertEquals(Secrets.Action.CONFIRM_AGAIN, step.problem.action);
    assertEquals(P1, new JSONObject(lastBody.get()).getString("payload"));       // the signed text, byte for byte
    SecretsClient.Result limited = c.get("/api/v1/secrets/payments");
    assertEquals(Secrets.Action.WAIT, limited.problem.action);
    assertEquals(31, limited.problem.retryAfterSec);
    assertEquals("--- a\n+++ b\n", c.get("/api/v1/secrets/selfadmin/aaaaaaaaaaaaaaaa/diff").reply.text());
    SecretsClient.Result shot = c.get("/api/v1/secrets/selfadmin/aaaaaaaaaaaaaaaa/shot");
    assertEquals("image/png", shot.reply.type);
    assertEquals(10, shot.reply.bytes.length);
  }

  @Test public void noServerIsTryLater () throws Exception {
    String base = startServer();
    server.stop(0);
    server = null;
    SecretsClient.Result r = new SecretsClient(SecretsClient.http(base, "t"), "No connection").get("/api/v1/secrets");
    assertEquals(Secrets.Action.LATER, r.problem.action);
    assertEquals("No connection", r.problem.message);
  }

  // ---- the demo server: the gateway's checks and the host's apply

  private KeyPair phone;

  private JSONObject call (String method, String path, String body) throws Exception {
    SecretsClient.Result r = new SecretsClient(DemoSecrets.INSTANCE, "offline").call(method, path, body);
    if (!r.ok()) return new JSONObject().put("problem", r.problem.code).put("status", r.problem.status);
    return r.json();
  }

  private JSONObject change (String op, JSONObject args, boolean signed, long device, long ts, String nonce) throws Exception {
    if (phone == null) {
      KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
      g.initialize(new ECGenParameterSpec("secp256r1"));
      phone = g.generateKeyPair();
    }
    String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());
    String p = Secrets.payload(Secrets.newId(new SecureRandom()), op, args, ts, nonce, device);
    return call("POST", "/api/v1/secrets/changes", Secrets.body(p, key, signed ? sign(phone.getPrivate(), p) : null));
  }

  private JSONObject change (String op, JSONObject args, boolean signed) throws Exception {
    return change(op, args, signed, DemoSecrets.DEVICE, DemoSecrets.clock.getAsLong(), Secrets.newNonce(new SecureRandom()));
  }

  /** connector.approve signed here, [secret] beside the payload (null: none). */
  private JSONObject approve (JSONObject args, String secret) throws Exception {
    String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());
    String p = Secrets.payload(Secrets.newId(new SecureRandom()), "connector.approve", args, DemoSecrets.clock.getAsLong(), Secrets.newNonce(new SecureRandom()), DemoSecrets.DEVICE);
    return call("POST", "/api/v1/secrets/changes", Secrets.body(p, key, sign(phone.getPrivate(), p), secret));
  }

  private static long t = 1_800_000_000_000L;

  @Test public void theDemoTakesAConnectorsTokenOnlyBesideTheSignedPayloadAndOnlyWithItsHash () throws Exception {
    DemoSecrets.clock = () -> t;
    DemoConnect.INSTANCE.reset();
    try {
      change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE), true);
      String digest = DemoConnect.digest(DemoConnect.WITHINGS_DEFINITION);
      // no token, or a token that is not the hashed one, or a hash with none, or the token inside the payload: 400 bad_secret
      assertEquals("bad_secret", approve(Secrets.approveArgs("withings", digest, null).put("secretHash", Secrets.sha256Hex("tok")), null).getString("problem"));
      assertEquals("bad_secret", approve(Secrets.approveArgs("withings", digest, "tok"), "another").getString("problem"));
      assertEquals("bad_secret", approve(Secrets.approveArgs("withings", digest, null), "tok").getString("problem"));
      assertEquals("bad_secret", approve(Secrets.approveArgs("withings", digest, "tok").put("secret", "tok"), "tok").getString("problem"));
      // a token on any other op is refused
      String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());
      String other = Secrets.payload(Secrets.newId(new SecureRandom()), "secret.clear", new JSONObject().put("key", "TEST_DUMMY_KEY"), t, Secrets.newNonce(new SecureRandom()), DemoSecrets.DEVICE);
      assertEquals("bad_request", call("POST", "/api/v1/secrets/changes", Secrets.body(other, key, sign(phone.getPrivate(), other), "tok")).getString("problem"));
      // another digest: 409 stale, nothing activated
      JSONObject stale = approve(Secrets.approveArgs("withings", "0000", "tok"), "tok");
      assertEquals("stale", stale.getString("problem"));
      assertEquals(409, stale.getInt("status"));
      // the right one: done
      JSONObject ok = approve(Secrets.approveArgs("withings", digest, "tok-abcdefghij"), "tok-abcdefghij");
      assertTrue(ok.toString(), ok.getBoolean("ok"));
      assertTrue(ok.getString("message").contains("Withings is on"));
    } finally {
      DemoConnect.INSTANCE.reset();
    }
  }

  /** backup.destination signed here, [secret] beside the payload (null: none). */
  private JSONObject destination (JSONObject args, String secret) throws Exception {
    String key = Base64.getEncoder().encodeToString(phone.getPublic().getEncoded());
    String p = Secrets.payload(Secrets.newId(new SecureRandom()), BackupDestination.OP, args, DemoSecrets.clock.getAsLong(), Secrets.newNonce(new SecureRandom()), DemoSecrets.DEVICE);
    return call("POST", "/api/v1/secrets/changes", Secrets.body(p, key, sign(phone.getPrivate(), p), secret));
  }

  @Test public void theDemoTakesWhereBackupsGoWithTheSecretKeyOnlyBesideThePayload () throws Exception {
    DemoSecrets.clock = () -> t;
    DemoBackups.INSTANCE.setVariant("not-set-up");
    try {
      change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE), true);
      String secret = "invented-secret-0001";
      JSONObject good = BackupDestination.args("https://nbg1.your-objectstorage.com/", "", "AKinvented0001", secret);
      // no secret, another secret, the secret inside the payload: refused before anything is checked
      assertEquals("bad_secret", destination(good, null).getString("problem"));
      assertEquals("bad_secret", destination(good, "invented-secret-0002").getString("problem"));
      assertEquals("bad_secret", destination(new JSONObject(good.toString()).put("secret", secret), secret).getString("problem"));
      // the storage refuses the access key "wrong": ok false, its code and sentence; nothing changed
      JSONObject wrong = destination(BackupDestination.args("s3.storage.example", "box", "wrong", secret), secret);
      assertFalse(wrong.toString(), wrong.getBoolean("ok"));
      assertEquals("refused", wrong.getString("code"));
      assertTrue(wrong.getString("message").length() > 0);
      assertFalse(Extensions.BackupSummary.of(DemoBackups.INSTANCE.summary()).destination != null);
      // a field the app would not send: the server's codes
      JSONObject badBucket = destination(new JSONObject(good.toString()).put("bucket", "Bad_Bucket"), secret);
      assertEquals("bad_bucket", badBucket.getString("code"));
      JSONObject badEndpoint = destination(new JSONObject(good.toString()).put("endpoint", "http://x.example"), secret);
      assertEquals("bad_endpoint", badEndpoint.getString("code"));
      // well formed: taken, said in the server's words, and the page then shows it and a backup running
      JSONObject ok = destination(good, secret);
      assertTrue(ok.toString(), ok.getBoolean("ok"));
      assertEquals("Backups now go to Hetzner Object Storage, bucket " + DemoBackups.DEMO_BUCKET + ". The first backup there has started.", ok.getString("message"));
      Extensions.BackupSummary b = Extensions.BackupSummary.of(DemoBackups.INSTANCE.summary());
      assertEquals("nbg1.your-objectstorage.com", b.destination.host);
      assertEquals("hetzner", b.destination.provider);
      assertTrue("the first backup there runs", b.runningSince >= 0);
      assertEquals("one at a time", "running", destination(good, secret).getString("code"));
    } finally {
      DemoBackups.INSTANCE.reset();
    }
  }

  @Test public void theDemoChecksWhatTheGatewayChecks () throws Exception {
    DemoSecrets.clock = () -> t;
    JSONObject args = new JSONObject().put("key", "TEST_DUMMY_KEY").put("value", "demo-value-WXYZ");
    assertEquals("step_up_required", change("secret.set", args, false).getString("problem"));
    assertEquals("device_not_enrolled", change("secret.set", args, true).getString("problem"));
    assertFalse(change("device.enroll", new JSONObject().put("code", "000000").put("name", "Pixel"), true).getBoolean("ok"));
    assertEquals("bad_request", change("device.enroll", new JSONObject().put("code", "12345"), true).getString("problem"));
    JSONObject enrolled = change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE).put("name", "Pixel"), true);
    assertTrue(enrolled.getBoolean("ok"));
    assertEquals("This phone is set up.", enrolled.getString("message"));
    assertTrue(Secrets.enrolled(call("GET", "/api/v1/secrets", null), Base64.getEncoder().encodeToString(phone.getPublic().getEncoded())));
    assertEquals("wrong_device", change("secret.set", args, true, 7, t, Secrets.newNonce(new SecureRandom())).getString("problem"));
    assertEquals("step_up_expired", change("secret.set", args, true, DemoSecrets.DEVICE, t - 301_000, Secrets.newNonce(new SecureRandom())).getString("problem"));
    assertTrue(change("pay.off", new JSONObject(), true, DemoSecrets.DEVICE, t, "same-nonce-0123456").getBoolean("ok"));
    assertEquals("replayed", change("pay.off", new JSONObject(), true, DemoSecrets.DEVICE, t, "same-nonce-0123456").getString("problem"));
  }

  @Test public void theDemoPlaysTheApplyAndNeverKeepsTheValue () throws Exception {
    DemoSecrets.clock = () -> t;
    change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE), true);
    JSONObject r = change("secret.set", new JSONObject().put("key", "TEST_DUMMY_KEY").put("value", "demo-value-WXYZ"), true);
    Secrets.Change c = Secrets.change(r);
    assertEquals(Secrets.Phase.STAGED, c.phase);
    assertEquals("Saved (the assistant is not restarted).", c.message);
    t += 1200;
    assertEquals(Secrets.Phase.APPLYING, Secrets.change(call("GET", "/api/v1/secrets/changes/" + c.id, null)).phase);
    t += 1500;
    assertEquals(Secrets.Phase.APPLIED, Secrets.change(call("GET", "/api/v1/secrets/changes/" + c.id, null)).phase);
    JSONObject o = call("GET", "/api/v1/secrets", null);
    JSONObject s = Secrets.secret(o, "TEST_DUMMY_KEY");
    assertTrue(s.getBoolean("set"));
    assertEquals("WXYZ", s.getString("last4"));
    assertEquals("applied", o.getJSONObject("apply").getString("state"));
    for (String path : new String[] {"/api/v1/secrets", "/api/v1/secrets/payments", "/api/v1/secrets/selfadmin", "/api/v1/secrets/changes/" + c.id}) {
      assertFalse(path, call("GET", path, null).toString().contains("demo-value"));
    }
    // A value the host would refuse comes back refused, with the host's sentence.
    Secrets.Change bad = Secrets.change(change("secret.set", new JSONObject().put("key", "SLACK_USER_TOKEN_LAKESIDE").put("value", "xapp-1-A0"), true));
    assertEquals(Secrets.Phase.REFUSED, bad.phase);
  }

  @Test public void theDemoApprovalsLockAndPayments () throws Exception {
    DemoSecrets.clock = () -> t;
    change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE), true);
    JSONArray pending = call("GET", "/api/v1/secrets/selfadmin", null).getJSONArray("pending");
    assertEquals(4, pending.length());
    JSONObject code = pending.getJSONObject(0), pay = pending.getJSONObject(1), restart = pending.getJSONObject(2);
    SecretsClient demo = new SecretsClient(DemoSecrets.INSTANCE, "");
    assertTrue(demo.get(code.getString("diffUrl")).reply.text().contains("+Answer in the language of his last message:"));
    assertFalse("no screenshot yet", demo.get(pay.getString("shotUrl")).ok());
    DemoSecrets.shot = new byte[] {1, 2, 3};
    assertArrayEquals(new byte[] {1, 2, 3}, demo.get(pay.getString("shotUrl")).reply.bytes);
    assertTrue(change("selfadmin.lock", new JSONObject(), false).getBoolean("ok"));
    JSONObject args = new JSONObject().put("id", code.getString("id")).put("digest", code.getString("digest"));
    assertFalse("locked", change("approval.approve", args, true).getBoolean("ok"));
    assertEquals("step_up_required", change("selfadmin.unlock", new JSONObject(), false).getString("problem"));
    assertTrue(change("selfadmin.unlock", new JSONObject(), true).getBoolean("ok"));
    assertFalse(change("approval.approve", new JSONObject().put("id", code.getString("id")).put("digest", "other"), true).getBoolean("ok"));
    assertTrue(change("approval.approve", args, true).getBoolean("ok"));
    assertTrue(change("approval.always", new JSONObject().put("id", restart.getString("id")).put("digest", restart.getString("digest")), true).getBoolean("ok"));
    assertTrue(change("approval.deny", new JSONObject().put("id", pay.getString("id")).put("digest", pay.getString("digest")), false).getBoolean("ok"));
    JSONObject sa = call("GET", "/api/v1/secrets/selfadmin", null);
    assertEquals("the module fix still waits", 1, sa.getJSONArray("pending").length());
    assertEquals(DemoConnect.OWNER_MODULE_HUNG, sa.getJSONArray("pending").getJSONObject(0).getString("module"));
    assertEquals(3, sa.getJSONArray("grants").length());
    assertTrue(change("grant.revoke", new JSONObject().put("grant", sa.getJSONArray("grants").getJSONObject(0).getString("id")), true).getBoolean("ok"));

    JSONObject card = new JSONObject().put("number", "5555 5555 5555 4444").put("exp", "11/31").put("cvc", "987").put("name", "A S")
      .put("address", new JSONObject().put("line1", "12 Rue Exemple"));
    assertTrue(change("card.save", new JSONObject().put("card", card), true).getBoolean("ok"));
    JSONObject p = call("GET", "/api/v1/secrets/payments", null);
    assertEquals("Mastercard", p.getJSONObject("card").getString("brand"));
    assertEquals("4444", p.getJSONObject("card").getString("last4"));
    assertFalse(p.toString().contains("5555 5555") || p.toString().contains("987"));
    assertTrue(change("pay.limits", new JSONObject().put("per_payment", "400").put("monthly", "900"), true).getBoolean("ok"));
    assertEquals("400.00", call("GET", "/api/v1/secrets/payments", null).getJSONObject("limits").getString("perPayment"));
    assertEquals("limits are amounts like 200 or 49.90", change("pay.limits", new JSONObject().put("monthly", "lots"), true).getString("message"));
    assertTrue(change("pay.off", new JSONObject(), false).getBoolean("ok"));
    assertFalse(call("GET", "/api/v1/secrets/payments", null).getBoolean("enabled"));
    assertEquals("step_up_required", change("pay.on", new JSONObject(), false).getString("problem"));
    assertTrue(change("pay.on", new JSONObject(), true).getBoolean("ok"));
    assertTrue(change("card.delete", new JSONObject(), true).getBoolean("ok"));
    assertEquals("add a card first", change("pay.on", new JSONObject(), true).getString("message"));
  }

  @Test public void theDemoLinksAndUnlinks () throws Exception {
    DemoSecrets.clock = () -> t;
    change("device.enroll", new JSONObject().put("code", DemoSecrets.CODE), true);
    assertTrue(change("google.unlink", new JSONObject().put("label", "work"), true).getBoolean("ok"));
    assertEquals(1, call("GET", "/api/v1/secrets", null).getJSONObject("google").getJSONArray("accounts").length());
    assertTrue(change("slack.unlink", new JSONObject().put("label", "lakeside"), true).getBoolean("ok"));
    assertFalse(call("GET", "/api/v1/secrets", null).getJSONObject("slack").getJSONArray("workspaces").getJSONObject(0).getBoolean("linked"));
    JSONObject added = change("secret.set", new JSONObject().put("key", "SLACK_USER_TOKEN_WORK").put("value", "xoxp-1234567890-1234567890-abcdefWXYZ"), true);
    assertTrue(added.getBoolean("ok"));
    t += 3000;
    assertNotNull(Secrets.secret(call("GET", "/api/v1/secrets", null), "SLACK_USER_TOKEN_WORK"));
    assertEquals("a Google account's token is made by signing in with Google (Connect / Re-login)",
      change("secret.set", new JSONObject().put("key", "GOOGLE_REFRESH_TOKEN_PERSONAL").put("value", "1//abc"), true).getString("message"));
  }

  /** Only a Slack workspace's keys are made by their first paste; a WhatsApp phone's key is never "a new workspace". */
  @Test public void anUnlistedKeySaysANewWorkspaceOnlyForSlack () {
    for (String k : Secrets.slackKeys("work")) assertEquals(k, "Not set (a new workspace)", Secrets.unlistedState(k));
    for (String k : new String[] {"WHATSAPP_DECRYPTION_KEY_15550100042", "WHATSAPP_DECRYPTION_KEY", "OPENAI_API_KEY",
                                  "SLACK_BOT_TOKEN", "GOOGLE_REFRESH_TOKEN_WORK", "", null}) {
      assertEquals(String.valueOf(k), "Not set", Secrets.unlistedState(k));
    }
  }

  /** A WhatsApp phone added since the server listed its keys: named by its last four digits, checked as 64 hex characters. */
  @Test public void anUnlistedWhatsappPhoneKeyIsNamedAndCheckedLikeTheHostDoes () {
    String key = "WHATSAPP_DECRYPTION_KEY_15550100042";
    assertEquals("WhatsApp backup key (+0042)", Secrets.humanKey(key));
    assertFalse(Secrets.humanKey(key).contains("15550100"));
    assertEquals("Openai api key", Secrets.humanKey("OPENAI_API_KEY"));
    String groups = "9e1f 04ab 7c3d 5e6f 8a9b 0c1d 2e3f 4a5b 6c7d 8e9f 0a1b 2c3d 4e5f 6a7b 8c9d 0e1f";
    assertNull(Secrets.valueProblem(key, groups, ""));
    assertNull(Secrets.valueProblem(key, groups.replace(" ", ""), ""));
    assertNull(Secrets.valueProblem(key, groups.toUpperCase(java.util.Locale.ROOT).replace(' ', '-'), ""));
    assertEquals("format", Secrets.valueProblem(key, "12345678", ""));
    assertEquals("format", Secrets.valueProblem(key, groups.replace('e', 'g'), ""));
    assertEquals("64 characters, 0-9 and a-f", Secrets.builtInHint(key));                // the page names what the check wants
  }

  /** Every key with a built-in check names its format; a key without one names none (the page says "any text"). */
  @Test public void anUnlistedKeysHintMatchesItsBuiltInCheck () {
    for (String k : new String[] {"WHATSAPP_DECRYPTION_KEY_15550100042", "SLACK_USER_TOKEN_WORK", "SLACK_CLIENT_ID_WORK",
                                  "SLACK_CLIENT_SECRET_WORK"}) {
      assertFalse(k, Secrets.builtInHint(k).isEmpty());
      assertFalse(k, Secrets.builtInPattern(k).isEmpty());
    }
    assertEquals("", Secrets.builtInHint("OPENAI_API_KEY"));
    assertEquals("", Secrets.builtInHint(null));
  }
}
