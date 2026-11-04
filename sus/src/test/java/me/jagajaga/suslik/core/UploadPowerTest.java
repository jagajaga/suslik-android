package me.jagajaga.suslik.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UploadPowerTest {
  @Test
  public void noServiceWhenPushWorksAndInstantIsOff () {
    // The owner's phone today: push active, background connection on, uploads on, instant off.
    assertFalse(UploadPower.serviceWanted(true, true, true, true, false));
  }

  @Test
  public void instantUploadsKeepTheServiceEvenWithPush () {
    assertTrue(UploadPower.serviceWanted(true, true, true, true, true));
    assertTrue(UploadPower.serviceWanted(true, false, true, true, true));
  }

  @Test
  public void instantNeedsUploadsOn () {
    // Turning uploads off must take the notification away too.
    assertFalse(UploadPower.serviceWanted(true, false, true, false, true));
  }

  @Test
  public void noPushStillUsesTheConnection () {
    assertTrue(UploadPower.serviceWanted(true, true, false, false, false));
    assertFalse(UploadPower.serviceWanted(true, false, false, false, false));
  }

  @Test
  public void neverSignedOut () {
    assertFalse(UploadPower.serviceWanted(false, true, false, true, true));
  }

  @Test
  public void batteryStates () {
    assertEquals(UploadPower.Battery.OPTIMIZED, UploadPower.battery(false, false, 10));
    assertEquals(UploadPower.Battery.UNRESTRICTED, UploadPower.battery(true, false, 10));
    assertEquals(UploadPower.Battery.UNRESTRICTED, UploadPower.battery(true, false, 40));
    assertEquals(UploadPower.Battery.RESTRICTED, UploadPower.battery(true, true, 10));
    assertEquals(UploadPower.Battery.RESTRICTED, UploadPower.battery(false, false, UploadPower.BUCKET_RESTRICTED));
  }

  @Test
  public void onlyOptimizedAsksForTheExemption () {
    assertTrue(UploadPower.askExemption(UploadPower.Battery.OPTIMIZED));
    // Already exempt, or restricted (the request dialog cannot lift that): the app's own settings page.
    assertFalse(UploadPower.askExemption(UploadPower.Battery.UNRESTRICTED));
    assertFalse(UploadPower.askExemption(UploadPower.Battery.RESTRICTED));
  }

  @Test
  public void samsungHintByManufacturer () {
    assertTrue(UploadPower.samsungHint("samsung"));
    assertTrue(UploadPower.samsungHint("Samsung "));
    assertFalse(UploadPower.samsungHint("Google"));
    assertFalse(UploadPower.samsungHint(null));
  }

  @Test
  public void bucketNames () {
    assertEquals("active", UploadPower.bucketName(10));
    assertEquals("rare", UploadPower.bucketName(40));
    assertEquals("restricted", UploadPower.bucketName(45));
    assertEquals("other-35", UploadPower.bucketName(35));
    assertEquals("unknown", UploadPower.bucketName(0));
  }
}
