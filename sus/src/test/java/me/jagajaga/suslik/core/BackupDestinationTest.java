package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;

/** Where backups go (BackupDestination): the form's rules and the signed change, on invented hosts and keys. */
public class BackupDestinationTest {
  private static final String ACCESS = "AKinvented0001";
  private static final String SECRET = "invented/Secret+Key=0001";

  @Test public void theEndpointIsABareHostWithTheSchemeAndSlashTakenOff () {
    assertEquals("s3.storage.example", BackupDestination.endpoint("s3.storage.example"));
    assertEquals("s3.storage.example", BackupDestination.endpoint("https://s3.storage.example"));
    assertEquals("s3.storage.example", BackupDestination.endpoint("https://s3.storage.example/"));
    assertEquals("spaces around", "s3.storage.example", BackupDestination.endpoint("  https://s3.storage.example/ "));
    assertEquals("a keyboard's capital", "s3.storage.example", BackupDestination.endpoint("HTTPS://S3.Storage.example"));
    for (String bad : new String[] {"http://s3.storage.example", "s3.storage.example:9000", "https://s3.storage.example:443",
      "https://s3.storage.example/path", "https://user:pass@s3.storage.example", "localhost", "a.", "", "   ", "s3 storage.example",
      "https://", "ftp://s3.storage.example", "s3.storage.example//"}) {
      assertNull(bad, BackupDestination.endpoint(bad));
    }
    assertNull(BackupDestination.endpoint(null));
    assertNull("longer than a host name", BackupDestination.endpoint("a." + "b".repeat(252)));
  }

  @Test public void aBucketIsEmptyOrAnS3Name () {
    for (String ok : new String[] {"", "abc", "suslik-backup-k3j9x2m7qa", "my.bucket-1", "a" + "b".repeat(61) + "c"}) {
      assertTrue(ok, BackupDestination.bucketOk(ok));
    }
    for (String bad : new String[] {"ab", "-abc", "abc-", "Abc", "my_bucket", "a" + "b".repeat(62) + "c", "with space", ".abc"}) {
      assertFalse(bad, BackupDestination.bucketOk(bad));
    }
    assertFalse(BackupDestination.bucketOk(null));
  }

  @Test public void theKeysAreTheContractsCharactersAndLengths () {
    assertTrue(BackupDestination.accessKeyOk("abcd"));
    assertTrue(BackupDestination.accessKeyOk("A_b.c:d/e+f=g-0"));
    assertTrue(BackupDestination.accessKeyOk("a".repeat(256)));
    assertFalse(BackupDestination.accessKeyOk("abc"));
    assertFalse(BackupDestination.accessKeyOk("a".repeat(257)));
    for (String bad : new String[] {"abcd efgh", "abcd\"x", "abcd\\x", "ключ-1234", "abcd\nefgh", "abcd@x", "abcd!"}) {
      assertFalse(bad, BackupDestination.accessKeyOk(bad));
      assertFalse(bad, BackupDestination.secretKeyOk(bad + "12345678"));
    }
    assertTrue(BackupDestination.secretKeyOk("abcdefgh"));
    assertFalse(BackupDestination.secretKeyOk("abcdefg"));
    assertTrue(BackupDestination.secretKeyOk("s".repeat(512)));
    assertFalse(BackupDestination.secretKeyOk("s".repeat(513)));
  }

  @Test public void theFormSaysTheFirstThingWrongInTheOrderItReads () {
    BackupDestination.Choice other = BackupDestination.Choice.OTHER, h = BackupDestination.Choice.HETZNER;
    String fsn = BackupDestination.endpointOf(h, "fsn1");
    assertEquals("fsn1.your-objectstorage.com", fsn);
    assertEquals("fra1.digitaloceanspaces.com", BackupDestination.endpointOf(BackupDestination.Choice.DIGITALOCEAN, "fra1"));
    assertNull("a hosted storage may leave the bucket to Suslik", BackupDestination.problem(h, fsn, "", ACCESS, SECRET));
    assertNull(BackupDestination.problem(h, fsn, " my-bucket ", " " + ACCESS + " ", " " + SECRET + " "));
    assertTrue(BackupDestination.problem(other, "http://s3.storage.example", "box", ACCESS, SECRET).startsWith("The endpoint"));
    assertEquals("another storage needs its bucket", "Name the bucket the backups go to.", BackupDestination.problem(other, "s3.storage.example", " ", ACCESS, SECRET));
    assertTrue(BackupDestination.problem(other, "s3.storage.example", "Box", ACCESS, SECRET).startsWith("A bucket name"));
    assertEquals("Paste the access key.", BackupDestination.problem(other, "s3.storage.example", "box", "", SECRET));
    assertTrue(BackupDestination.problem(other, "s3.storage.example", "box", "ab", SECRET).startsWith("That access key"));
    assertEquals("Paste the secret key.", BackupDestination.problem(other, "s3.storage.example", "box", ACCESS, null));
    assertTrue(BackupDestination.problem(other, "s3.storage.example", "box", ACCESS, "short").startsWith("That secret key"));
    assertNull(BackupDestination.problem(other, "https://s3.storage.example/", "box", ACCESS, SECRET));
  }

  @Test public void theSecretKeyIsNeverSignedOnlyItsHash () throws Exception {
    JSONObject a = BackupDestination.args("https://s3.storage.example/", " box ", " " + ACCESS, SECRET + " ");
    assertEquals(Arrays.asList("accessKey", "bucket", "endpoint", "secretHash"), sortedKeys(a));
    assertEquals("s3.storage.example", a.getString("endpoint"));
    assertEquals("box", a.getString("bucket"));
    assertEquals(ACCESS, a.getString("accessKey"));
    assertEquals("the trimmed secret's sha256", Secrets.sha256Hex(SECRET), a.getString("secretHash"));
    assertEquals(64, a.getString("secretHash").length());
    String payload = Secrets.payload("0123456789abcdef0123", BackupDestination.OP, a, 1L, "nonce-nonce-nonce-1", 3);
    assertFalse("the secret key is not in what is signed", payload.contains(SECRET) || payload.contains("Secret+Key"));
    assertTrue(payload.contains("\"op\":\"backup.destination\""));
    JSONObject body = new JSONObject(Secrets.body(payload, "KEY", "SIG", SECRET));
    assertEquals("beside the payload", SECRET, body.getString("secret"));
    assertEquals(payload, body.getString("payload"));
    assertEquals("an empty bucket: Suslik makes one", "", BackupDestination.args("s3.storage.example", "", ACCESS, SECRET).getString("bucket"));
    assertTrue(Secrets.OPS.contains(BackupDestination.OP));
    assertTrue("signed", Secrets.needsSignature(BackupDestination.OP));
    assertTrue("a failed send asks to type the secret again", Secrets.carriesTyped(BackupDestination.OP, a));
  }

  @Test public void theFormStartsWhereBackupsGoNow () {
    BackupDestination.Start h = BackupDestination.startOf(new Extensions.BackupSummary.Destination("s3", "hetzner", "hel1.your-objectstorage.com", "box"));
    assertEquals(BackupDestination.Choice.HETZNER, h.choice);
    assertEquals("hel1", h.place.code);
    BackupDestination.Start d = BackupDestination.startOf(new Extensions.BackupSummary.Destination("s3", "digitalocean", "sgp1.digitaloceanspaces.com", "box"));
    assertEquals(BackupDestination.Choice.DIGITALOCEAN, d.choice);
    assertEquals("sgp1", d.place.code);
    assertEquals(BackupDestination.Choice.OTHER, BackupDestination.startOf(new Extensions.BackupSummary.Destination("s3", "other", "s3.storage.example", "box")).choice);
    assertNull(BackupDestination.startOf(new Extensions.BackupSummary.Destination("disk", "", "", "")));
    assertNull(BackupDestination.startOf(null));
    assertEquals("Falkenstein (fsn1)", BackupDestination.HETZNER_PLACES.get(0).label());
    assertEquals(12, BackupDestination.DIGITALOCEAN_PLACES.size());
    assertEquals("nyc3", BackupDestination.DIGITALOCEAN_PLACES.get(0).label());
  }

  private static java.util.List<String> sortedKeys (JSONObject o) {
    java.util.List<String> k = new java.util.ArrayList<>();
    for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) k.add(it.next());
    java.util.Collections.sort(k);
    return k;
  }
}
