#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v1.3 交互打磨截图：弹窗、粘贴按钮、复制按钮。""";
import os, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import adb_ui
ADB, SERIAL = adb_ui.ADB, adb_ui.SERIAL
OUT = os.path.join(HERE, "out")

def adb(*a): return subprocess.run([ADB, '-s', SERIAL, *a], capture_output=True, text=True)
def shot(n):
    r = subprocess.run([ADB, '-s', SERIAL, 'exec-out', 'screencap', '-p'], capture_output=True)
    open(os.path.join(OUT, n), 'wb').write(r.stdout); print('shot', n, flush=True)
def find(k, ex=False):
    for n in adb_ui.nodes():
        s = n['text'] or n['desc']
        if (s == k) if ex else (k in s): return n
    return None
def wait(k, t=10, ex=False):
    dl = time.time() + t
    while time.time() < dl:
        n = find(k, ex)
        if n: return n
        time.sleep(0.5)
    return None
def tap(n): adb('shell', 'input', 'tap', str(n['cx']), str(n['cy']))

adb('shell', 'am', 'force-stop', 'com.lcw.assist')
adb('shell', 'pm', 'clear', 'com.lcw.assist')
adb('shell', 'pm', 'grant', 'com.lcw.assist', 'android.permission.POST_NOTIFICATIONS')
adb('shell', 'appops', 'set', 'com.lcw.assist', 'SYSTEM_ALERT_WINDOW', 'allow')
adb('shell', 'am', 'start', '-n', 'com.lcw.assist/.MainActivity')
time.sleep(4)
shot('ui6_role.png')
n = wait('我需要对方帮助'); tap(n); time.sleep(4)
shot('ui6_pair_code.png')  # 配对码 + 复制按钮
adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1.5)
n = wait('我去帮助对方'); tap(n); time.sleep(2)
shot('ui6_claim.png')  # 输入页 + 粘贴按钮 + 光标
for d in '123456':
    adb('shell', 'input', 'text', d); time.sleep(0.12)
time.sleep(1)
shot('ui6_claim_filled.png')  # 光标在最后一个格
