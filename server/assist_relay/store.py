"""设备令牌与配对码的持久化。

只存令牌的 SHA-256，不存令牌本身；不落盘任何画面或笔迹。
单连接 + WAL：aiohttp 是单线程事件循环，所有请求串行访问同一个 sqlite 连接，
不引入锁；WAL 让备份（sqlite3 .backup）不必阻塞写入。
"""

import hashlib
import secrets
import sqlite3
import time

from . import config


class Store:
    """设备表与配对码表。"""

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
        """为被协助端分配配对码与设备记录。配对码冲突时重试。"""
        now = int(time.time())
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
                    "INSERT INTO pair_codes VALUES(?,?,?)",
                    (code, pair_id, now + config.PAIR_TTL),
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
        """协助端凭配对码领取：配对码一次性作废，并为协助端建设备记录。"""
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
        """解除配对：双方令牌立即失效。"""
        self.db.execute("DELETE FROM devices WHERE pair_id=?", (pair_id,))
        self.db.execute("DELETE FROM pair_codes WHERE pair_id=?", (pair_id,))
        self.db.commit()

    def cancel_pending(self, pair_id: str):
        """撤销一个还没被领取的配对。

        只有在协助端尚未领取时才删设备记录，避免"领取"与"连接关闭"并发时误删已配对设备。
        """
        self.db.execute(
            "DELETE FROM devices WHERE pair_id=? AND role='helpee' AND NOT EXISTS("
            "SELECT 1 FROM devices d2 WHERE d2.pair_id=? AND d2.role='controller')",
            (pair_id, pair_id),
        )
        self.db.execute("DELETE FROM pair_codes WHERE pair_id=?", (pair_id,))
        self.db.commit()

    def gc(self):
        """清理过期的配对码及其未领取的设备记录。

        用两条批量语句完成，不逐行 cancel_pending：过期配对码可能堆积，
        逐行删会把它变成 N+1 次查询。
        """
        now = int(time.time())
        self.db.execute(
            "DELETE FROM devices WHERE role='helpee' AND pair_id IN ("
            "  SELECT pair_id FROM pair_codes WHERE expires_at <= ?"
            ") AND pair_id NOT IN (SELECT pair_id FROM devices WHERE role='controller')",
            (now,),
        )
        self.db.execute("DELETE FROM pair_codes WHERE expires_at <= ?", (now,))
        self.db.commit()
