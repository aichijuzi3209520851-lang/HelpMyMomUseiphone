"""一对设备的会话：连接、单向视频管道与会话对象。

一个 Pair 对应一对已配对设备（一个 controller + 一个 helpee），持有四个槽位：
控制通道两个、视频通道两个。视频不走直连转发，而是经由单向 Pipe，
永远只保留最新一帧，慢端到来时自动丢旧帧。
"""

import asyncio

from .protocol import dumps


class Conn:
    """某个设备在某个通道上的一条 WebSocket 连接。"""

    def __init__(self, dev, ws, protocol: int = 1, sid: int = 0):
        self.id = dev["id"]
        self.role = dev["role"]
        self.name = dev["name"]
        self.pair_id = dev["pair_id"]
        self.protocol = protocol
        self.sid = sid
        self.ws = ws
        self.lock = asyncio.Lock()

    async def send_text(self, obj) -> bool:
        """发送一条控制消息。

        文本消息可能同时来自请求协程和对端状态通知，必须串行化，
        否则两条消息的帧可能交错。失败一律返回 False，调用方自己决定是否重试。
        """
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
        """发送一帧视频。

        不加锁：一条 Conn 的二进制只由它所属的那条 Pipe 任务发送，
        不会与自身并发；需要串行化的只有文本通道。
        """
        if self.ws.closed:
            return False
        try:
            await self.ws.send_bytes(data)
            return True
        except Exception:
            return False


class Pipe:
    """单向视频管道：永远只保留最新一帧。

    发送端把帧 push 进来；run() 任务把当前帧交给接收端。
    接收端慢的时候，新帧直接覆盖还没发出去的旧帧——宁可丢帧也不排队，
    否则弱网下延迟会无限累积。
    """

    def __init__(self):
        self.pending = None
        self.event = asyncio.Event()
        self.fwd = 0          # 累计转发
        self.drop = 0         # 累计丢弃
        self.w_fwd = 0        # 本统计窗口转发
        self.w_drop = 0       # 本统计窗口丢弃

    def clear(self) -> None:
        """清空待发帧。通道重建或会话结束时调用，避免旧画面落到新会话里。"""
        self.pending = None
        self.event.clear()

    def push(self, data: bytes, sender=None) -> None:
        if self.pending is not None:
            self.drop += 1
            self.w_drop += 1
        self.pending = (sender, data)
        self.event.set()

    async def run(self, get_receiver):
        """转发循环。get_receiver(sender) 返回当前可用的接收端，None 表示这一帧无处可去。"""
        while True:
            await self.event.wait()
            self.event.clear()
            # 内层循环不重新等待事件：push 期间产生的新帧要立刻接上，
            # 否则高帧率下会被 event.wait() 卡到下一次 set()。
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
    """一对设备的会话对象。"""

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

    def receiver(self, role: str, sender):
        """校验并返回 role 这一侧该把帧转发给谁。

        四道闸门：发送端仍是当前视频连接、接收端已连接、双方协议版本一致、
        协议 2 及以上的会话号一致。任何一条不满足都返回 None，这一帧直接丢弃。
        """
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

    def clear_frames(self) -> None:
        for pipe in self.pipe.values():
            pipe.clear()

    def other(self, role: str) -> str:
        return "helpee" if role == "controller" else "controller"

    def online(self, role: str) -> bool:
        c = self.ctl[role]
        return c is not None and not c.ws.closed

    async def close(self) -> None:
        """停止两条转发任务并关闭所有连接。"""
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
