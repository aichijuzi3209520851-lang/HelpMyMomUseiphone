"""配对码领取失败的限流。

按来源 IP 统计窗口内的失败次数，防止暴力枚举 6 位配对码。
只保留最近 CLAIM_WINDOW 秒内的失败时间戳，gc() 负责丢弃过期条目。
"""

import time

from . import config


class RateLimiter:
    def __init__(self):
        self.fails: dict[str, list[float]] = {}

    def ok(self, ip: str) -> bool:
        """窗口内失败次数未超限时返回 True。"""
        now = time.monotonic()
        ts = [t for t in self.fails.get(ip, []) if now - t < config.CLAIM_WINDOW]
        self.fails[ip] = ts
        return len(ts) < config.CLAIM_MAX_FAIL

    def fail(self, ip: str) -> None:
        self.fails.setdefault(ip, []).append(time.monotonic())

    def gc(self) -> None:
        """整体重建一次，丢掉窗口内没有失败记录的来源。"""
        now = time.monotonic()
        self.fails = {
            ip: kept
            for ip, ts in self.fails.items()
            if (kept := [t for t in ts if now - t < config.CLAIM_WINDOW])
        }
