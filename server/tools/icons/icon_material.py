# -*- coding: utf-8 -*-
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image, ImageDraw
from svgfill import render

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")
os.makedirs(OUT, exist_ok=True)

BG = (228, 87, 46)
WHITE = (255, 255, 255, 255)
YELLOW = (255, 196, 0, 255)

SHARP = "m484-104 446-446-340-340-82 82 236 236-113 113-207-207-251 252 56 56 213-213 29 28-212 214 56 56 213-213 28 28-213 213 56 56 213-213 29 29-213 213 56 56ZM141-440l282-282 207 207 57-57-318-318L30-551l111 111Z"

ROUNDED = ("M484-120q-17 0-28.5-11.5T444-160q0-7 3-14.5t9-13.5l171-171q6-6 6-14.5t-6-14.5q-6-6-14.5-5.5"
           "T598-387L428-217q-6 6-13 9t-15 3q-17 0-28.5-11.5T360-245q0-10 3-16.5t8-11.5l171-171q6-6 6-14t-6-14"
           "q-6-6-14-6t-14 6L343-302q-6 6-13 9t-16 3q-16 0-28-12t-12-28q0-8 3-15t9-13l170-170q6-6 6-14.5t-6-14.5"
           "q-6-6-14-6t-14 6L252-372q-6 6-13 9t-16 3q-16 0-28-12t-12-28q0-8 3-15t9-13l170-170q6-6 6-14.5t-6-14.5"
           "q-6-6-14-6t-14 6l-72 72-11-11q-23-23-53-35t-60-12q-31 0-60.5 12T88-692L30-634q-23 23-35 53T-5-520"
           "q0 31 12 60.5T42-406l442 442q11 11 28.5 11.5T543-120Z")


def radial_bg(n):
    im = Image.new("RGB", (n, n), BG)
    d = ImageDraw.Draw(im)
    for i in range(90, 0, -1):
        t = i / 90
        d.ellipse([n * 0.30 - n * t, n * 0.22 - n * t, n * 0.30 + n * t, n * 0.22 + n * t],
                  fill=(int(247 - 52 * t), int(128 - 64 * t), int(90 - 58 * t)))
    return im.convert("RGBA")


def compose(path, n, margin=0.20, vb=(0, -960, 960, 960)):
    s = n * 4
    bg = radial_bg(s)
    # 图标本体占画布的 (1 - 2*margin)
    side = int(s * (1 - 2 * margin))
    glyph = render(path, side, WHITE, vb, ss=2)
    bg.alpha_composite(glyph, (int(s * margin), int(s * margin)))
    out = bg.resize((n, n), Image.LANCZOS)
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, s - 1, s - 1], radius=s * 0.235, fill=255)
    out.putalpha(mask.resize((n, n), Image.LANCZOS))
    return out


CELL = 320
sheet = Image.new("RGB", (CELL * 3, CELL + 170), (243, 244, 246))
for i, (name, p, m) in enumerate((("sharp", SHARP, 0.20), ("sharp-big", SHARP, 0.14), ("rounded", ROUNDED, 0.20))):
    big = compose(p, CELL, m)
    sheet.paste(big, (i * CELL, 16), big)
    for j, sz in enumerate((128, 72, 48)):
        th = big.resize((sz, sz), Image.LANCZOS)
        sheet.paste(th, (i * CELL + 10 + j * 100, CELL + 28), th)
p = os.path.join(OUT, "icon_material.png")
sheet.save(p)
print(p, sheet.size)
