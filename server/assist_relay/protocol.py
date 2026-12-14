"""控制通道的消息编码与校验。

服务端只转发、不解释消息内容，但必须挡住两类伪造：

* 客户端冒充服务端下发（welcome / presence / vstat …）——这些类型只允许服务端生成；
* 越权发送只属于另一角色的消息（协助端发 ready、被协助端发 ink …）。

字段名与 Android 端的 Proto.kt 保持一致，改动需要两端同步。
"""

import json
import time

# 这些类型由服务端自己处理或生成，客户端发来的一律丢弃
SERVER_TYPES = frozenset({
    "ping", "pong", "vstat", "presence", "welcome",
    "pair_code", "pair_done", "pair_expired", "unpaired", "peer_offline",
})

# 两个角色都可以发的类型
COMMON_TYPES = frozenset({"rtc", "end", "ended", "state_sync"})

# 每个角色允许发送的完整集合
ALLOWED_TYPES = {
    "controller": COMMON_TYPES | frozenset({
        "req", "req_cancel", "ink", "ink_clear", "ink_undo", "ink_persist",
        "ptr", "quality", "echo", "perm_fix",
    }),
    "helpee": COMMON_TYPES | frozenset({
        "accept", "decline", "ready", "resume_want", "meta", "perms", "echo_back",
    }),
}

# 协议 2 起必须带合法会话号的消息。perms / perm_fix / echo / echo_back / resume_want
# 在会话建立前就要能发，所以不要求 sid。
SESSION_TYPES = frozenset().union(*ALLOWED_TYPES.values()) - frozenset({
    "perms", "perm_fix", "echo", "echo_back", "resume_want",
})


def valid_sid(value) -> bool:
    """会话号必须是正的 64 位整数。

    刻意用 `type(value) is int` 而不是 isinstance：JSON 里的 true/false 是 bool，
    而 bool 是 int 的子类，isinstance(True, int) 会放行。
    """
    return type(value) is int and 0 < value <= 9223372036854775807


def dumps(obj) -> str:
    """紧凑 JSON，不转义中文。"""
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


def now_ms() -> int:
    """服务端墙钟毫秒。客户端用它估算跨机时钟偏移。"""
    return int(time.time() * 1000)
