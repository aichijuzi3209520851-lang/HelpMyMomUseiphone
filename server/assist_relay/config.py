"""运行期配置：环境变量与资源上限。

部署时由 systemd 注入 ASSIST_HOST / ASSIST_PORT / ASSIST_DB（见 deploy/assist-relay.service）。
其余常量是协议时限与资源上限，客户端、nginx 配置和测试都依赖这里的取值，
改动前先确认两端行为是否需要同步。
"""

import os
from pathlib import Path

# ---- 监听与存储（由 systemd Environment 注入） ----
HOST = os.environ.get("ASSIST_HOST", "127.0.0.1")
PORT = int(os.environ.get("ASSIST_PORT", "9100"))
DB_PATH = os.environ.get("ASSIST_DB", "/opt/assist/assist.db")

# ---- 配对 ----
PAIR_TTL = 600           # 配对码有效期（秒）
CLAIM_WINDOW = 600       # 领取失败计数窗口（秒）
CLAIM_MAX_FAIL = 10      # 窗口内单个来源最多失败次数
MAX_PENDING_PER_IP = 6   # 单个来源同时等待配对的上限

# ---- 消息上限 ----
CTL_LIMIT = 64 * 1024            # 控制通道单条消息上限
VIDEO_LIMIT = 2 * 1024 * 1024    # 视频通道单帧上限

# ---- 后台循环 ----
PAIR_IDLE_SECONDS = 60   # 一对设备全部断开后保留会话对象的时长
VSTAT_INTERVAL = 2.0     # 视频转发统计上报间隔（秒）
GC_INTERVAL = 15.0       # 清理间隔（秒）；PAIR_IDLE_SECONDS 是 60，15 秒粒度足够

# ---- TURN ----
TURN_SOCKET = "/run/assist-turn.sock"          # 本机 turnserver 的 Unix socket
TURN_CONFIG = Path("/opt/assist/turn.conf")    # turnserver 配置，从中读取 static-auth-secret
TURN_CREDENTIAL_TTL = 21600                    # 短期凭据有效期（秒）
TURN_MAX_TUNNELS_PER_DEVICE = 6
