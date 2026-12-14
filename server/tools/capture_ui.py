#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""截全部界面到 server/tools/out/ui2_*.png。

角色 -> 被协助端配对码 -> (假协助端配对) 被协助端首页 -> 协助端输入码 -> 协助端首页 -> 看屏。
"""
import os
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import adb_ui  # noqa: E402

ADB = adb_ui.ADB
SERIAL = adb_ui.SERIAL
OUT = os.path.join(HERE, "out")
os.makedirs(OUT, exist_ok=True)
FAKE_LOG = os.path.join(OUT, "fake_controller.log")


def adb(*args):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace")


def log(*a):
    print(*a, flush=True)


def shot(name):
    r = subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True)
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(r.stdout)
    log("shot", name, len(r.stdout))


def find(key, exact=False):
    for n in adb_ui.nodes():
        s = n["text"] or n["desc"]
        if (s == key) if exact else (key in s):
            return n
    return None


def wait(key, timeout=12.0, exact=False):
    deadline = time.time() + timeout
    while time.time() < deadline:
        n = find(key, exact)
        if n:
            return n
        time.sleep(0.6)
    return None


def tap(n):
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def reset():
    adb("shell", "am", "force-stop", "com.lcw.assist")
    adb("shell", "pm", "clear", "com.lcw.assist")
    adb("shell", "pm", "grant", "com.lcw.assist", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", "com.lcw.assist", "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "dumpsys", "deviceidle", "whitelist", "+com.lcw.assist")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")


def start():
    adb("shell", "am", "start", "-n", "com.lcw.assist/.MainActivity")
    time.sleep(2.5)


def read_code():
    ns = adb_ui.nodes()
    digits = [n for n in ns if len((n["text"] or "").strip()) == 1 and (n["text"] or "").strip().isdigit()]
    if len(digits) < 6:
        return None
    rows = {}
    for n in digits:
        rows.setdefault(n["cy"] // 24, []).append(n)
    for row in rows.values():
        if len(row) == 6:
            row.sort(key=lambda x: x["cx"])
            return "".join(x["text"] for x in row)
    return None


def fake_log():
    try:
        return open(FAKE_LOG, encoding="utf-8").read()
    except Exception:
        return ""


def wait_fake(text, timeout=20.0):
    deadline = time.time() + timeout
    while time.time() < deadline:
        if text in fake_log():
            return True
        time.sleep(0.5)
    return False


def main():
    # 1. 角色
    reset()
    start()
    shot("ui2_role.png")

    # 2. 被协助端配对码
    n = wait("我需要对方帮助")
    tap(n)
    code = None
    for _ in range(20):
        code = read_code()
        if code:
            break
        time.sleep(0.6)
    shot("ui2_pair_code.png")
    log("helpee code:", code)
    if not code:
        return 1

    # 3. 假协助端配对（被协助端回到首页）
    env = dict(os.environ, PYTHONIOENCODING="utf-8")
    with open(os.path.join(OUT, "ui2_fake.log"), "w", encoding="utf-8") as so:
        fc = subprocess.Popen([sys.executable, os.path.join(HERE, "fake_controller.py"),
                               "--code", code, "--duration", "90", "--no-end"],
                              stdout=so, stderr=subprocess.STDOUT, env=env)
    time.sleep(5)
    shot("ui2_helpee_home.png")

    # 4. 协助端：输入码页
    reset()
    start()
    n = wait("我去帮助对方")
    tap(n)
    time.sleep(2.0)
    for d in code:
        adb("shell", "input", "text", d)
        time.sleep(0.2)
    time.sleep(0.6)
    shot("ui2_claim_filled.png")
    n = wait("配对", 6, exact=True)
    if n:
        tap(n)
    time.sleep(5)
    shot("ui2_controller_home.png")

    # 5. 假协助端此时已发 req？没有：它还在第一台的配对里。这里它会对第二台(自己)无操作。
    #    看屏界面直接用 e2e_controller.py 现成截图。这里补等 LIVE 提示。
    log("done")
    fc.kill()
    return 0


if __name__ == "__main__":
    sys.exit(main())
