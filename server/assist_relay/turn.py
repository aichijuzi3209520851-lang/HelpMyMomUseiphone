"""TURN 短期凭据与 WebSocket 隧道。

设备通过 /assist/turn 把一条 WebSocket 桥接到本机 turnserver 的 Unix socket，
这样 turnserver 不需要暴露端口，也不持有设备令牌；凭据由本模块按 coturn 的
REST API 规则用 static-auth-secret 现场签发，turnserver 侧无需共享数据库。
"""

import asyncio
import base64
import hmac
import logging
import time

from aiohttp import WSMsgType, web

from . import config, runtime

log = logging.getLogger("assist")

# turn.conf 的解析结果。按 mtime 缓存：凭据在每次 req/accept 都要签发，
# 每次都读盘会把一次信令变成一次文件 IO。
_secret_cache: dict = {"mtime": None, "secret": None}


def _secret() -> str | None:
    """读取 turn.conf 里的 static-auth-secret；文件没变就不重复解析。"""
    try:
        mtime = config.TURN_CONFIG.stat().st_mtime
    except OSError:
        _secret_cache["mtime"] = None
        _secret_cache["secret"] = None
        return None
    if _secret_cache["mtime"] != mtime:
        secret = None
        for line in config.TURN_CONFIG.read_text().splitlines():
            if line.startswith("static-auth-secret="):
                secret = line.split("=", 1)[1]
                break
        _secret_cache["mtime"] = mtime
        _secret_cache["secret"] = secret
    return _secret_cache["secret"]


def turn_credentials(device_id: str) -> dict | None:
    """为 device_id 签发 TURN 短期凭据；没有配置 turnserver 时返回 None。

    用户名格式 `<过期时间戳>:<设备号>`，turnserver 用同一个 secret 校验。
    """
    secret = _secret()
    if not secret:
        return None
    username = f"{int(time.time()) + config.TURN_CREDENTIAL_TTL}:{device_id}"
    key = hmac.digest(secret.encode(), username.encode(), "sha1")
    return {"user": username, "password": base64.b64encode(key).decode()}


async def turn_tunnel(request):
    """把一条 WebSocket 双向桥接到本机 turnserver。

    只在双方控制通道都在线时放行；单个设备最多同时开 TURN_MAX_TUNNELS_PER_DEVICE 条隧道。
    """
    dev = runtime.STORE.by_token(runtime.bearer(request))
    if not dev:
        raise web.HTTPUnauthorized()
    pair = runtime.PAIRS.get(dev["pair_id"])
    if not pair or not pair.online(dev["role"]) or not pair.online(pair.other(dev["role"])):
        raise web.HTTPForbidden()
    active = runtime.TUNNELS.setdefault(dev["id"], set())
    if len(active) >= config.TURN_MAX_TUNNELS_PER_DEVICE:
        raise web.HTTPTooManyRequests()
    ws = web.WebSocketResponse(heartbeat=20, max_msg_size=65536, compress=False)
    active.add(ws)
    writer = None
    tasks = []
    try:
        reader, writer = await asyncio.open_unix_connection(config.TURN_SOCKET)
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
            runtime.TUNNELS.pop(dev["id"], None)
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        if writer:
            writer.close()
    return ws
