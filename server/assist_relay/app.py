"""应用装配：路由注册、后台任务与启动入口。"""

import asyncio

from aiohttp import web

from . import config, handlers, runtime, turn

BG_TASKS = web.AppKey("bg_tasks", list)


async def on_startup(app: web.Application) -> None:
    app[BG_TASKS] = [
        asyncio.create_task(runtime.vstat_loop()),
        asyncio.create_task(runtime.gc_loop()),
    ]


async def on_cleanup(app: web.Application) -> None:
    for t in app.get(BG_TASKS, []):
        t.cancel()
    await asyncio.gather(*app.get(BG_TASKS, []), return_exceptions=True)
    for pair in list(runtime.PAIRS.values()):
        await pair.close()
    runtime.PAIRS.clear()


def make_app() -> web.Application:
    """装配 aiohttp 应用。测试会先给 runtime.STORE 赋值再调用。"""
    if runtime.STORE is None:
        raise RuntimeError("runtime.STORE 未初始化，入口请先调用 runtime.init_store()")
    app = web.Application(client_max_size=config.CTL_LIMIT)
    # 注意：不能用 add_get（它会顺带注册 HEAD，和 WebSocket 握手冲突）
    app.router.add_route("GET", "/assist/health", handlers.health)
    app.router.add_route("GET", "/assist/pair", handlers.pair_ws)
    app.router.add_route("GET", "/assist/ws", handlers.ws_handler)
    app.router.add_route("GET", "/assist/turn", turn.turn_tunnel)
    app.router.add_post("/assist/pair/claim", handlers.claim)
    app.router.add_post("/assist/unpair", handlers.unpair)
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    return app


def run_app(host: str, port: int) -> None:
    web.run_app(make_app(), host=host, port=port, print=None, access_log=None)
