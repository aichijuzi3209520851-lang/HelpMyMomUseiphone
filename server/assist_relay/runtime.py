"""进程级共享状态与后台循环。

handlers 与 turn 通过 `runtime.X` 访问状态，而不是 `from .runtime import X`：
测试需要整体替换 Store、清空 PAIRS / PENDING，绑定名字会让替换只在一个模块里生效。
"""

import asyncio
import logging
import time

from . import config
from .ratelimit import RateLimiter
from .session import Pair
from .store import Store

log = logging.getLogger("assist")

# ---- 共享状态 ----
STORE: Store | None = None
PAIRS: dict = {}          # pair_id -> Pair
PENDING: dict = {}        # 配对码 -> 等待领取的连接
RATE = RateLimiter()
TUNNELS: dict = {}        # 设备号 -> 该设备当前打开的 TURN 隧道


def init_store(path: str) -> Store:
    """入口调用一次；测试可以直接给 STORE 赋值绕过。"""
    global STORE
    STORE = Store(path)
    return STORE


# ---- 请求辅助（handlers 与 turn 都要用） ----

def bearer(request) -> str:
    """取出 Authorization: Bearer <token> 里的令牌。"""
    auth = request.headers.get("Authorization", "")
    if auth[:7].lower() == "bearer ":
        return auth[7:].strip()
    return ""


def client_ip(request) -> str:
    """来源 IP。

    服务只监听 127.0.0.1，X-Real-IP 由本机 nginx 写入，可以信任。
    """
    return request.headers.get("X-Real-IP") or request.remote or "unknown"


# ---- 后台循环 ----

async def vstat_loop() -> None:
    """每 VSTAT_INTERVAL 秒向发送端上报一次转发与丢帧统计。"""
    while True:
        await asyncio.sleep(config.VSTAT_INTERVAL)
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


async def collect_garbage() -> None:
    """清理过期配对码、过期限流记录和长时间无连接的会话对象。"""
    STORE.gc()
    RATE.gc()
    now = time.monotonic()
    for key, pair in list(PAIRS.items()):
        if pair.disconnected_at is not None and now - pair.disconnected_at >= config.PAIR_IDLE_SECONDS:
            PAIRS.pop(key, None)
            await pair.close()


async def gc_loop() -> None:
    """清理循环。间隔取 GC_INTERVAL 而不是 1 秒：PAIR_IDLE_SECONDS 是 60，15 秒粒度足够。"""
    while True:
        await asyncio.sleep(config.GC_INTERVAL)
        try:
            await collect_garbage()
        except Exception:
            log.exception("gc failed")
