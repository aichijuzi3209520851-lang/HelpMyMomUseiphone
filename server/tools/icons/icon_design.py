# -*- coding: utf-8 -*-
from PIL import Image, ImageDraw
import os, math

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "out")
BG = (228, 87, 46)
WHITE = (255, 255, 255, 255)
YELLOW = (255, 196, 0, 255)
SS = 4
U = 108.0


def radial_bg(n):
    im = Image.new("RGB", (n, n), BG)
    d = ImageDraw.Draw(im)
    for i in range(90, 0, -1):
        t = i / 90
        d.ellipse([n * 0.30 - n * t, n * 0.22 - n * t, n * 0.30 + n * t, n * 0.22 + n * t],
                  fill=(int(247 - 52 * t), int(128 - 64 * t), int(90 - 58 * t)))
    return im.convert("RGBA")


def groove(d, k, pts, w):
    d.line([(x * k, y * k) for x, y in pts], fill=BG, width=int(round(w * k)), joint="curve")
    for x, y in (pts[0], pts[-1]):
        r = w * k / 2
        d.ellipse([x * k - r, y * k - r, x * k + r, y * k + r], fill=BG)


def solid(d, k, x0, y0, x1, y1, r):
    d.rounded_rectangle([x0 * k, y0 * k, x1 * k, y1 * k], radius=r * k, fill=WHITE)


def capsule(d, k, x0, y0, x1, y1, w, col=WHITE):
    dx, dy = (x1 - x0) * k, (y1 - y0) * k
    L = math.hypot(dx, dy) or 1
    nx, ny = -dy / L * w * k / 2, dx / L * w * k / 2
    d.polygon([(x0 * k + nx, y0 * k + ny), (x1 * k + nx, y1 * k + ny),
               (x1 * k - nx, y1 * k - ny), (x0 * k - nx, y0 * k - ny)], fill=WHITE)
    r = w * k / 2
    for cx, cy in ((x0 * k, y0 * k), (x1 * k, y1 * k)):
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=WHITE)


def variant(v, s):
    im = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    k = s / U

    if v == "F1":
        # 干净版：两臂 + 握拳 + 三道指缝（缝隙更细，掌背不再外凸成"皇冠"）
        capsule(d, k, 0, 94, 30, 72, 26)
        capsule(d, k, 108, 94, 78, 72, 26)
        solid(d, k, 26, 50, 82, 80, 15)          # 握拳（扁宽）
        solid(d, k, 32, 40, 72, 56, 9)           # 掌背（比握拳窄，收进去）
        solid(d, k, 66, 54, 90, 68, 7)           # 右拇指
        for x in (42, 52, 62):
            groove(d, k, [(x, 74), (x, 56)], 3.2)
        groove(d, k, [(30, 66), (36, 84)], 3.0)
        groove(d, k, [(78, 66), (72, 84)], 3.0)
    elif v == "F2":
        # 斜角版：两臂更陡，握拳更紧凑；加一颗黄点呼应原图标
        capsule(d, k, 6, 98, 34, 66, 25)
        capsule(d, k, 102, 98, 74, 66, 25)
        solid(d, k, 30, 44, 78, 74, 14)
        solid(d, k, 38, 34, 68, 50, 8)
        for x in (46, 56, 66):
            groove(d, k, [(x, 68), (x, 50)], 3.2)
        groove(d, k, [(34, 58), (40, 78)], 3.0)
        groove(d, k, [(74, 58), (68, 78)], 3.0)
        d.ellipse([80 * k, 26 * k, 92 * k, 38 * k], fill=YELLOW)
    elif v == "F3":
        # 无掌背版：只有握拳 + 两臂，靠三道缝识别（最耐缩小）
        capsule(d, k, 0, 92, 32, 70, 27)
        capsule(d, k, 108, 92, 76, 70, 27)
        solid(d, k, 24, 52, 84, 82, 16)
        for x in (44, 54, 64):
            groove(d, k, [(x, 76), (x, 58)], 3.4)
        groove(d, k, [(28, 68), (36, 86)], 3.2)
        groove(d, k, [(80, 68), (72, 86)], 3.2)
    return im


def compose(v, n):
    s = n * SS
    out = Image.alpha_composite(radial_bg(s), variant(v, s))
    out = out.resize((n, n), Image.LANCZOS)
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, s - 1, s - 1], radius=s * 0.235, fill=255)
    out.putalpha(mask.resize((n, n), Image.LANCZOS))
    return out


CELL = 320
sheet = Image.new("RGB", (CELL * 3, CELL + 180), (243, 244, 246))
for i, v in enumerate(("F1", "F2", "F3")):
    big = compose(v, CELL)
    sheet.paste(big, (i * CELL, 16), big)
    for j, sz in enumerate((128, 72, 48, 32)):
        th = big.resize((sz, sz), Image.LANCZOS)
        sheet.paste(th, (i * CELL + 8 + j * 82, CELL + 30), th)
p = os.path.join(OUT, "icon_final.png")
sheet.save(p)
# 额外存单图，供后续转矢量时比对
for v in ("F1", "F2", "F3"):
    compose(v, 512).save(os.path.join(OUT, f"icon_{v}_512.png"))
print(p, sheet.size)
