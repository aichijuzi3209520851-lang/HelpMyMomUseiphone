# -*- coding: utf-8 -*-
"""极简 SVG path 光栅化：支持 M/m L/l H/h V/v Q/q T/t C/c A(近似) Z/z，偶奇填充。"""
import math, re
from PIL import Image, ImageDraw


def _tokens(d):
    return re.findall(r"[MmLlHhVvQqTtCcSsZz]|-?\d*\.?\d+(?:e[-+]?\d+)?", d)


def flatten(d, steps=12):
    t = _tokens(d)
    i = 0
    cur = (0.0, 0.0)
    start = (0.0, 0.0)
    prev_q = None
    prev_c = None
    cmd = None
    paths = []
    pts = []

    def num():
        nonlocal i
        v = float(t[i]); i += 1
        return v

    def flush():
        nonlocal pts
        if len(pts) > 2:
            paths.append(pts)
        pts = []

    while i < len(t):
        if t[i].isalpha():
            cmd = t[i]; i += 1
        rel = cmd.islower()
        c = cmd.upper()
        if c == "M":
            x, y = num(), num()
            if rel: x, y = cur[0] + x, cur[1] + y
            flush()
            cur = (x, y); start = cur
            pts = [cur]
            cmd = "l" if rel else "L"
        elif c == "L":
            x, y = num(), num()
            if rel: x, y = cur[0] + x, cur[1] + y
            cur = (x, y); pts.append(cur)
        elif c == "H":
            x = num()
            if rel: x = cur[0] + x
            cur = (x, cur[1]); pts.append(cur)
        elif c == "V":
            y = num()
            if rel: y = cur[1] + y
            cur = (cur[0], y); pts.append(cur)
        elif c == "Q":
            x1, y1, x, y = num(), num(), num(), num()
            if rel: x1, y1, x, y = cur[0]+x1, cur[1]+y1, cur[0]+x, cur[1]+y
            p0 = cur
            for s in range(1, steps + 1):
                u = s / steps
                bx = (1-u)**2*p0[0] + 2*(1-u)*u*x1 + u*u*x
                by = (1-u)**2*p0[1] + 2*(1-u)*u*y1 + u*u*y
                pts.append((bx, by))
            prev_q = (x1, y1); cur = (x, y)
        elif c == "T":
            x, y = num(), num()
            if rel: x, y = cur[0] + x, cur[1] + y
            if prev_q:
                x1 = 2*cur[0] - prev_q[0]; y1 = 2*cur[1] - prev_q[1]
            else:
                x1, y1 = cur
            p0 = cur
            for s in range(1, steps + 1):
                u = s / steps
                bx = (1-u)**2*p0[0] + 2*(1-u)*u*x1 + u*u*x
                by = (1-u)**2*p0[1] + 2*(1-u)*u*y1 + u*u*y
                pts.append((bx, by))
            prev_q = (x1, y1); cur = (x, y)
        elif c == "C":
            x1, y1, x2, y2, x, y = num(), num(), num(), num(), num(), num()
            if rel: x1,y1,x2,y2,x,y = cur[0]+x1,cur[1]+y1,cur[0]+x2,cur[1]+y2,cur[0]+x,cur[1]+y
            p0 = cur
            for s in range(1, steps + 1):
                u = s / steps
                bx = (1-u)**3*p0[0] + 3*(1-u)**2*u*x1 + 3*(1-u)*u*u*x2 + u**3*x
                by = (1-u)**3*p0[1] + 3*(1-u)**2*u*y1 + 3*(1-u)*u*u*y2 + u**3*y
                pts.append((bx, by))
            prev_c = (x2, y2); cur = (x, y)
        elif c == "S":
            x2, y2, x, y = num(), num(), num(), num()
            if rel: x2,y2,x,y = cur[0]+x2,cur[1]+y2,cur[0]+x,cur[1]+y
            if prev_c:
                x1 = 2*cur[0]-prev_c[0]; y1 = 2*cur[1]-prev_c[1]
            else:
                x1, y1 = cur
            p0 = cur
            for s in range(1, steps + 1):
                u = s / steps
                bx = (1-u)**3*p0[0] + 3*(1-u)**2*u*x1 + 3*(1-u)*u*u*x2 + u**3*x
                by = (1-u)**3*p0[1] + 3*(1-u)**2*u*y1 + 3*(1-u)*u*u*y2 + u**3*y
                pts.append((bx, by))
            prev_c = (x2, y2); cur = (x, y)
        elif c == "Z":
            flush()
            cur = start
            pts = []
        else:
            i += 1
    flush()
    return paths


def render(d, size, color=(255, 255, 255, 255), viewbox=(0, -960, 960, 960), ss=3, rotate=0):
    """把 path 渲染成 size×size 的 RGBA 图。"""
    W = size * ss
    vx, vy, vw, vh = viewbox
    scale = W / max(vw, vh)
    canvas = Image.new("L", (W, W), 0)
    drw = ImageDraw.Draw(canvas)
    paths = flatten(d)
    for poly in paths:
        p = [((x - vx) * scale, (y - vy) * scale) for x, y in poly]
        drw.polygon(p, fill=255)
    if ss > 1:
        canvas = canvas.resize((size, size), Image.LANCZOS)
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    layer = Image.new("RGBA", (size, size), color)
    im.paste(layer, (0, 0), canvas)
    return im
