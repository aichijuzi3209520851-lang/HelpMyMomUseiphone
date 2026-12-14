#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""假被协助端：只有一台安卓设备（模拟器/真机）时，用它来验证协助端的界面与标注发送。

流程：出示配对码 -> 等协助端领取 -> 收到请求后同意并出帧 -> 记录收到的笔迹。
用法：python server/fake_helpee.py [--duration 45]
依赖：pip install websockets pillow
"""
import argparse
import json
import os
import ssl
import sys
import threading
import time
from io import BytesIO
from urllib.parse import quote

from PIL import Image, ImageDraw, ImageFont
from websockets.sync.client import connect

HERE = os.path.dirname(os.path.abspath(__file__))
HOST = os.environ.get("ASSIST_HOST", "8.130.152.212")
OUT = os.path.join(HERE, "out")
os.makedirs(OUT, exist_ok=True)
CTX = ssl.create_default_context(cafile=os.path.join(os.path.dirname(HERE), "assist.crt"))
CTX.check_hostname = False
T0 = time.time()
W, H = 531, 1180
cw = None


def log(*a):
    line = f"[{time.time() - T0:6.2f}s] " + " ".join(str(x) for x in a)
    print(line, flush=True)
    with open(os.path.join(OUT, "fake_helpee.log"), "a", encoding="utf-8") as f:
        f.write(line + "\n")


def open_ws(path, token=None, name=None, protocol=None):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    if name:
        headers["X-Device-Name"] = quote(name)
    # 协议 2 起服务端要求视频连接带合法 sid，控制消息也必须带 sid
    if protocol:
        headers["X-Assist-Protocol"] = str(protocol)
    return connect(f"wss://{HOST}/assist{path}", ssl=CTX, additional_headers=headers,
                   max_size=None, open_timeout=10)


def base_image():
    img = Image.new("RGB", (W, H), (245, 245, 250))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W, 120], fill=(21, 101, 192))
    d.text((24, 40), "fake helpee", fill=(255, 255, 255), font=ImageFont.load_default(size=40))
    for i in range(6):
        y = 180 + i * 150
        d.rounded_rectangle([30, y, W - 30, y + 110], radius=18, fill=(255, 255, 255), outline=(200, 200, 210))
        d.text((60, y + 35), f"row {i + 1}", fill=(60, 60, 60), font=ImageFont.load_default(size=36))
    return img


class Video(threading.Thread):
    def __init__(self, token, stop, sid):
        super().__init__(daemon=True)
        self.token = token
        self.stop = stop
        self.sid = sid
        self.frames = 0

    def run(self):
        try:
            ws = open_ws(f"/ws?ch=video&sid={self.sid}", self.token, protocol=2)
        except Exception as e:
            log("video open failed:", e)
            return
        log("video channel open")
        base = base_image()
        font = ImageFont.load_default(size=48)
        n = 0
        while not self.stop.is_set():
            t = time.time()
            img = base.copy()
            d = ImageDraw.Draw(img)
            x = 60 + (n * 7) % (W - 120)
            d.ellipse([x - 30, 590, x + 30, 650], fill=(46, 125, 50))
            d.text((40, 1060), f"frame {n}", fill=(0, 0, 0), font=font)
            buf = BytesIO()
            img.save(buf, "JPEG", quality=60)
            header = n.to_bytes(4, "big") + int(time.time() * 1000).to_bytes(8, "big")
            try:
                ws.send(header + buf.getvalue())
            except Exception:
                break
            n += 1
            self.frames = n
            dt = 0.1 - (time.time() - t)
            if dt > 0:
                time.sleep(dt)
        try:
            ws.close()
        except Exception:
            pass
        log("video stopped, frames=", self.frames)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--duration", type=float, default=45.0)
    a = ap.parse_args()

    open(os.path.join(OUT, "fake_helpee.log"), "w").close()
    code_file = os.path.join(OUT, "helpee_code.txt")
    try:
        os.remove(code_file)
    except FileNotFoundError:
        pass

    # ---- 1. 出示配对码，等协助端领取 ----
    hp = open_ws("/pair", name="妈妈的手机(假)")
    msg = json.loads(hp.recv(timeout=10))
    code = msg["code"]
    tmp = code_file + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(code)
    os.replace(tmp, code_file)
    log("pair code", code)
    done = json.loads(hp.recv(timeout=180))
    token = done["token"]
    log("paired with", done.get("peer"))
    try:
        hp.close()
    except Exception:
        pass

    # ---- 2. 控制通道 ----
    global cw
    cw = open_ws("/ws?ch=ctl", token, protocol=2)
    perms = {"t": "perms", "overlay": True, "notif": True, "a11y": False,
            "battery": True, "service": True, "sdk": 37, "receive": True}
    cw.send(json.dumps(perms))
    stop = threading.Event()
    video = None
    sid = 0
    ink_count = 0
    ptr_count = 0
    started_at = None
    deadline = time.time() + a.duration + 120
    while time.time() < deadline:
        try:
            m = cw.recv(timeout=1.0)
        except TimeoutError:
            if started_at and time.time() - started_at > a.duration:
                log("duration reached")
                break
            continue
        except Exception as e:
            log("ctl closed:", type(e).__name__)
            break
        if isinstance(m, bytes):
            continue
        o = json.loads(m)
        t = o.get("t")
        if t == "welcome":
            log("welcome peer_online=", o.get("peer", {}).get("online"))
        elif t == "presence":
            log("presence online=", o.get("online"))
            # 服务端只在双方控制通道都在线时转发 perms；对端上线后必须重发一次
            if o.get("online"):
                cw.send(json.dumps(perms))
        elif t == "req":
            sid = o.get("sid")
            log("req sid=", sid)
            cw.send(json.dumps({"t": "accept", "sid": sid}))
            time.sleep(1.2)
            cw.send(json.dumps({"t": "ready", "sid": sid}))
            cw.send(json.dumps({"t": "meta", "sid": sid, "w": W, "h": H, "dw": 1080, "dh": 2400, "rev": 1}))
            video = Video(token, stop, sid)
            video.start()
            started_at = time.time()
        elif t == "ink":
            ink_count += 1
            pts = o.get("pts") or []
            log(f"ink #{ink_count} id={o.get('id')} seq={o.get('seq')} tool={o.get('tool')} color={o.get('color')} "
                f"pts={len(pts) // 2} final={o.get('final')} first=({pts[0] if pts else None},{pts[1] if len(pts) > 1 else None}) "
                f"last=({pts[-2] if len(pts) > 1 else None},{pts[-1] if pts else None})")
        elif t == "ptr":
            ptr_count += 1
        elif t == "ink_persist":
            log("ink_persist", o.get("on"))
        elif t == "ink_clear":
            log("ink_clear")
        elif t == "quality":
            log("quality", o.get("tier"))
        elif t == "echo":
            cw.send(json.dumps({"t": "echo_back", "ts": o.get("ts"), "hs": int(time.time() * 1000)}))
        elif t == "end":
            log("end reason=", o.get("reason"))
            if sid:
                cw.send(json.dumps({"t": "ended", "sid": sid, "reason": "peer"}))
            time.sleep(1.0)
            break
        elif t == "unpaired":
            log("unpaired")
            break
        elif t == "perm_fix":
            log("perm_fix", o.get("item"))
        elif t in ("vstat", "peer_offline"):
            pass
        else:
            log("msg", t)

    stop.set()
    time.sleep(0.3)
    log(f"SUMMARY ink={ink_count} ptr={ptr_count} video_frames={video.frames if video else 0}")
    try:
        cw.close()
    except Exception:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
