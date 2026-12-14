#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""远程协助中转服务入口。

实现拆分在 assist_relay 包里，本文件只负责日志配置与启动。

部署：nginx 443 -> /assist -> 127.0.0.1:9100；systemd 托管
（见 deploy/assist-relay.service，工作目录 /opt/assist）。
环境变量：ASSIST_HOST / ASSIST_PORT / ASSIST_DB。
"""

import logging

from assist_relay import app, config, runtime


def main() -> None:
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(message)s",
    )
    runtime.init_store(config.DB_PATH)
    logging.getLogger("assist").info(
        "assist relay listening on %s:%s db=%s", config.HOST, config.PORT, config.DB_PATH
    )
    app.run_app(host=config.HOST, port=config.PORT)


if __name__ == "__main__":
    main()
