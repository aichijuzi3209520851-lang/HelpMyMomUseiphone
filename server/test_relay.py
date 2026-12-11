#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""relay 端到端自测：模拟"被协助端 + 协助端"各一个，走真实部署的 wss://<IP>/assist。

用法：python server/test_relay.py      （依赖：pip install websockets）
"""
import json
import os
import ssl
import sys
import time
import urllib.error
import urllib.request

from websockets.sync.client import connect

HOST = os.environ.get("ASSIST_HOST", "8.130.152.212")
BASE = f"https://{HOST}/assist"
CERT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "assist.crt")

CTX = ssl.create_default_context(cafile=CERT)
CTX.check_hostname = False  # 证书 SAN 是 IP，自测里只校验链；App 端固定公钥指纹


def post(path, body, token=None):
    req = urllib.request.Request(
        BASE + path, data=json.dumps(body).encode(), method="POST",
        headers={"Content-Type": "application/json"},
    )
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req, context=CTX, timeout=10) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def open_ws(path, token=None, name=None):
    headers = {}
    if token:
        headers["Authorization"] = "Bearer " + token
    if name:
        headers["X-Device-Name"] = name
    return connect(f"wss://{HOST}/assist{path}", ssl=CTX, additional_headers=headers,
                   max_size=None, open_timeout=10)


def recv_until(ws, t, timeout=3.0):
    deadline = time.time() + timeout
    while True:
        left = deadline - time.time()
        if left <= 0:
            return None
        try:
            m = ws.recv(timeout=left)
        except TimeoutError:
            return None
        except Exception:
            return None
        if isinstance(m, bytes):
            continue
        o = json.loads(m)
        if o.get("t") == t:
            return o


FAILED = []


def ok(name, cond, extra=""):
    if not cond:
        FAILED.append(name)
    print(("PASS " if cond else "FAIL ") + name + ((" | " + str(extra)) if extra else ""))


def main():
    # ---- 1. 配对 ----
    hp = open_ws("/pair", name="妈妈的手机")
    msg = json.loads(hp.recv(timeout=5))
    code = msg["code"]
    ok("被协助端拿到 6 位配对码", msg["t"] == "pair_code" and len(code) == 6 and code.isdigit(), code)
    st, bad = post("/pair/claim", {"code": "000000" if code != "000000" else "111111", "name": "儿子的手机"})
    ok("错误配对码被拒", st == 404, bad)
    st, ctl = post("/pair/claim", {"code": code, "name": "儿子的手机"})
    ok("协助端领取令牌", st == 200 and ctl.get("token") and ctl["peer"]["role"] == "helpee", ctl.get("peer"))
    done = json.loads(hp.recv(timeout=5))
    htoken = done["token"]
    ok("被协助端收到自己的令牌", done["t"] == "pair_done" and done["peer"]["role"] == "controller")
    try:
        hp.close()
    except Exception:
        pass

    # ---- 2. 鉴权 ----
    try:
        open_ws("/ws?ch=ctl", token="garbage")
        ok("无效令牌被拒", False)
    except Exception as e:
        ok("无效令牌被拒", "401" in str(e), type(e).__name__)

    # ---- 3. 控制通道 ----
    cw = open_ws("/ws?ch=ctl", token=ctl["token"])
    hw = open_ws("/ws?ch=ctl", token=htoken)
    w1, w2 = recv_until(cw, "welcome"), recv_until(hw, "welcome")
    ok("两端收到 welcome", bool(w1 and w2) and w1["self"]["role"] == "controller"
       and w2["self"]["role"] == "helpee" and w2["peer"]["online"] is True)
    pres = recv_until(cw, "presence")
    ok("协助端收到对端上线通知", bool(pres) and pres["online"] is True)
    cw.send(json.dumps({"t": "req", "id": 7}))
    r = recv_until(hw, "req")
    ok("控制消息转发", bool(r) and r["id"] == 7 and r["_from"] == ctl["self"]["id"])
    cw.send(json.dumps({"t": "welcome", "fake": 1}))
    cw.send(json.dumps({"t": "ping", "ts": 123}))
    pong = recv_until(cw, "pong")
    ok("ping/pong", bool(pong) and pong["ts"] == 123)
    ok("服务端类型不被伪造转发", recv_until(hw, "welcome", 1.0) is None)

    # ---- 4. 视频通道：只保留最新帧 ----
    hv = open_ws("/ws?ch=video", token=htoken)
    cv = open_ws("/ws?ch=video", token=ctl["token"])
    n = 60
    frame = os.urandom(300 * 1024)
    t0 = time.time()
    for _ in range(n):
        hv.send(frame)
    send_s = time.time() - t0
    got = 0
    try:
        while True:
            cv.recv(timeout=2.0)
            got += 1
    except Exception:
        pass
    # vstat 每 2 秒上报一次窗口值，这里一直读到累计值与发送数吻合为止
    vs = None
    deadline = time.time() + 14.0
    while time.time() < deadline:
        m = recv_until(hw, "vstat", max(0.5, deadline - time.time()))
        if m is None:
            continue
        vs = m
        if m["total_fwd"] + m["total_drop"] >= n:
            break
    total = (vs["total_fwd"] + vs["total_drop"]) if vs else -1
    ok("视频帧统计守恒", total == n, f"sent={n} got={got} fwd={vs and vs['total_fwd']} drop={vs and vs['total_drop']} send={send_s:.2f}s")
    ok("慢端自动丢帧", bool(vs) and vs["total_drop"] > 0 and got < n)

    # ---- 5. 离线与解除配对 ----
    hw.close()
    p = recv_until(cw, "presence")
    ok("对端下线通知", bool(p) and p["online"] is False)
    cw.send(json.dumps({"t": "req", "id": 8}))
    ok("对端不在线时回 peer_offline", recv_until(cw, "peer_offline") is not None)
    hw = open_ws("/ws?ch=ctl", token=htoken)
    recv_until(hw, "welcome")
    st, u = post("/unpair", {}, token=ctl["token"])
    ok("解除配对", st == 200 and u.get("ok") is True)
    un = recv_until(hw, "unpaired")
    ok("对端收到 unpaired", bool(un) and un["by"] == "controller")
    st, _ = post("/unpair", {}, token=htoken)
    ok("解除后令牌失效", st == 401, st)
    for w in (cw, hw, hv, cv):
        try:
            w.close()
        except Exception:
            pass

    print()
    if FAILED:
        print("FAILED: " + ", ".join(FAILED))
        sys.exit(1)
    print("ALL PASS")


if __name__ == "__main__":
    main()
