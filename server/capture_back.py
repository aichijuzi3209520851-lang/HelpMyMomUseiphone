#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""截两张图验证返回栏：配对码页、被协助端首页（都应带 ← 返回）。"""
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


def adb(*args):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace")


def shot(name):
    r = subprocess.run([ADB, "-s", SERIAL, "exec-out", "screencap", "-p"], capture_output=True)
    with open(os.path.join(OUT, name), "wb") as f:
        f.write(r.stdout)
    print("shot", name, flush=True)


def find(key, exact=False):
    for n in adb_ui.nodes():
        s = n["text"] or n["desc"]
        if (s == key) if exact else (key in s):
            return n
    return None


def wait(key, timeout=10.0, exact=False):
    deadline = time.time() + timeout
    while time.time() < deadline:
        n = find(key, exact)
        if n:
            return n
        time.sleep(0.5)
    return None


def tap(n):
    adb("shell", "input", "tap", str(n["cx"]), str(n["cy"]))


adb("shell", "am", "force-stop", "com.lcw.assist")
adb("shell", "pm", "clear", "com.lcw.assist")
adb("shell", "pm", "grant", "com.lcw.assist", "android.permission.POST_NOTIFICATIONS")
adb("shell", "appops", "set", "com.lcw.assist", "SYSTEM_ALERT_WINDOW", "allow")
adb("shell", "am", "start", "-n", "com.lcw.assist/.MainActivity")
time.sleep(2.5)
n = wait("我需要对方帮助")
tap(n)
time.sleep(3)
shot("ui3_pair_with_back.png")

# 返回键回角色选择
adb("shell", "input", "keyevent", "KEYCODE_BACK")
time.sleep(1.5)
shot("ui3_back_to_role.png")
n = wait("我去帮助对方")
print("back to role ok:", bool(n), flush=True)
