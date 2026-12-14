#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""不靠肉眼判断"笔迹有没有画到屏幕上"：

1. 被协助端截图（before/after）：统计红色/黄色像素，并按区域用字符画显示墨迹形状；
2. 假协助端收到的帧：按时间找出"笔迹发出之后"收到的帧，看圆圈区域有没有红色像素，
   判断抓屏流里是否包含标注层（包含的话协助端会看到笔迹重影）；
3. 协助端截图：字符画显示协助端自己画的三种图形。

用法：python server/tools/check_frames.py
"""
import json
import os
import sys

from PIL import Image, ImageChops

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "out")

# 假协助端画的三个图形所在的归一化区域
REGIONS = {
    "circle(红)": (0.26, 0.21, 0.74, 0.49),
    "arrow(黄)": (0.44, 0.52, 0.56, 0.79),
    "wave(红)": (0.11, 0.80, 0.89, 0.96),
}


def hi(v, t):
    return v.point(lambda x: 255 if x > t else 0)


def lo(v, t):
    return v.point(lambda x: 255 if x < t else 0)


def masks(im):
    """返回 (红色掩膜, 黄色掩膜)。"""
    r, g, b = im.convert("RGB").split()
    red = ImageChops.multiply(ImageChops.multiply(hi(r, 170), lo(g, 110)), lo(b, 110))
    yellow = ImageChops.multiply(ImageChops.multiply(hi(r, 200), ImageChops.multiply(hi(g, 150), lo(g, 235))), lo(b, 100))
    return red, yellow


def count(im, box=None):
    if box:
        w, h = im.size
        im = im.crop((int(box[0] * w), int(box[1] * h), int(box[2] * w), int(box[3] * h)))
    red, yellow = masks(im)
    return red.histogram()[255], yellow.histogram()[255]


def art(im, box=None, cols=56, rows=22):
    if box:
        w, h = im.size
        im = im.crop((int(box[0] * w), int(box[1] * h), int(box[2] * w), int(box[3] * h)))
    red, yellow = masks(im)
    both = ImageChops.lighter(red, yellow).resize((cols, rows), Image.BOX)
    return ["".join("#" if both.getpixel((x, y)) >= 128 else ("+" if both.getpixel((x, y)) >= 40 else
                              ("." if both.getpixel((x, y)) >= 6 else " ")) for x in range(cols))
            for y in range(rows)]


def report_image(title, path, regions=True):
    if not os.path.exists(path):
        print(f"{title}: 缺少 {path}")
        return
    im = Image.open(path).convert("RGB")
    red, yellow = count(im)
    print(f"{title}: {im.size}  红色像素 {red}  黄色像素 {yellow}")
    if regions:
        for k, box in REGIONS.items():
            r, y = count(im, box)
            print(f"    {k}: 红 {r} 黄 {y}")
            if r + y > 50:
                for line in art(im, box, 44, 12):
                    print("        |" + line + "|")


def received():
    idx_p = os.path.join(OUT, "rx_index.json")
    st_p = os.path.join(OUT, "strokes_at.txt")
    if not (os.path.exists(idx_p) and os.path.exists(st_p)):
        print("没有收到帧（缺 rx_index.json / strokes_at.txt）")
        return
    rows = json.load(open(idx_p, encoding="utf-8"))
    strokes_at = int(open(st_p, encoding="utf-8").read().strip())
    circle = REGIONS["circle(红)"]
    before = [r for r in rows if r["ts"] < strokes_at]
    after = [r for r in rows if r["ts"] >= strokes_at + 600]

    def best(rs):
        top = (0, "")
        for r in rs:
            p = os.path.join(OUT, r["file"])
            if not os.path.exists(p):
                continue
            red, _ = count(Image.open(p).convert("RGB"), circle)
            if red > top[0]:
                top = (red, r["file"])
        return top

    b, a = best(before), best(after)
    size = ""
    if rows:
        size = str(Image.open(os.path.join(OUT, rows[0]["file"])).size)
    print(f"接收帧：{size}，保存 {len(rows)} 张；笔迹发出前 {len(before)} 张、发出后 {len(after)} 张")
    print(f"    圆圈区域红色像素：发出前最多 {b[0]}（{b[1]}），发出后最多 {a[0]}（{a[1]}）")
    if a[0] > 300:
        print("    => 抓屏流里包含标注层：协助端会看到自己笔迹的重影（位置重合，只在落笔过程中有轻微拖影）")
    else:
        print("    => 抓屏流里不含标注层：协助端画面干净，没有重影")


def controller_shot():
    box_file = os.path.join(OUT, "ctl_box.json")
    p = os.path.join(OUT, "ctl_2_strokes.png")
    if not (os.path.exists(box_file) and os.path.exists(p)):
        print("缺少协助端截图或 ctl_box.json")
        return
    x1, y1, x2, y2 = json.load(open(box_file, encoding="utf-8"))["bounds"]
    im = Image.open(p).convert("RGB")
    w, h = im.size
    box = (x1 / w, y1 / h, x2 / w, y2 / h)
    r, y = count(im, box)
    print(f"协助端截图 ctl_2_strokes.png：画面区域 红 {r} 黄 {y}")
    for line in art(im, box, 40, 30):
        print("        |" + line + "|")


def main():
    report_image("被协助端截图 before.png", os.path.join(OUT, "before.png"))
    report_image("被协助端截图 after.png", os.path.join(OUT, "after.png"))
    received()
    controller_shot()
    return 0


if __name__ == "__main__":
    sys.exit(main())
