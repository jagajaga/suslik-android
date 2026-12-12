package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The composer's "+" (app ui/SusAttach): two system pickers, and where what they give goes. */
public class AttachChoicesTest {
  @Test
  public void thePlusOffersMediaAndFilesOnly () {
    assertEquals(Arrays.asList(AttachChoices.Choice.MEDIA, AttachChoices.Choice.FILES), AttachChoices.offered());
  }

  @Test
  public void mediaIsPicturesAndVideosUpToOneMessage () {
    // The gateway's upload takes any type (only the size is limited), so videos are offered too.
    assertTrue(AttachChoices.MEDIA_WITH_VIDEOS);
    assertEquals("one pick fits one message for the bot", AlbumPlan.MAX_FILES, AttachChoices.MAX_MEDIA);
  }

  @Test
  public void picturesAreCopiedIntoTheComposer () {
    for (String t : new String[] {"image/jpeg", "IMAGE/PNG", "image/heic", "image/gif"}) assertTrue(t, AttachChoices.copyFirst(t));
  }

  @Test
  public void anythingElseIsReadWhenSent () {
    for (String t : new String[] {"video/mp4", "application/pdf", "audio/mpeg", "", null}) assertFalse(String.valueOf(t), AttachChoices.copyFirst(t));
  }
}
