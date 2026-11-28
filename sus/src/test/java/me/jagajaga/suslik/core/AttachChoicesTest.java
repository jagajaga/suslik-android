package me.jagajaga.suslik.core;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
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
  public void picturesOpenThePreviewWithItsCaption () {
    assertEquals(AttachChoices.Route.PREVIEW, AttachChoices.route(Arrays.asList("image/jpeg", "IMAGE/PNG", "image/heic")));
  }

  @Test
  public void aVideoMakesThePickTheComposersFiles () {
    // Telegram X's preview takes pictures only; one message either way, so with a video they all become file rows.
    assertEquals(AttachChoices.Route.FILES, AttachChoices.route(Arrays.asList("image/jpeg", "video/mp4")));
    assertEquals(AttachChoices.Route.FILES, AttachChoices.route(Collections.singletonList("video/quicktime")));
  }

  @Test
  public void anUnknownTypeIsAFile () {
    assertEquals(AttachChoices.Route.FILES, AttachChoices.route(Arrays.asList("image/jpeg", null)));
    assertEquals(AttachChoices.Route.FILES, AttachChoices.route(Collections.singletonList("")));
  }

  @Test
  public void nothingPickedDoesNothing () {
    assertEquals(AttachChoices.Route.NOTHING, AttachChoices.route(Collections.emptyList()));
    assertEquals(AttachChoices.Route.NOTHING, AttachChoices.route(null));
  }
}
