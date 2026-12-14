"""HTTP 与 WebSocket 处理函数。

只做协议校验与转发，不解释消息语义，也不落盘任何画面或笔迹。
共享状态一律通过 runtime 访问，方便测试整体替换。
"""

import asyncio
import json
import logging
import time
from urllib.parse import unquote_plus

from aiohttp import WSMsgType, web

from . import config, runtime, turn
from .protocol import ALLOWED_TYPES, SERVER_TYPES, SESSION_TYPES, dumps, now_ms, valid_sid
from .session import Conn, Pair

log = logging.getLogger("assist")


def public(dev) -> dict:
    """下发给对端的设备公开信息（不含令牌）。"""
    return {"id": dev["id"], "role": dev["role"], "name": dev["name"]}


async def health(request):
    """自检接口。部署脚本和监控用它确认进程活着。"""
    return web.json_response({
        "ok": True,
        "pairs": len(runtime.PAIRS),
        "pending": len(runtime.PENDING),
        "ts": now_ms(),
    })


async def pair_ws(request):
    """被协助端：申请配对码并等待协助端领取。"""
    ip = runtime.client_ip(request)
    mine = sum(1 for p in runtime.PENDING.values() if p["ip"] == ip)
    if mine >= config.MAX_PENDING_PER_IP:
        return web.json_response({"error": "too_many_pending"}, status=429)
    # 客户端用 URL 编码传设备名（HTTP 头不能放非 ASCII）
    name = unquote_plus(request.headers.get("X-Device-Name") or "对方手机").strip()[:32]
    ws = web.WebSocketResponse(heartbeat=25, max_msg_size=config.CTL_LIMIT, compress=False)
    await ws.prepare(request)
    code, dev = runtime.STORE.create_pending(name)
    pending = runtime.PENDING[code] = {"ws": ws, "dev": dev, "ip": ip, "claimed": False}

    async def expire():
        await asyncio.sleep(config.PAIR_TTL)
        if runtime.PENDING.get(code) is pending and not pending["claimed"]:
            runtime.STORE.cancel_pending(dev["pair_id"])
            await ws.send_json({"t": "pair_expired"})
            await ws.close(code=1000, message=b"expired")

    expiration = asyncio.create_task(expire())
    log.info("pair code issued")
    await ws.send_str(dumps({"t": "pair_code", "code": code, "expires": config.PAIR_TTL}))
    try:
        async for msg in ws:
            if msg.type in (WSMsgType.CLOSE, WSMsgType.CLOSING, WSMsgType.CLOSED):
                break
    finally:
        pend = runtime.PENDING.pop(code, None)
        expiration.cancel()
        if pend is not None and not pend["claimed"]:
            runtime.STORE.cancel_pending(dev["pair_id"])
            log.info("unclaimed pairing cancelled")
        await asyncio.gather(expiration, return_exceptions=True)
    return ws


async def claim(request):
    """协助端：凭配对码领取双方令牌。"""
    ip = runtime.client_ip(request)
    if not runtime.RATE.ok(ip):
        return web.json_response({"error": "too_many_attempts"}, status=429)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"error": "bad_json"}, status=400)
    code = str(body.get("code", "")).strip()
    name = (str(body.get("name") or "协助者")).strip()[:32]
    if len(code) != 6 or not code.isdigit():
        runtime.RATE.fail(ip)
        return web.json_response({"error": "bad_code"}, status=400)
    res = runtime.STORE.claim(code, name)
    if not res:
        runtime.RATE.fail(ip)
        return web.json_response({"error": "invalid_or_expired"}, status=404)
    pend = runtime.PENDING.pop(code, None)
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
    """任一端：解除配对，双方令牌立即失效并断开所有通道。"""
    dev = runtime.STORE.by_token(runtime.bearer(request))
    if not dev:
        return web.json_response({"error": "unauthorized"}, status=401)
    peer = runtime.STORE.peer_of(dev)
    pair = runtime.PAIRS.pop(dev["pair_id"], None)
    runtime.STORE.drop_pair(dev["pair_id"])
    for member in (dev, peer):
        if member:
            for tunnel in list(runtime.TUNNELS.get(member["id"], ())):
                await tunnel.close(code=4003)
    if pair is not None:
        for role in Pair.ROLES:
            c = pair.ctl[role]
            if c is not None:
                await c.send_text({"t": "unpaired", "by": dev["role"]})
        await pair.close()
    log.info("unpaired by=%s", dev["role"])
    return web.json_response({"ok": True, "peer": public(peer) if peer else None})


async def ws_handler(request):
    """已配对设备的转发通道。ch=ctl（文本 JSON）或 ch=video（二进制帧）。"""
    channel = request.query.get("ch", "ctl")
    if channel not in ("ctl", "video"):
        return web.json_response({"error": "bad_channel"}, status=400)
    dev = runtime.STORE.by_token(runtime.bearer(request))
    if not dev:
        return web.json_response({"error": "unauthorized"}, status=401)
    peer = runtime.STORE.peer_of(dev)
    if not peer:
        return web.json_response({"error": "unpaired"}, status=403)

    try:
        protocol = int(request.headers.get("X-Assist-Protocol", "1"))
        sid = int(request.query.get("sid", "0"))
    except ValueError:
        return web.json_response({"error": "bad_protocol"}, status=400)
    if protocol not in (1, 2) or (channel == "video" and protocol == 2 and not valid_sid(sid)):
        return web.json_response({"error": "bad_protocol_or_sid"}, status=400)

    ws = web.WebSocketResponse(
        heartbeat=25,
        max_msg_size=config.CTL_LIMIT if channel == "ctl" else config.VIDEO_LIMIT,
        compress=False,
    )
    await ws.prepare(request)

    pair = runtime.PAIRS.get(dev["pair_id"])
    if pair is None:
        pair = runtime.PAIRS[dev["pair_id"]] = Pair(dev["pair_id"])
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
        # 同设备新连接顶替旧连接：旧连接用 4002 关闭，客户端据此区分"被顶替"与"网络断开"
        try:
            await old.ws.close(code=4002, message=b"replaced")
        except Exception:
            pass
    log.info("connect role=%s ch=%s", role, channel)

    if channel == "ctl":
        await conn.send_text({
            "t": "welcome",
            "self": dict(public(dev), protocol=protocol),
            "peer": dict(public(peer), online=pair.online(other),
                         protocol=pair.ctl[other].protocol if pair.ctl[other] else 1),
            "srv": now_ms(),
        })
        pconn = pair.ctl[other]
        if pconn is not None:
            await pconn.send_text(dict(public(dev), t="presence", online=True, protocol=protocol))

    try:
        async for msg in ws:
            if msg.type == WSMsgType.TEXT:
                # 视频通道不接受文本；被顶替的旧连接的消息一律丢弃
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
                # 服务端专用类型和越权类型直接丢弃，不回错误，避免给伪造者反馈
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
                    # 只在真正要走 WebRTC 时才签发 TURN 凭据，签给发起请求的那一侧
                    obj["turn"] = turn.turn_credentials(pconn.id)
                await pconn.send_text(obj)
            elif msg.type == WSMsgType.BINARY:
                # 只有被协助端能出帧；协助端发来的二进制一律丢弃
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
