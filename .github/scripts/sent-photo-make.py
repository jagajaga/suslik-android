#!/usr/bin/env python3
"""Makes sent-photo.jpg for photo-check.py (the smoke page sent-photo): a phone screenshot as people send them,
1440x3120 JPEG, EXIF orientation 0, an ICC profile and a vendor trailer after EOI, about 1 MB, a grid of known
colours with noise so a flat fill can never pass. Needs Pillow; the JPEG is committed, this is how it was made:
  python3 sent-photo-make.py sent-photo.jpg 74"""
import random, sys
from PIL import Image, ImageCms, ImageDraw
W, H = 1440, 3120
COLS, ROWS = 3, 6
PALETTE = [(230, 60, 50), (40, 120, 230), (250, 200, 40), (30, 170, 90), (150, 60, 200), (240, 130, 30),
           (20, 190, 200), (220, 70, 160), (110, 110, 110), (250, 250, 250), (20, 20, 30), (120, 200, 60),
           (200, 160, 120), (60, 60, 160), (255, 120, 120), (0, 100, 80), (180, 220, 255), (90, 40, 20)]
img = Image.new("RGB", (W, H))
px = img.load()
rnd = random.Random(7)
cw, ch = W // COLS, H // ROWS
for y in range(H):
    r_ = min(y // ch, ROWS - 1)
    for x in range(W):
        c = PALETTE[r_ * COLS + min(x // cw, COLS - 1)]
        n = rnd.randint(-22, 22)
        px[x, y] = (max(0, min(255, c[0] + n)), max(0, min(255, c[1] + n)), max(0, min(255, c[2] + n)))
d = ImageDraw.Draw(img)
for i in range(1, COLS): d.line([(i * cw, 0), (i * cw, H)], fill=(0, 0, 0), width=6)
for i in range(1, ROWS): d.line([(0, i * ch), (W, i * ch)], fill=(0, 0, 0), width=6)
exif = Image.Exif()
exif[256] = W; exif[257] = H; exif[274] = 0; exif[305] = "Android test"
icc = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
out = sys.argv[1]
img.save(out, "JPEG", quality=int(sys.argv[2]) if len(sys.argv) > 2 else 80, exif=exif.tobytes(), icc_profile=icc)
with open(out, "ab") as f:
    f.write(b"\x00\x00Samsung_Capture_Info\x00Screenshot\x00SEFHtest\x00SEFT")
print(out, open(out, "rb").read().__len__())
