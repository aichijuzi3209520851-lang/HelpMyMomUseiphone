#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
远程协助中转（relay）。

职责：
  * 配对：被协助端出示 6 位配对码，协助端凭码领取双方长期令牌；
  * 转发：同一对设备之间转发
        - 控制通道（文本 JSON，笔迹/信令走这里，有序可靠）；
        - 视频通道（二进制帧，只保留最新一帧，慢端自动丢帧）；
  * 不落盘任何画面或笔迹，只保存设备令牌哈希。

部署：nginx 443 -> /assist -> 127.0.0.1:9100；systemd 托管。
环境变量：ASSIST_HOST / ASSIST_PORT / ASSIST_DB
"""
import asyncio
import hmac
import base64
from pathlib import Path
import hashlib
import json
import logging
import os
import secrets
import sqlite3
import time

from urllib.parse import unquote_plus

from aiohttp import WSMsgType, web

HOST = os.environ.get("ASSIST_HOST", "127.0.0.1")
PORT = int(os.environ.get("ASSIST_PORT", "9100"))
DB_PATH = os.environ.get("ASSIST_DB", "/opt/assist/assist.db")

PAIR_TTL = 600           # 配对码有效期（秒）
CLAIM_WINDOW = 600       # 领取失败计数窗口（秒）
CLAIM_MAX_FAIL = 10      # 窗口内单个来源最多失败次数
MAX_PENDING_PER_IP = 6   # 单个来源同时等待配对的上限
CTL_LIMIT = 64 * 1024
VIDEO_LIMIT = 2 * 1024 * 1024
PAIR_IDLE_SECONDS = 60
VSTAT_INTERVAL = 2.0     # 视频转发统计上报间隔（秒）

log = logging.getLogger("assist")
BG_TASKS = web.AppKey("bg_tasks", list)

# 这些类型由服务端自己处理/生成，客户端发来的一律丢弃，避免伪造
SERVER_TYPES = {
    "ping", "pong", "vstat", "presence", "welcome",
    "pair_code", "pair_done", "pair_expired", "unpaired", "peer_offline",
}


COMMON_TYPES = {"rtc", "end", "ended", "state_sync"}
ALLOWED_TYPES = {
    "controller": COMMON_TYPES | {"req", "req_cancel", "ink", "ink_clear", "ink_undo", "ink_persist", "ptr", "quality", "echo", "perm_fix"},
    "helpee": COMMON_TYPES | {"accept", "decline", "ready", "resume_want", "meta", "perms", "echo_back"},
}
SESSION_TYPES = set.union(*ALLOWED_TYPES.values()) - {"perms", "perm_fix", "echo", "echo_back", "resume_want"}


def valid_sid(value):
    return type(value) is int and 0 < value <= 9223372036854775807


def now_ms() -> int:
    return int(time.time() * 1000)


def dumps(obj) -> str:
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


class Store:
    """设备与配对码的持久化（只存令牌哈希）。"""

    def __init__(self, path: str):
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=NORMAL")
        self.db.executescript(
            """
            CREATE TABLE IF NOT EXISTS devices(
                id TEXT PRIMARY KEY,
                token_sha TEXT UNIQUE NOT NULL,
                role TEXT NOT NULL,
                pair_id TEXT NOT NULL,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS pair_codes(
                code TEXT PRIMARY KEY,
                pair_id TEXT NOT NULL,
                expires_at INTEGER NOT NULL
            );
            """
        )
        self.db.commit()

    @staticmethod
    def sha(token: str) -> str:
        return hashlib.sha256(token.encode("utf-8")).hexdigest()

    def create_pending(self, name: str):
        now = int(time.time())
        self.gc()
        for _ in range(20):
            pair_id = secrets.token_hex(8)
            dev_id = secrets.token_hex(8)
            token = secrets.token_urlsafe(32)
            code = f"{secrets.randbelow(1000000):06d}"
            try:
                self.db.execute(
                    "INSERT INTO devices VALUES(?,?,?,?,?,?)",
                    (dev_id, self.sha(token), "helpee", pair_id, name, now),
                )
                self.db.execute(
                    "INSERT INTO pair_codes VALUES(?,?,?)", (code, pair_id, now + PAIR_TTL)
                )
            except sqlite3.IntegrityError:
                self.db.rollback()
                continue
            self.db.commit()
            dev = {"id": dev_id, "token": token, "role": "helpee",
                   "pair_id": pair_id, "name": name}
            return code, dev
        raise RuntimeError("cannot allocate pair code")

    def claim(self, code: str, name: str):
        now = int(time.time())
        row = self.db.execute(
            "SELECT pair_id, expires_at FROM pair_codes WHERE code=?", (code,)
        ).fetchone()
        if not row or row["expires_at"] <= now:
            return None
        pair_id = row["pair_id"]
        helpee = self.db.execute(
            "SELECT id, role, name FROM devices WHERE pair_id=? AND role='helpee'",
            (pair_id,),
        ).fetchone()
        if not helpee:
            self.db.execute("DELETE FROM pair_codes WHERE code=?", (code,))
            self.db.commit()
            return None
        self.db.execute("DELETE FROM pair_codes WHERE code=?", (code,))
        dev_id = secrets.token_hex(8)
        token = secrets.token_urlsafe(32)
        self.db.execute(
            "INSERT INTO devices VALUES(?,?,?,?,?,?)",
            (dev_id, self.sha(token), "controller", pair_id, name, now),
        )
        self.db.commit()
        return {
            "pair_id": pair_id,
            "controller": {"id": dev_id, "token": token, "role": "controller", "name": name},
            "helpee": {"id": helpee["id"], "role": "helpee", "name": helpee["name"]},
        }

    def by_token(self, token: str):
        if not token:
            return None
        return self.db.execute(
            "SELECT * FROM devices WHERE token_sha=?", (self.sha(token),)
        ).fetchone()

    def peer_of(self, dev):
        return self.db.execute(
            "SELECT * FROM devices WHERE pair_id=? AND id<>?", (dev["pair_id"], dev["id"])
        ).fetchone()

    def drop_pair(self, pair_id: str):
        self.db.execute("DELETE FROM devices WHERE pair_id=?", (pair_id,))
        self.db.execute("DELETE FROM pair_codes WHERE pair_id=?", (pair_id,))
        self.db.commit()

    def cancel_pending(self, pair_id: str):
        # 只有在协助端尚未领取时才撤销；避免"领取"与"连接关闭"并发时误删已配对设备
        self.db.execute(
            "DELETE FROM devices WHERE pair_id=? AND role='helpee' AND NOT EXISTS("
            "SELECT 1 FROM devices d2 WHERE d2.pair_id=? AND d2.role='controller')",
            (pair_id, pair_id),
        )
        self.db.execute("DELETE FROM pair_codes WHERE pair_id=?", (pair_id,))
        self.db.commit()

    def gc(self):
        rows = self.db.execute("SELECT pair_id FROM pair_codes WHERE expires_at <= ?", (int(time.time()),)).fetchall()
        for row in rows:
            self.cancel_pending(row["pair_id"])


class RateLimiter:
    def __init__(self):
        self.fails = {}

    def ok(self, ip: str) -> bool:
        now = time.monotonic()
        ts = [t for t in self.fails.get(ip, []) if now - t < CLAIM_WINDOW]
        self.fails[ip] = ts
        return len(ts) < CLAIM_MAX_FAIL

    def fail(self, ip: str):
        self.fails.setdefault(ip, []).append(time.monotonic())

    def gc(self):
        now = time.monotonic()
        self.fails = {ip: [t for t in ts if now - t < CLAIM_WINDOW] for ip, ts in self.fails.items() if any(now - t < CLAIM_WINDOW for t in ts)}


class Conn:
    """一个设备在某个通道上的连接。"""

    def __init__(self, dev, ws, protocol=1, sid=0):
        self.id = dev["id"]
        self.role = dev["role"]
        self.name = dev["name"]
        self.pair_id = dev["pair_id"]
        self.protocol = protocol
        self.sid = sid
        self.ws = ws
        self.lock = asyncio.Lock()

    async def send_text(self, obj) -> bool:
        data = dumps(obj)
        async with self.lock:
            if self.ws.closed:
                return False
            try:
                await self.ws.send_str(data)
                return True
            except Exception:
                return False

    async def send_bytes(self, data: bytes) -> bool:
        if self.ws.closed:
            return False
        try:
            await self.ws.send_bytes(data)
            return True
        except Exception:
            return False


class Pipe:
    """单向视频管道：永远只保留最新一帧，慢端到来时自动丢旧帧。"""

    def __init__(self):
        self.pending = None
        self.event = asyncio.Event()
        self.fwd = 0
        self.drop = 0
        self.w_fwd = 0
        self.w_drop = 0

    def clear(self):
        self.pending = None
        self.event.clear()

    def push(self, data: bytes, sender=None):
        if self.pending is not None:
            self.drop += 1
            self.w_drop += 1
        self.pending = (sender, data)
        self.event.set()

    async def run(self, get_receiver):
        while True:
            await self.event.wait()
            self.event.clear()
            while self.pending is not None:
                (sender, data), self.pending = self.pending, None
                recv = get_receiver(sender)
                if recv is None or not await recv.send_bytes(data):
                    self.drop += 1
                    self.w_drop += 1
                    continue
                self.fwd += 1
                self.w_fwd += 1


class Pair:
    ROLES = ("controller", "helpee")

    def __init__(self, pair_id: str):
        self.id = pair_id
        self.disconnected_at = None
        self.ctl = {"controller": None, "helpee": None}
        self.video = {"controller": None, "helpee": None}
        self.pipe = {"controller": Pipe(), "helpee": Pipe()}
        self.tasks = [
            asyncio.create_task(self.pipe["controller"].run(lambda sender: self.receiver("controller", sender))),
            asyncio.create_task(self.pipe["helpee"].run(lambda sender: self.receiver("helpee", sender))),
        ]

    def receiver(self, role, sender):
        if sender is not None and self.video[role] is not sender:
            return None
        receiver = self.video[self.other(role)]
        if receiver is None or sender is None:
            return None
        if sender.protocol != receiver.protocol:
            return None
        if sender.protocol >= 2 and sender.sid != receiver.sid:
            return None
        return receiver

    def clear_frames(self):
        for pipe in self.pipe.values():
            pipe.clear()

    def other(self, role: str) -> str:
        return "helpee" if role == "controller" else "controller"

    def online(self, role: str) -> bool:
        c = self.ctl[role]
        return c is not None and not c.ws.closed

    async def close(self):
        for t in self.tasks:
            t.cancel()
        self.clear_frames()
        await asyncio.gather(*self.tasks, return_exceptions=True)
        for slot in (self.ctl, self.video):
            for c in slot.values():
                if c is not None:
                    try:
                        await c.ws.close(code=4003, message=b"unpaired")
                    except Exception:
                        pass


STORE: Store
PAIRS: dict = {}
PENDING: dict = {}
RATE = RateLimiter()


def bearer(request) -> str:
    auth = request.headers.get("Authorization", "")
    if auth[:7].lower() == "bearer ":
        return auth[7:].strip()
    return ""


def client_ip(request) -> str:
    # 只监听 127.0.0.1，X-Real-IP 由本机 nginx 写入，可以信任
    return request.headers.get("X-Real-IP") or request.remote or "unknown"


def public(dev) -> dict:
    return {"id": dev["id"], "role": dev["role"], "name": dev["name"]}


async def health(request):
    return web.json_response({
        "ok": True,
        "pairs": len(PAIRS),
        "pending": len(PENDING),
        "ts": now_ms(),
    })


async def pair_ws(request):
    """被协助端：申请配对码并等待领取。"""
    ip = client_ip(request)
    mine = sum(1 for p in PENDING.values() if p["ip"] == ip)
    if mine >= MAX_PENDING_PER_IP:
        return web.json_response({"error": "too_many_pending"}, status=429)
    # 客户端用 URL 编码传设备名（HTTP 头不能放非 ASCII）
    name = unquote_plus(request.headers.get("X-Device-Name") or "对方手机").strip()[:32]
    ws = web.WebSocketResponse(heartbeat=25, max_msg_size=CTL_LIMIT, compress=False)
    await ws.prepare(request)
    code, dev = STORE.create_pending(name)
    pending = PENDING[code] = {"ws": ws, "dev": dev, "ip": ip, "claimed": False}
    async def expire():
        await asyncio.sleep(PAIR_TTL)
        if PENDING.get(code) is pending and not pending["claimed"]:
            STORE.cancel_pending(dev["pair_id"])
            await ws.send_json({"t": "pair_expired"})
            await ws.close(code=1000, message=b"expired")
    expiration = asyncio.create_task(expire())
    log.info("pair code issued")
    await ws.send_str(dumps({"t": "pair_code", "code": code, "expires": PAIR_TTL}))
    try:
        async for msg in ws:
            if msg.type in (WSMsgType.CLOSE, WSMsgType.CLOSING, WSMsgType.CLOSED):
                break
    finally:
        pend = PENDING.pop(code, None)
        expiration.cancel()
        if pend is not None and not pend["claimed"]:
            STORE.cancel_pending(dev["pair_id"])
            log.info("unclaimed pairing cancelled")
        await asyncio.gather(expiration, return_exceptions=True)
    return ws


async def claim(request):
    """协助端：凭配对码领取双方令牌。"""
    ip = client_ip(request)
    if not RATE.ok(ip):
        return web.json_response({"error": "too_many_attempts"}, status=429)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "bad_json"}, status=400)
    code = str(body.get("code", "")).strip()
    name = (str(body.get("name") or "协助者")).strip()[:32]
    if len(code) != 6 or not code.isdigit():
        RATE.fail(ip)
        return web.json_response({"error": "bad_code"}, status=400)
    res = STORE.claim(code, name)
    if not res:
        RATE.fail(ip)
        return web.json_response({"error": "invalid_or_expired"}, status=404)
    pend = PENDING.pop(code, None)
    if pend is not None:
        pend["claimed"] = True
        await pend["ws"].send_str(dumps({
            "t": "pair_done",
            "token": pend["dev"]["token"],
            "self": {"id": pend["dev"]["id"], "role": "helpee", "name": pend["dev"]["name"]},
            "peer": {"id": res["controller"]["id"], "role": "controller", "name": name},
        }))
        try:
            await pend["ws"].close(code=1000, message=b"paired")
        except Exception:
            pass
    log.info("pair claimed")
    return web.json_response({
        "token": res["controller"]["token"],
        "self": {"id": res["controller"]["id"], "role": "controller", "name": name},
        "peer": {"id": res["helpee"]["id"], "role": "helpee", "name": res["helpee"]["name"]},
    })


async def unpair(request):
    dev = STORE.by_token(bearer(request))
    if not dev:
        return web.json_response({"error": "unauthorized"}, status=401)
    peer = STORE.peer_of(dev)
    pair = PAIRS.pop(dev["pair_id"], None)
    STORE.drop_pair(dev["pair_id"])
    for member in (dev, peer):
        if member:
            for tunnel in list(TUNNELS.get(member["id"], ())):
                await tunnel.close(code=4003)
    if pair is not None:
        for role in Pair.ROLES:
            c = pair.ctl[role]
            if c is not None:
                await c.send_text({"t": "unpaired", "by": dev["role"]})
        await pair.close()
    log.info("unpaired by=%s", dev["role"])
    return web.json_response({"ok": True, "peer": public(peer) if peer else None})


TURN_SOCKET = "/run/assist-turn.sock"
TURN_CONFIG = Path("/opt/assist/turn.conf")
TUNNELS = {}


def turn_credentials(device_id):
    if not TURN_CONFIG.exists():
        return None
    secret = next(line.split("=", 1)[1] for line in TURN_CONFIG.read_text().splitlines()
                  if line.startswith("static-auth-secret="))
    username = f"{int(time.time()) + 21600}:{device_id}"
    key = hmac.digest(secret.encode(), username.encode(), "sha1")
    return {"user": username, "password": base64.b64encode(key).decode()}


async def turn_tunnel(request):
    dev = STORE.by_token(bearer(request))
    if not dev:
        raise web.HTTPUnauthorized()
    pair = PAIRS.get(dev["pair_id"])
    if not pair or not pair.online(dev["role"]) or not pair.online(pair.other(dev["role"])):
        raise web.HTTPForbidden()
    active = TUNNELS.setdefault(dev["id"], set())
    if len(active) >= 6:
        raise web.HTTPTooManyRequests()
    ws = web.WebSocketResponse(heartbeat=20, max_msg_size=65536, compress=False)
    active.add(ws)
    writer = None
    tasks = []
    try:
        reader, writer = await asyncio.open_unix_connection(TURN_SOCKET)
        await ws.prepare(request)

        async def upload():
            async for msg in ws:
                if msg.type != WSMsgType.BINARY:
                    break
                writer.write(msg.data)
                await writer.drain()

        async def download():
            while data := await reader.read(16384):
                await ws.send_bytes(data)

        tasks = [asyncio.create_task(upload()), asyncio.create_task(download())]
        await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
    finally:
        active.discard(ws)
        if not active:
            TUNNELS.pop(dev["id"], None)
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        if writer:
            writer.close()
    return ws


async def ws_handler(request):
    """已配对设备的转发通道。ch=ctl（文本）或 ch=video（二进制）。"""
    channel = request.query.get("ch", "ctl")
    if channel not in ("ctl", "video"):
        return web.json_response({"error": "bad_channel"}, status=400)
    dev = STORE.by_token(bearer(request))
    if not dev:
        return web.json_response({"error": "unauthorized"}, status=401)
    peer = STORE.peer_of(dev)
    if not peer:
        return web.json_response({"error": "unpaired"}, status=403)

    try:
        protocol = int(request.headers.get("X-Assist-Protocol", "1"))
        sid = int(request.query.get("sid", "0"))
    except ValueError:
        return web.json_response({"error": "bad_protocol"}, status=400)
    if protocol not in (1, 2) or (channel == "video" and protocol == 2 and not valid_sid(sid)):
        return web.json_response({"error": "bad_protocol_or_sid"}, status=400)
    ws = web.WebSocketResponse(heartbeat=25, max_msg_size=CTL_LIMIT if channel == "ctl" else VIDEO_LIMIT, compress=False)
    await ws.prepare(request)
    pair = PAIRS.get(dev["pair_id"])
    if pair is None:
        pair = PAIRS[dev["pair_id"]] = Pair(dev["pair_id"])
    role = dev["role"]
    other = pair.other(role)
    conn = Conn(dev, ws, protocol, sid)
    pair.disconnected_at = None
    if channel == "video":
        pair.clear_frames()
    slot = pair.ctl if channel == "ctl" else pair.video
    old = slot[role]
    slot[role] = conn
    if old is not None:
        try:
            await old.ws.close(code=4002, message=b"replaced")
        except Exception:
            pass
    log.info("connect role=%s ch=%s", role, channel)

    if channel == "ctl":
        await conn.send_text({
            "t": "welcome",
            "self": dict(public(dev), protocol=protocol),
            "peer": dict(public(peer), online=pair.online(other), protocol=pair.ctl[other].protocol if pair.ctl[other] else 1),
            "srv": now_ms(),
        })
        pconn = pair.ctl[other]
        if pconn is not None:
            await pconn.send_text(dict(public(dev), t="presence", online=True, protocol=protocol))

    try:
        async for msg in ws:
            if msg.type == WSMsgType.TEXT:
                if channel != "ctl" or slot.get(role) is not conn:
                    continue
                try:
                    obj = json.loads(msg.data)
                except Exception:
                    continue
                if not isinstance(obj, dict):
                    continue
                t = obj.get("t")
                if t == "ping":
                    await conn.send_text({"t": "pong", "ts": obj.get("ts"), "srv": now_ms()})
                    continue
                if t in SERVER_TYPES or t not in ALLOWED_TYPES[role]:
                    continue
                if protocol == 2 and t in SESSION_TYPES:
                    idle_sync = t == "state_sync" and obj.get("sid") == 0 and obj.get("stage") == "IDLE"
                    if not idle_sync and not valid_sid(obj.get("sid")):
                        continue
                if t in {"end", "ended"}:
                    pair.clear_frames()
                pconn = pair.ctl[other]
                if pconn is None:
                    if t == "req":
                        await conn.send_text({"t": "peer_offline"})
                    continue
                if t in {"req", "accept"} and obj.get("rtc") is True:
                    obj["turn"] = turn_credentials(pconn.id)
                obj["_from"] = dev["id"]
                await pconn.send_text(obj)
            elif msg.type == WSMsgType.BINARY:
                if channel == "video" and role == "helpee" and slot.get(role) is conn:
                    pair.pipe[role].push(msg.data, conn)
            elif msg.type in (WSMsgType.CLOSE, WSMsgType.CLOSING, WSMsgType.CLOSED):
                break
    finally:
        was_current = slot.get(role) is conn
        if was_current:
            slot[role] = None
            if channel == "video":
                pair.clear_frames()
            if all(c is None for slot_ in (pair.ctl, pair.video) for c in slot_.values()):
                pair.disconnected_at = time.monotonic()
        log.info("disconnect role=%s ch=%s", role, channel)
        # 对端断开也要通知（此时本连接的 ws 通常已经处于关闭状态）
        if channel == "ctl" and was_current:
            pconn = pair.ctl[other]
            if pconn is not None:
                await pconn.send_text(dict(public(dev), t="presence", online=False, protocol=protocol))
    return ws


async def vstat_loop():
    while True:
        await asyncio.sleep(VSTAT_INTERVAL)
        for pair in list(PAIRS.values()):
            for role in Pair.ROLES:
                p = pair.pipe[role]
                if not (p.w_fwd or p.w_drop):
                    continue
                sender = pair.ctl[role]
                if sender is not None:
                    await sender.send_text({
                        "t": "vstat",
                        "fwd": p.w_fwd,
                        "drop": p.w_drop,
                        "total_fwd": p.fwd,
                        "total_drop": p.drop,
                    })
                p.w_fwd = p.w_drop = 0


async def collect_garbage():
    STORE.gc()
    RATE.gc()
    now = time.monotonic()
    for key, pair in list(PAIRS.items()):
        if pair.disconnected_at is not None and now - pair.disconnected_at >= PAIR_IDLE_SECONDS:
            PAIRS.pop(key, None)
            await pair.close()


async def gc_loop():
    while True:
        await asyncio.sleep(1)
        try:
            await collect_garbage()
        except Exception:
            log.exception("gc failed")


async def on_startup(app):
    app[BG_TASKS] = [asyncio.create_task(vstat_loop()), asyncio.create_task(gc_loop())]


async def on_cleanup(app):
    for t in app.get(BG_TASKS, []):
        t.cancel()
    await asyncio.gather(*app.get(BG_TASKS, []), return_exceptions=True)
    for pair in list(PAIRS.values()):
        await pair.close()
    PAIRS.clear()


def make_app() -> web.Application:
    app = web.Application(client_max_size=CTL_LIMIT)
    # 注意：不能用 add_get（它会顺带注册 HEAD，和 WebSocket 握手冲突）
    app.router.add_route("GET", "/assist/health", health)
    app.router.add_route("GET", "/assist/pair", pair_ws)
    app.router.add_route("GET", "/assist/ws", ws_handler)
    app.router.add_route("GET", "/assist/turn", turn_tunnel)
    app.router.add_post("/assist/pair/claim", claim)
    app.router.add_post("/assist/unpair", unpair)
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    return app


if __name__ == "__main__":
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(message)s",
    )
    STORE = Store(DB_PATH)
    log.info("assist relay listening on %s:%s db=%s", HOST, PORT, DB_PATH)
    web.run_app(make_app(), host=HOST, port=PORT, print=None, access_log=None)
