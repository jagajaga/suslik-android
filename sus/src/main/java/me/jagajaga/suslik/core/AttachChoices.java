/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The composer's "+" (app ui/SusAttach): the system's photo picker (Media) and its document picker (Files), nothing of
 * Telegram X's attach sheet. What a pick becomes: pictures open Telegram X's photo preview with its caption field, as a
 * paste does (ui/SusPaste); anything else, a video too, joins the composer's file rows. Either way one message, one
 * turn for the bot.
 */
// feature: chat.attach
public final class AttachChoices {
  public enum Choice { MEDIA, FILES }

  public enum Route {
    /** Nothing was picked. */
    NOTHING,
    /** All pictures: the photo preview with a caption. */
    PREVIEW,
    /** The composer's attached files: rows, a caption in the field, one message on Send. */
    FILES
  }

  /**
   * The photo picker offers videos as well as pictures: the gateway's upload takes any type and limits only the size
   * (suslik/src/files.js createUpload).
   */
  public static final boolean MEDIA_WITH_VIDEOS = true;

  /** At most this many from the photo picker at once: what one gateway message holds. */
  public static final int MAX_MEDIA = AlbumPlan.MAX_FILES;

  private static final List<Choice> OFFERED = Collections.unmodifiableList(Arrays.asList(Choice.MEDIA, Choice.FILES));

  private AttachChoices () { }

  /** What the "+" offers, in this order. */
  public static List<Choice> offered () {
    return OFFERED;
  }

  /** Where the picked items go, by their MIME types (null or empty: unknown, so a file). */
  public static Route route (List<String> mimeTypes) {
    if (mimeTypes == null || mimeTypes.isEmpty()) return Route.NOTHING;
    for (String type : mimeTypes) {
      if (type == null || !type.toLowerCase(Locale.ROOT).startsWith("image/")) return Route.FILES;
    }
    return Route.PREVIEW;
  }
}
