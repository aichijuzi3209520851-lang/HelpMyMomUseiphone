#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""假协助端：只有一台安卓设备（模拟器/真机）时，用它来验证被协助端。

流程：凭配对码配对 -> 等对端上线 -> 发起协助 -> 收到画面后发圆圈/箭头/画笔 -> 到时间后结束。
加 --lock 时：等对端锁屏中断 -> 等对端点“继续”并重新出帧 -> 再保持 10 秒 -> 结束。

用法：python server/fake_controller.py --code 123456 [--duration 30] [--persist] [--no-end] [--lock]
依赖：pip install websockets
"""
import argparse
import collections
import json
import math
import os
import random
import ssl
import sys
import threading
import time
import urllib.error
import urllib.request

from websockets.sync.client import connect

HERE = os.path.dirname(os.path.abspath(__file__))
HOST = os.environ.get("ASSIST_HOST", "8.130.152.212")
BASE = f"https://{HOST}/assist"
OUT = os.path.join(HERE, "out")
os.makedirs(OUT, exist_ok=True)
CTX = ssl.create_default_context(cafile=os.path.join(os.path.dirname(HERE), "assist.crt"))
CTX.check_hostname = False  # 证书 SAN 是 IP；App 端固定的是公钥指纹
T0 = time.time()
cw = None


def log(*a):
    line = f"[{time.time() - T0:6.2f}s] " + " ".join(str(x) for x in a)
    print(line, flush=True)
    with open(os.path.join(OUT, "fake_controller.log"), "a", encoding="utf-8") as f:
        f.write(line + "\n")


def post(path, body):
    req = urllib.request.Request(
        BASE + path, data=json.dumps(body).encode(), method="POST",
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(req, context=CTX, timeout=10) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def open_ws(path, token):
    return connect(f"wss://{HOST}/assist{path}", ssl=CTX,
                   additional_headers={"Authorization": "Bearer " + token},
                   max_size=None, open_timeout=10)


def show_perms(o):
    log("perms", {k: o.get(k) for k in ("overlay", "notif", "a11y", "battery", "service", "sdk")})


class Video(threading.Thread):
    def __init__(self, token):
        super().__init__(daemon=True)
        self.token = token
        self.frames = 0
        self.bytes = 0
        self.first_ts = None
        self.last_ts = None
        self.saved = 0
        self.last = collections.deque(maxlen=3)
        self.index = []
        self.stop = False

    def run(self):
        try:
            ws = open_ws("/ws?ch=video", self.token)
        except Exception as e:
            log("video open failed:", e)
            return
        log("video channel open")
        while not self.stop:
            try:
                m = ws.recv(timeout=1.0)
            except TimeoutError:
                continue
            except Exception:
                break
            if isinstance(m, str) or len(m) <= 12:
                continue
            ts = int.from_bytes(m[4:12], "big")
            if self.first_ts is None:
                self.first_ts = ts
            self.last_ts = ts
            self.frames += 1
            self.bytes += len(m) - 12
            self.last.append(m[12:])
            if self.saved < 2 or self.frames % 5 == 0:
                name = f"rx_{self.frames:04d}.jpg"
                with open(os.path.join(OUT, name), "wb") as f:
                    f.write(m[12:])
                self.index.append({"file": name, "ts": ts})
                self.saved += 1
        with open(os.path.join(OUT, "rx_index.json"), "w", encoding="utf-8") as f:
            json.dump(self.index, f)
        # 最后收到的几帧单独保存
        for i, b in enumerate(self.last, 1):
            with open(os.path.join(OUT, f"rx_last_{i}.jpg"), "wb") as f:
                f.write(b)
        try:
            ws.close()
        except Exception:
            pass


def strokes(sid, persist):
    """画一个圆圈、一个箭头、一段波浪线。坐标是 0..1 的归一化值。"""
    def send(o):
        o["sid"] = sid
        cw.send(json.dumps(o))

    # 记下发出笔迹的时刻：check_frames.py 用它区分"笔迹前/笔迹后"收到的帧
    with open(os.path.join(OUT, "strokes_at.txt"), "w", encoding="utf-8") as f:
        f.write(str(int(time.time() * 1000)))
    send({"t": "ink_persist", "on": persist})
    send({"t": "ink", "id": 1, "seq": 0, "tool": "circle", "color": "red",
          "pts": [0.30, 0.25, 0.70, 0.45], "final": True})
    send({"t": "ink", "id": 2, "seq": 0, "tool": "arrow", "color": "yellow",
          "pts": [0.50, 0.55, 0.50, 0.75], "final": True})
    pts = []
    for i in range(31):
        x = 0.15 + 0.7 * i / 30
        y = 0.88 + 0.04 * math.sin(i / 30 * math.pi * 4)
        pts.append(round(x, 4))
        pts.append(round(y, 4))
    for k in range(3):
        seg = pts[k * 20:(k + 1) * 20 + 2] if k < 2 else pts[40:]
        send({"t": "ink", "id": 3, "seq": k, "tool": "pen", "color": "red",
              "pts": seg, "final": k == 2})
    for i in range(10):
        send({"t": "ptr", "x": round(0.2 + 0.06 * i, 4), "y": 0.60, "down": i < 9})
        time.sleep(0.05)
    log("strokes sent")


def wait_online(timeout=25.0):
    """对端配对完成后需要一两秒才会建立控制通道，等它上线再发请求。"""
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            m = cw.recv(timeout=1.0)
        except TimeoutError:
            continue
        except Exception as e:
            log("ctl closed:", type(e).__name__)
            return False
        if isinstance(m, bytes):
            continue
        o = json.loads(m)
        t = o.get("t")
        if t == "welcome":
            online = bool(o.get("peer", {}).get("online"))
            log("welcome peer_online=", online)
            if online:
                return True
        elif t == "presence":
            online = bool(o.get("online"))
            log("presence online=", online)
            if online:
                return True
        elif t == "perms":
            show_perms(o)
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--code", required=True)
    ap.add_argument("--name", default="儿子的手机(假)")
    ap.add_argument("--duration", type=float, default=30.0, help="收到画面后保持多少秒再结束")
    ap.add_argument("--persist", action="store_true")
    ap.add_argument("--no-end", action="store_true")
    ap.add_argument("--lock", action="store_true", help="等锁屏中断与对端续传后再结束")
    a = ap.parse_args()

    open(os.path.join(OUT, "fake_controller.log"), "w").close()
    for f in os.listdir(OUT):
        if f.startswith("rx_"):
            os.remove(os.path.join(OUT, f))

    st, ctl = post("/pair/claim", {"code": a.code, "name": a.name})
    if st != 200:
        log("claim failed", st, ctl)
        return 1
    token = ctl["token"]
    log("claimed; peer=", ctl["peer"])

    global cw
    cw = open_ws("/ws?ch=ctl", token)
    if not wait_online():
        log("PEER NEVER CAME ONLINE")
        return 1

    sid = random.getrandbits(62) | 1
    cw.send(json.dumps({"t": "req", "sid": sid}))
    log("req sent sid=", sid)

    # phase: live1 -> (锁屏模式) await_resume -> live2
    phase = "live1"
    videos = []
    ready_at = None
    strokes_done = False
    meta = None
    rate_at = time.time()
    rate_n = 0
    deadline = time.time() + a.duration + 240
    while time.time() < deadline:
        try:
            m = cw.recv(timeout=1.0)
        except TimeoutError:
            cur = videos[-1] if videos else None
            if cur and time.time() - rate_at >= 5.0:
                log(f"rx rate: {cur.frames - rate_n} frames / 5s")
                rate_at = time.time()
                rate_n = cur.frames
            if phase == "await_resume" and time.time() - phase_at > 60:
                log("resume timeout")
                break
            if phase == "live1" and ready_at and not strokes_done and time.time() - ready_at > 3.0:
                strokes(sid, a.persist)
                strokes_done = True
            # ready_at 为空时不能做减法（对端还没出帧），否则整个进程会崩掉
            due = ready_at is not None and (
                (phase == "live1" and not a.lock and time.time() - ready_at > a.duration)
                or (phase == "live2" and time.time() - ready_at > 10)
            )
            if ready_at and strokes_done and not a.no_end and due:
                cw.send(json.dumps({"t": "end", "sid": sid, "reason": "user"}))
                log("end sent")
                time.sleep(2.5)
                break
            continue
        except Exception as e:
            log("ctl closed:", type(e).__name__)
            break
        if isinstance(m, bytes):
            continue
        o = json.loads(m)
        t = o.get("t")
        if t == "perms":
            show_perms(o)
        elif t == "accept":
            log("accept")
        elif t == "decline":
            log("decline", o.get("reason"))
            break
        elif t == "ready":
            # 对端每 4 秒发一次存活信标；只在第一次、以及锁屏中断后续传时开启视频通道
            if phase == "await_resume" or ready_at is None:
                log("ready (resume)" if phase == "await_resume" else "ready")
                phase = "live2" if phase == "await_resume" else "live1"
                if videos:
                    videos[-1].stop = True
                    time.sleep(0.3)
                v = Video(token)
                videos.append(v)
                v.start()
                ready_at = time.time()
                rate_at = ready_at
                rate_n = 0
        elif t == "meta":
            meta = o
            log("meta", o.get("w"), o.get("h"), "device", o.get("dw"), o.get("dh"))
        elif t == "ended":
            log("ended reason=", o.get("reason"))
            if a.lock and phase == "live1" and o.get("reason") in ("locked", "rotated"):
                phase = "await_resume"
                phase_at = time.time()
                ready_at = None
                log("waiting for resume")
                continue
            break
        elif t == "echo":
            cw.send(json.dumps({"t": "echo_back", "ts": o.get("ts"), "hs": int(time.time() * 1000)}))
        elif t == "unpaired":
            log("unpaired")
            break
        elif t in ("presence", "welcome", "vstat", "peer_offline"):
            pass
        else:
            log("msg", t)

    total = sum(v.frames for v in videos)
    for v in videos:
        v.stop = True
    # 等接收线程真正退出（它退出时才写 rx_last_*.jpg），否则进程先结束这些文件就没了
    for v in videos:
        v.join(timeout=3)
    span = 0.0
    nbytes = 0
    for v in videos:
        nbytes += v.bytes
        if v.frames and v.first_ts and v.last_ts:
            span += (v.last_ts - v.first_ts) / 1000.0
    avg = (nbytes / total) if total else 0
    log(f"SUMMARY frames={total} avg_kb={avg / 1024:.1f} span_s={span:.1f} fps={(total / span if span else 0):.1f} "
        f"video_channels={len(videos)} meta={meta}")
    try:
        cw.close()
    except Exception:
        pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
