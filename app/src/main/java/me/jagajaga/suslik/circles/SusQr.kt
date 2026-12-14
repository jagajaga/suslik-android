/*
 * This file is a part of Suslik, a fork of Telegram X.
 * Licensed under the GNU General Public License v3.0.
 */
package me.jagajaga.suslik.circles

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import io.nayuki.qrcodegen.QrCode
import org.thunderdog.challegram.navigation.ViewController
import org.thunderdog.challegram.ui.camera.CameraController

/**
 * QR codes for circles (§9.1 invites, §8.2 adding a device both ways): drawn on the phone from text it made itself
 * (an invite link with its fragment, this device's approver key, the pins), never fetched; and read with Telegram X's
 * own in-app QR camera (the one its device sign-in uses). Only phones scan (§15.3).
 */
object SusQr {
  /** [text] as a QR bitmap, dark on light with the standard four-module quiet zone, [px] wide. */
  fun bitmap(text: String, px: Int): Bitmap {
    val qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
    val border = 4
    val modules = qr.size + 2 * border
    val scale = maxOf(1, px / modules)
    val side = modules * scale
    val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    for (y in 0 until side) for (x in 0 until side) {
      val dark = qr.getModule(x / scale - border, y / scale - border)
      bmp.setPixel(x, y, if (dark) Color.BLACK else Color.WHITE)
    }
    return bmp
  }

  /** Opens the in-app QR camera; [scanned] gets the text of the first code it reads. */
  fun scan(c: ViewController<*>, anchor: View?, scanned: (String) -> Unit) {
    c.openInAppCamera(ViewController.CameraOpenOptions().anchor(anchor).noTrace(true).allowSystem(false)
      .mode(CameraController.MODE_QR).qrCodeListener { code -> scanned(code) })
  }
}
