package me.jagajaga.suslik.core;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Fixes of data problems made with no network: queued on disk at once (the problem leaves the list), kept across a
 * restart, sent again until the server answers; only a refusal drops one.
 */
public class IssueFixesTest {
  @Test
  public void aFixMadeOfflineSurvivesARestartAndLeavesOnlyWhenDone () throws Exception {
    File dir = Files.createTempDirectory("sus-issue-fixes").toFile();
    IssueFixes q = new IssueFixes(dir);
    q.add(new IssueFixes.Fix("junk_person:p_1", "not_person", "/api/v1/meetings/v1/people/p_1/not-person", "{\"what\":\"bot\"}", 1));
    q.add(new IssueFixes.Fix("duplicate:p_2+p_3", "different", "/api/v1/meetings/v1/people/p_2/different", "{\"other\":\"p_3\"}", 2));
    IssueFixes again = new IssueFixes(dir);                     // the app was killed
    assertEquals(Arrays.asList("junk_person:p_1", "duplicate:p_2+p_3"), Arrays.asList(again.ids().toArray()));
    IssueFixes.Fix f = again.all().get(0);
    assertEquals("not_person", f.kind);
    assertEquals("/api/v1/meetings/v1/people/p_1/not-person", f.path);
    assertEquals("{\"what\":\"bot\"}", f.body);
    again.add(new IssueFixes.Fix("junk_person:p_1", "not_person", "/api/v1/meetings/v1/people/p_1/not-person", "{\"what\":\"channel\"}", 3));
    assertEquals(2, again.all().size());                         // one fix per problem: the newer one
    again.remove("junk_person:p_1");
    again.remove("duplicate:p_2+p_3");
    assertEquals(Collections.emptySet(), new IssueFixes(dir).ids());
  }

  @Test
  public void anUnreadableQueueIsDroppedNotFatal () throws Exception {
    File dir = Files.createTempDirectory("sus-issue-fixes").toFile();
    Files.write(new File(dir, IssueFixes.FILE_NAME).toPath(), "{not json".getBytes());
    assertTrue(new IssueFixes(dir).ids().isEmpty());
  }

  @Test
  public void onlyNoNetworkOrAnUnreachableServerWaits () {
    for (int code : new int[] {0, 408, 429, 500, 502, 503, 504}) assertTrue(String.valueOf(code), IssueFixes.retryable(code));
    for (int code : new int[] {400, 401, 403, 404, 409}) assertFalse(String.valueOf(code), IssueFixes.retryable(code));
  }
}
