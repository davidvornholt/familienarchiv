"""Draw the app's sign, a slide carousel with one slide pulled out, as the TV's tile, the icon and the start screen.

Usage: draw_logo.py <font> <res folder>
"""

import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

NIGHT, PAPER, FILM = (11, 12, 13), (246, 243, 236), (255, 196, 37)
FINE = 4


def slides(x, y, inner, outer, count, chosen, out):
    """The corners of every slide in a ring around x and y. The chosen one stands out."""
    half = math.pi * inner / count * 0.66
    for i in range(count):
        turn = 2 * math.pi * i / count
        sin, cos = math.sin(turn), math.cos(turn)
        lift = out if i == chosen else 0
        yield i == chosen, [
            (x + sin * r + cos * side, y - cos * r + sin * side)
            for r, side in ((inner + lift, -half), (outer + lift, -half), (outer + lift, half), (inner + lift, half))
        ]


def banner(font, target):
    image = Image.new("RGB", (640 * FINE, 360 * FINE), NIGHT)
    draw = ImageDraw.Draw(image)
    for gold, corners in slides(320, 400, 130, 236, 28, 2, 34):
        draw.polygon([(x * FINE, y * FINE) for x, y in corners], fill=FILM if gold else PAPER)
    face = ImageFont.truetype(font, 84 * FINE)
    face.set_variation_by_axes([96 if b"idth" in axis["name"] else 680 for axis in face.get_variation_axes()])
    draw.text((320 * FINE, 112 * FINE), "Familienarchiv", font=face, fill=PAPER, anchor="ms")
    image.resize((640, 360), Image.LANCZOS).save(target, optimize=True)


def sign(target, ring, single):
    """Everything stays within the middle 66 of 108 units, which no mask cuts off."""
    paths = {False: "", True: ""}
    for gold, corners in slides(53, 55, 12.5, 26, 14, 2, 6):
        paths[gold] += "M" + "L".join(f"{x:.2f},{y:.2f}" for x, y in corners) + "z"
    target.write_text(f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Written by tools/draw_logo.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{ring}"
        android:pathData="{paths[False]}" />
    <path
        android:fillColor="{single}"
        android:pathData="{paths[True]}" />
</vector>
""", encoding="utf-8")


resources = Path(sys.argv[2])
banner(sys.argv[1], resources / "drawable-nodpi/banner.png")
sign(resources / "drawable/ic_foreground.xml", "#0B0C0D", "#F6F3EC")
sign(resources / "drawable/ic_splash.xml", "#F6F3EC", "#FFC425")
