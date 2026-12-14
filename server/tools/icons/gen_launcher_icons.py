# -*- coding: utf-8 -*-
"""按 adaptive icon 的合成规则（background + foreground）生成各 dpi 的圆角方形位图。"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image, ImageDraw
from svgfill import render

# server/tools/icons/gen_launcher_icons.py -> 工程根目录要退四层
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
RES = os.path.join(ROOT, "app", "src", "main", "res")
HAND = "m484-104 446-446-340-340-82 82 236 236-113 113-207-207-251 252 56 56 213-213 29 28-212 214 56 56 213-213 28 28-213 213 56 56 213-213 29 29-213 213 56 56ZM141-440l282-282 207 207 57-57-318-318L30-551l111 111Z"

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
SS = 4


def background(s):
    im = Image.new("RGB", (s, s), (228, 87, 46))
    d = ImageDraw.Draw(im)
    for i in range(120, 0, -1):
        t = i / 120
        r = s * 1.02 * t
        cx, cy = s * 0.30, s * 0.24
        col = (int(247 - 55 * t), int(128 - 65 * t), int(90 - 58 * t))
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
    return im.convert("RGBA")


def make(n, rounded=True):
    s = n * SS
    im = background(s)
    # foreground 占 66.7%（adaptive icon 安全区）
    side = int(s * 0.667)
    glyph = render(HAND, side, (255, 255, 255, 255), (0, -960, 960, 960), ss=2)
    im.alpha_composite(glyph, ((s - side) // 2, (s - side) // 2))
    out = im.resize((n, n), Image.LANCZOS)
    if rounded:
        mask = Image.new("L", (s, s), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, s - 1, s - 1], radius=s * 0.22, fill=255)
        out.putalpha(mask.resize((n, n), Image.LANCZOS))
    return out


for density, n in SIZES.items():
    d = os.path.join(RES, f"mipmap-{density}")
    os.makedirs(d, exist_ok=True)
    sq = make(n, rounded=True)
    sq.save(os.path.join(d, "ic_launcher.webp"), "WEBP", quality=95)
    # round 版：圆形裁剪
    circ = make(n, rounded=True)
    mask = Image.new("L", (n * SS, n * SS), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, n * SS - 1, n * SS - 1], fill=255)
    circ.putalpha(mask.resize((n, n), Image.LANCZOS))
    circ.save(os.path.join(d, "ic_launcher_round.webp"), "WEBP", quality=95)
    print("wrote", density, n)

# 一张预览
make(432).save(os.path.join(os.path.dirname(os.path.abspath(__file__)), "out", "icon_launcher_preview.png"))
print("preview ok")
