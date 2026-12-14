#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""端到端验证：被协助端在模拟器或真机上（adb 已连接），对端是 server/tools/fake_controller.py。

  1. 清空 App 数据并重新授权，选“我需要对方帮助”，读出 6 位配对码；
  2. 假协助端凭码配对并发起协助；
  3. 在手机上展开通知栏点“同意”，再点系统投屏授权窗的“开始”；
  4. 笔迹到达前后各截一张图；
  5. 加 --lock 时再测：锁屏 -> 协助中断 -> 解锁 -> 点“继续” -> 重新授权 -> 恢复。

用法：python server/tools/e2e_helpee.py [--lock]
"""
import argparse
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


def show(title, limit=45):
    log("---", title)
    for i, n in enumerate(adb_ui.nodes()):
        if i >= limit:
            log("    ...")
            break
        log("   ", n["pkg"], n["cls"], repr(n["text"] or n["desc"]), n["bounds"], n["clickable"], n["rid"])


def read_code():
    # 新 UI：6 个数字是 6 个"第N位配对码"格子里的独立 Text，按横坐标排序拼起来
    digits = []
    for n in adb_ui.nodes():
        t = n["text"].strip()
        if len(t) == 1 and t.isdigit():
            digits.append(n)
    if len(digits) < 6:
        return None
    digits.sort(key=lambda x: x["cx"])
    # 只取同一行（纵坐标接近）的前 6 个
    row = [d for d in digits if abs(d["cy"] - digits[0]["cy"]) < 60]
    if len(row) < 6:
        return None
    return "".join(d["text"] for d in row[:6])


def screenshot(name):
    r = subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True)
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(r.stdout)
    log("screenshot", name, len(r.stdout), "bytes")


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


def tap_consent(allow_missing=False):
    target = None
    deadline = time.time() + 12
    while time.time() < deadline and not target:
        nodes = adb_ui.nodes()
        for key in ("Start now", "Start", "开始", "始终允许", "Allow", "OK", "确定"):
            for n in nodes:
                if (n["text"] or n["desc"]).strip() == key:
                    target = n
                    break
            if target:
                break
        if not target:
            for n in nodes:
                if n["rid"].endswith(":id/button1"):
                    target = n
                    break
        if not target:
            time.sleep(1.0)
    show("consent dialog")
    if target:
        log("tap consent:", repr(target["text"]), target["bounds"], target["rid"])
        tap(target)
        return True
    log("NO CONSENT DIALOG" if allow_missing else "CONSENT BUTTON NOT FOUND")
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lock", action="store_true", help="追加锁屏中断与继续的验证")
    ap.add_argument("--decline", action="store_true", help="只验证“拒绝”这条路径")
    ap.add_argument("--pregrant", action="store_true",
                    help="先用 adb 预授权投屏（appops PROJECT_MEDIA allow），看系统弹窗是否还会出现")
    a = ap.parse_args()

    for f in ("before.png", "after.png", "after2.png", "after_resume.png", "helpee_end.png"):
        try:
            os.remove(os.path.join(OUT, f))
        except FileNotFoundError:
            pass

    # ---- 1. 重置 App，重新授权，进入被协助端 ----
    adb("shell", "cmd", "statusbar", "collapse")
    adb("shell", "am", "force-stop", "com.lcw.assist")
    adb("shell", "pm", "clear", "com.lcw.assist")
    # 清数据会撤销运行时权限；补齐后再测，否则首页只会停在"请先开启本机通知"
    adb("shell", "pm", "grant", "com.lcw.assist", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", "com.lcw.assist", "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "pm", "grant", "com.lcw.assist", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", "com.lcw.assist", "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "dumpsys", "deviceidle", "whitelist", "+com.lcw.assist")
    if a.pregrant:
        r = adb("shell", "appops", "set", "com.lcw.assist", "PROJECT_MEDIA", "allow")
        log("pregrant appops:", r.stdout.strip(), r.stderr.strip())
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "am", "start", "-n", "com.lcw.assist/.MainActivity")
    time.sleep(3)
    # 1.4 起多了首次启动引导页，先点掉再找角色卡片
    guide = wait('开始设置', 4)
    if guide:
        tap(guide)
        time.sleep(1)
    n = wait("请家人帮忙", 8)
    if not n:
        show("role screen missing")
        return 1
    tap(n)
    time.sleep(2.5)
    code = read_code()
    if not code:
        show("pair screen (no code)")
        log("NO PAIR CODE")
        return 1
    log("pair code:", code)

    # ---- 2. 假协助端：配对 + 请求 ----
    env = dict(os.environ, PYTHONIOENCODING="utf-8")
    args = [sys.executable, os.path.join(HERE, "fake_controller.py"), "--code", code,
            "--duration", "16" if a.lock else "24", "--persist"]
    if a.lock:
        args.append("--lock")
    with open(os.path.join(OUT, "fake_stdout.log"), "w", encoding="utf-8") as so:
        fc = subprocess.Popen(args, stdout=so, stderr=subprocess.STDOUT, env=env)
    log("fake controller pid", fc.pid)
    log("fake controller sent req:", wait_fake("req sent", 30))
    time.sleep(2.5)

    # ---- 3. 通知栏点“同意” ----
    adb("shell", "cmd", "statusbar", "expand-notifications")
    # 拒绝路径：不能先点"同意"（点了通知就自动消失了），直接找"现在不方便"
    acc = None if a.decline else (wait("同意", 12, exact=True) or wait("儿子想帮你看屏幕", 3))
    if acc:
        log("tap accept:", repr(acc["text"]), acc["bounds"])
        tap(acc)
    else:
        show("notification shade (accept not found)")
    if a.decline:
        dec = wait("现在不方便", 8, exact=True)
        if dec:
            log("tap decline:", repr(dec["text"]), dec["bounds"])
            tap(dec)
        log("fake saw decline:", wait_fake("decline", 15))
        adb("shell", "cmd", "statusbar", "collapse")
        fc.kill()
        log(fake_log()[-600:])
        return 0
    adb("shell", "cmd", "statusbar", "collapse")

    # ---- 4. 系统投屏授权窗 ----
    tap_consent(allow_missing=a.pregrant)
    log("fake saw ready:", wait_fake("ready", 15))

    # ---- 5. 协助中：笔迹到达前后各截一张 ----
    time.sleep(1.0)
    screenshot("before.png")
    time.sleep(11)
    screenshot("after.png")
    # 制造屏幕变化（左右滑动桌面），看抓屏帧率
    for _ in range(4):
        adb("shell", "input", "swipe", "800", "1200", "300", "1200", "300")
        time.sleep(0.4)
    time.sleep(2)
    screenshot("after2.png")

    # ---- 5b. 锁屏中断 -> 解锁 -> 继续 ----
    if a.lock:
        log("=== lock test")
        time.sleep(1.0)
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        log("fake saw 'ended reason= locked':", wait_fake("ended reason= locked", 25))
        time.sleep(2)
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        time.sleep(2.5)
        adb("shell", "cmd", "statusbar", "expand-notifications")
        cont = wait("继续", 12, exact=True) or wait("刚才的协助中断了", 3)
        if cont:
            log("tap continue:", repr(cont["text"]), cont["bounds"])
            tap(cont)
        else:
            show("notification shade (continue not found)")
        adb("shell", "cmd", "statusbar", "collapse")
        time.sleep(2)
        tap_consent()
        log("fake saw 'ready (resume)':", wait_fake("ready (resume)", 30))
        time.sleep(5)
        screenshot("after_resume.png")

    try:
        fc.wait(timeout=120)
    except subprocess.TimeoutExpired:
        fc.kill()
        log("fake controller killed (timeout)")

    # ---- 6. 结束后的界面与日志 ----
    time.sleep(3)
    screenshot("helpee_end.png")
    show("after end")
    log("--- fake controller log")
    log(fake_log())
    log("--- logcat Assist")
    log(adb("logcat", "-d", "-s", "Assist:I").stdout[-4000:])
    log("--- frames saved:", sorted(f for f in os.listdir(OUT) if f.startswith("rx_")))
    return 0


if __name__ == "__main__":
    sys.exit(main())
