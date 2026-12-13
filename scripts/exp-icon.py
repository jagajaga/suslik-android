#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Draws Suslik Exp's launcher icon: Suslik's own icon with an orange "EXP" pill, in app/src/exp/res.

The experimental app (-PsuslikApp=exp, app/build.gradle.kts) is installed next to Suslik, so it must be told apart at a
glance. Its icon files have the same names as Suslik's and replace them in that build only:

  mipmap-<density>/suslik_icon_photo.png    the adaptive icon's foreground (108dp; the badge inside the 66dp safe zone,
                                            so no launcher mask cuts it)
  mipmap-<density>/app_launcher.png         the legacy square icon (48dp)
  mipmap-<density>/app_launcher_round.png   the legacy round icon (48dp, the original's round alpha kept)

Run it again when Suslik's icon changes (it reads app/src/main/res). Needs Pillow; not part of CI.
  python3 scripts/exp-icon.py
"""
import os

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main", "res")
EXP = os.path.join(ROOT, "app", "src", "exp", "res")
FONT = os.path.join(ROOT, "app", "src", "main", "assets", "fonts", "Roboto-Bold.ttf")
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}

FILL = (255, 106, 0, 255)      # orange
TEXT = (255, 255, 255, 255)
RIM = (255, 255, 255, 255)     # a thin white rim keeps the pill apart from the photo
# In the adaptive icon's 108dp: the pill's box, rim and type size. Its farthest point from the centre is 32.7dp, inside
# the safe zone's 33dp radius.
BOX, RIM_DP, FONT_DP = (30, 62, 78, 80), 1.0, 14.5
SS = 4   # drawn at 4x and scaled down (smooth edges)


def pill(size_px, dp_px, box, rim_dp, font_dp):
    """A transparent layer of size_px with the pill drawn at `box` (in dp; dp_px pixels per dp)."""
    w = size_px * SS
    layer = Image.new("RGBA", (w, w), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    s = dp_px * SS
    x0, y0, x1, y1 = (v * s for v in box)
    r, rim = (y1 - y0) / 2, rim_dp * s
    d.rounded_rectangle((x0 - rim, y0 - rim, x1 + rim, y1 + rim), radius=r + rim, fill=RIM)
    d.rounded_rectangle((x0, y0, x1, y1), radius=r, fill=FILL)
    font = ImageFont.truetype(FONT, round(font_dp * s))
    left, top, right, _ = d.textbbox((0, 0), "EXP", font=font, anchor="ls")
    # centred on the capitals (EXP has no descender): half the cap height below the pill's middle
    d.text(((x0 + x1) / 2 - (right - left) / 2 - left, (y0 + y1) / 2 - top / 2), "EXP", font=font, fill=TEXT, anchor="ls")
    return layer.resize((size_px, size_px), Image.LANCZOS)


def legacy(v):
    """A length in the adaptive icon's 108dp to the legacy icon's 48dp (which shows the middle 72dp)."""
    return (v - 18) * 48 / 72


def badged(src, size_dp, box, rim_dp, font_dp):
    im = Image.open(src)
    alpha = im.convert("RGBA").getchannel("A") if im.mode in ("RGBA", "LA", "P") else None
    out = im.convert("RGBA")
    out.alpha_composite(pill(out.size[0], out.size[0] / size_dp, box, rim_dp, font_dp))
    if alpha is None:
        return out.convert("RGB")
    out.putalpha(alpha)   # the round icon keeps its circle
    return out


def main():
    legacy_box = tuple(legacy(v) for v in BOX)
    for name, scale in DENSITIES.items():
        src, dst = os.path.join(MAIN, f"mipmap-{name}"), os.path.join(EXP, f"mipmap-{name}")
        os.makedirs(dst, exist_ok=True)
        badged(os.path.join(src, "suslik_icon_photo.png"), 108, BOX, RIM_DP, FONT_DP).save(
            os.path.join(dst, "suslik_icon_photo.png"), optimize=True)
        for icon in ("app_launcher", "app_launcher_round"):
            badged(os.path.join(src, icon + ".png"), 48, legacy_box, RIM_DP * 48 / 72, FONT_DP * 48 / 72).save(
                os.path.join(dst, icon + ".png"), optimize=True)
        print(f"{dst}: {round(48 * scale)}px legacy, {round(108 * scale)}px foreground")


if __name__ == "__main__":
    main()
