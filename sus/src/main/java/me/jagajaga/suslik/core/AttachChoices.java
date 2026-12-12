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
 * Telegram X's attach sheet. Whatever is picked, pasted, dropped or shared in joins the composer's rows above the field
 * (ui/SusPaste), pictures copied first with their thumbnail; his Send makes the rows and the text in the field one
 * message, one turn for the bot. Nothing is sent on its own (no photo preview with a caption of its own).
 */
// feature: chat.attach
public final class AttachChoices {
  public enum Choice { MEDIA, FILES }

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

  /**
   * Whether an item of [mimeType] is copied into the app before it joins the composer: a picture (its thumbnail shows,
   * and a keyboard's or clipboard's permission on it ends soon). Anything else is read when sent.
   */
  public static boolean copyFirst (String mimeType) {
    return mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("image/");
  }
}
