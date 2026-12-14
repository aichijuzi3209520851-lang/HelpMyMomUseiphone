#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""端到端验证：协助端在模拟器或真机上（adb 已连接），对端是 server/tools/fake_helpee.py。

  1. 重启 App，选“我去帮助对方”；
  2. 假被协助端出示配对码，脚本把码输入 App 并点“配对”；
  3. 点“请求协助”，对端同意并开始出帧，App 自动进入看屏界面；
  4. 用 adb 滑动在画面上画圆圈、箭头、曲线，截图，并核对对端收到的笔迹。

用法：python server/tools/e2e_controller.py
"""
import json
import os
import re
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


def adb(*args):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace")


def log(*a):
    print(*a, flush=True)


def find(key, exact=False):
    for n in adb_ui.nodes():
        s = n["text"] or n["desc"]
        if (s == key) if exact else (key in s):
            return n
    return None


def wait(key, timeout=15.0, exact=False):
    deadline = time.time() + timeout
    while time.time() < deadline:
        n = find(key, exact)
        if n:
            return n
        time.sleep(0.7)
    return None


def tap(n):
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


def swipe(x1, y1, x2, y2, ms=400):
    adb("shell", "input", "swipe", str(int(x1)), str(int(y1)), str(int(x2)), str(int(y2)), str(ms))


def show(title, limit=40):
    log("---", title)
    for i, n in enumerate(adb_ui.nodes()):
        if i >= limit:
            log("    ...")
            break
        log("   ", n["pkg"], n["cls"], repr(n["text"] or n["desc"]), n["bounds"], n["clickable"])


def screenshot(name):
    r = subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True)
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(r.stdout)
    log("screenshot", name, len(r.stdout), "bytes")


def main():
    # ---- 1. 重置并进入协助端 ----
    adb("shell", "cmd", "statusbar", "collapse")
    adb("shell", "am", "force-stop", "com.lcw.assist")
    adb("shell", "pm", "clear", "com.lcw.assist")
    # 清数据会撤销运行时权限；补齐后再测，否则首页只会停在"请先开启本机通知"
    adb("shell", "pm", "grant", "com.lcw.assist", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", "com.lcw.assist", "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    r = adb("shell", "am", "start", "-n", "com.lcw.assist/.MainActivity")
    log("am start:", r.stdout.strip(), r.stderr.strip())
    time.sleep(3)
    # 1.4 起多了首次启动引导页，先点掉再找角色卡片
    guide = wait('开始设置', 4)
    if guide:
        tap(guide)
        time.sleep(1)
    n = wait("帮助家人", 8)
    if not n:
        act = adb("shell", "dumpsys", "activity", "activities").stdout
        i = act.rfind("topResumedActivity")
        log("resumed:", act[i:i + 200].replace("\n", " ") if i >= 0 else "?")
        log("crash:", adb("logcat", "-b", "crash", "-d").stdout[-1200:])
        show("role screen missing")
        return 1
    tap(n)

    # ---- 2. 假被协助端出示配对码 ----
    code_file = os.path.join(OUT, "helpee_code.txt")
    # 必须先删掉上一轮留下的配对码，否则会读到过期码
    try:
        os.remove(code_file)
    except FileNotFoundError:
        pass
    env = dict(os.environ, PYTHONIOENCODING="utf-8")
    with open(os.path.join(OUT, "fake_helpee_stdout.log"), "w", encoding="utf-8") as so:
        fh = subprocess.Popen([sys.executable, os.path.join(HERE, "fake_helpee.py"), "--duration", "45"],
                              stdout=so, stderr=subprocess.STDOUT, env=env)
    code = None
    deadline = time.time() + 20
    while time.time() < deadline:
        if os.path.exists(code_file):
            code = open(code_file, encoding="utf-8").read().strip()
            if re.fullmatch(r"\d{6}", code or ""):
                break
        time.sleep(0.5)
    if not code:
        log("NO CODE FROM FAKE HELPEE")
        fh.kill()
        return 1
    log("pair code:", code)

    field = wait("配对码输入框", 8)
    if not field:
        show("claim screen missing")
        fh.kill()
        return 1
    tap(field)
    time.sleep(0.8)
    adb("shell", "input", "text", code)
    time.sleep(0.8)
    # v1.3 输满 6 位自动配对：可能等不到"配对"按钮，等"请求协助"出现即可
    btn = wait("配对", 5, exact=True)
    if btn:
        tap(btn)

    # ---- 3. 请求协助 ----
    req = wait("开始帮助", 15, exact=True)
    if not req:
        show("controller home missing")
        fh.kill()
        return 1
    time.sleep(1.0)
    show("controller home")
    tap(req)
    live = wait("结束协助", 25)
    if not live:
        show("live screen missing")
        fh.kill()
        return 1
    log("live screen is up")
    time.sleep(3.0)

    # ---- 4. 在画面上画 ----
    box = wait("对方屏幕", 25)
    if not box:
        show("video box missing")
        fh.kill()
        return 1
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", box["bounds"])
    x1, y1, x2, y2 = map(int, m.groups())
    bw, bh = x2 - x1, y2 - y1
    log("video box", box["bounds"])
    with open(os.path.join(OUT, "ctl_box.json"), "w", encoding="utf-8") as f:
        json.dump({"bounds": [x1, y1, x2, y2]}, f)
    screenshot("ctl_1_frames.png")

    def chip(key):
        n = find(key)
        if not n:
            log("chip not found:", key)
            return False
        tap(n)
        time.sleep(0.4)
        return True

    chip("标记常驻")
    chip("圆圈")
    swipe(x1 + 0.30 * bw, y1 + 0.25 * bh, x1 + 0.70 * bw, y1 + 0.45 * bh, 500)
    chip("黄色")
    chip("箭头")
    swipe(x1 + 0.50 * bw, y1 + 0.55 * bh, x1 + 0.50 * bw, y1 + 0.75 * bh, 500)
    chip("红色")
    chip("画笔")
    px, py = x1 + 0.15 * bw, y1 + 0.88 * bh
    for i in range(1, 9):
        nx = x1 + (0.15 + 0.0875 * i) * bw
        ny = y1 + (0.88 + (0.04 if i % 2 else -0.04)) * bh
        swipe(px, py, nx, ny, 180)
        px, py = nx, ny
    time.sleep(0.6)
    screenshot("ctl_2_strokes.png")
    time.sleep(1.5)

    # ---- 5. 结束 ----
    end = find("结束协助")
    if end:
        tap(end)
    time.sleep(3)
    screenshot("ctl_3_end.png")
    show("controller after end")

    try:
        fh.wait(timeout=15)
    except subprocess.TimeoutExpired:
        fh.kill()
        log("fake helpee killed (timeout)")

    log("--- fake helpee log")
    try:
        log(open(os.path.join(OUT, "fake_helpee.log"), encoding="utf-8").read())
    except Exception as e:
        log("no helpee log:", e)
    log("--- logcat Assist")
    log(adb("logcat", "-d", "-s", "Assist:I").stdout[-3000:])
    return 0


if __name__ == "__main__":
    sys.exit(main())
