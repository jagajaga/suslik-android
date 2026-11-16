/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.core;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Width and height of a JPEG, PNG, WebP or GIF from its header, as it is shown (JPEG EXIF rotation applied). A picture
 * picked as a file comes with no size from Telegram X, and a bubble's shape is set before the picture is decoded.
 */
// feature: chat.images
final class ImageSize {
  private ImageSize () { }

  /** {width, height}, or null when it is not a picture this knows. */
  static int[] read (File file) {
    try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
      byte[] h = new byte[32];
      int n = in.read(h);
      if (n < 12) return null;
      if (u(h, 0) == 0xFF && u(h, 1) == 0xD8) return jpeg(in);
      if (n >= 24 && u(h, 0) == 0x89 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') return checked(be32(h, 16), be32(h, 20));
      if (h[0] == 'G' && h[1] == 'I' && h[2] == 'F') return checked(u(h, 6) | u(h, 7) << 8, u(h, 8) | u(h, 9) << 8);
      if (n >= 30 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F' && h[8] == 'W' && h[9] == 'E' && h[10] == 'B' && h[11] == 'P') {
        if (h[12] == 'V' && h[13] == 'P' && h[14] == '8') {
          if (h[15] == ' ') return checked((u(h, 26) | u(h, 27) << 8) & 0x3FFF, (u(h, 28) | u(h, 29) << 8) & 0x3FFF);
          if (h[15] == 'L') {
            int b = u(h, 21) | u(h, 22) << 8 | u(h, 23) << 16 | u(h, 24) << 24;
            return checked((b & 0x3FFF) + 1, ((b >>> 14) & 0x3FFF) + 1);
          }
          if (h[15] == 'X') return checked((u(h, 24) | u(h, 25) << 8 | u(h, 26) << 16) + 1, (u(h, 27) | u(h, 28) << 8 | u(h, 29) << 16) + 1);
        }
      }
    } catch (IOException e) {
      return null;
    }
    return null;
  }

  private static int[] jpeg (RandomAccessFile in) throws IOException {
    in.seek(2);
    int orientation = 1;
    while (in.getFilePointer() < in.length()) {
      int b = in.read();
      if (b != 0xFF) return null;
      int marker = in.read();
      while (marker == 0xFF) marker = in.read();
      if (marker < 0 || marker == 0xD9 || marker == 0xDA) return null;
      if (marker >= 0xD0 && marker <= 0xD7 || marker == 0x01) continue;
      int length = in.readUnsignedShort();
      long next = in.getFilePointer() + length - 2;
      if (marker == 0xE1 && length > 16) orientation = exifOrientation(in, Math.min(length - 2, 64 * 1024), orientation);
      if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
        in.readUnsignedByte();
        int height = in.readUnsignedShort();
        int width = in.readUnsignedShort();
        return orientation >= 5 && orientation <= 8 ? checked(height, width) : checked(width, height);
      }
      in.seek(next);
    }
    return null;
  }

  private static int exifOrientation (RandomAccessFile in, int length, int fallback) throws IOException {
    byte[] d = new byte[length];
    in.readFully(d);
    if (length < 14 || d[0] != 'E' || d[1] != 'x' || d[2] != 'i' || d[3] != 'f') return fallback;
    boolean little = d[6] == 'I';
    int ifd = 6 + int32(d, 10, little);
    if (ifd < 6 || ifd + 2 > length) return fallback;
    int entries = int16(d, ifd, little);
    for (int i = 0; i < entries && ifd + 2 + 12 * (i + 1) <= length; i++) {
      int at = ifd + 2 + 12 * i;
      if (int16(d, at, little) == 0x0112) return int16(d, at + 8, little);
    }
    return fallback;
  }

  private static int[] checked (int width, int height) {
    return width > 0 && height > 0 ? new int[] {width, height} : null;
  }

  private static int u (byte[] b, int i) {
    return b[i] & 0xFF;
  }

  private static int be32 (byte[] b, int i) {
    return u(b, i) << 24 | u(b, i + 1) << 16 | u(b, i + 2) << 8 | u(b, i + 3);
  }

  private static int int16 (byte[] b, int i, boolean little) {
    return little ? u(b, i) | u(b, i + 1) << 8 : u(b, i) << 8 | u(b, i + 1);
  }

  private static int int32 (byte[] b, int i, boolean little) {
    return little ? u(b, i) | u(b, i + 1) << 8 | u(b, i + 2) << 16 | u(b, i + 3) << 24 : be32(b, i);
  }
}
