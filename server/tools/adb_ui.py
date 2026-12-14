#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""模拟器界面小工具：列出文字节点，或按文字点击。

用法：
  python server/tools/adb_ui.py dump                # 列出所有可见文字及坐标
  python server/tools/adb_ui.py tap 同意            # 点击第一个包含该文字的节点
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = r"C:\Users\Lenovo\AppData\Local\Android\Sdk\platform-tools\adb.exe"
SERIAL = "emulator-5554"


def run(*args):
    return subprocess.run([ADB, "-s", SERIAL, *args], capture_output=True, text=True, encoding="utf-8", errors="replace")


def dump():
    # 先删旧文件：dump 失败时如果读到上一轮的残留，会把测试带偏
    for _ in range(2):
        run("shell", "rm", "-f", "/sdcard/ui.xml")
        run("shell", "uiautomator", "dump", "/sdcard/ui.xml")
        xml = run("exec-out", "cat", "/sdcard/ui.xml").stdout
        try:
            return ET.fromstring(xml)
        except Exception:
            # 界面正在切换（动画、弹窗）时 dump 可能拿到空文件，重试一次
            time.sleep(0.4)
    return ET.Element("hierarchy")


def nodes():
    out = []
    for n in dump().iter("node"):
        text = n.get("text") or ""
        desc = n.get("content-desc") or ""
        if not text and not desc:
            continue
        b = n.get("bounds") or "[0,0][0,0]"
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", b)
        if not m:
            continue
        x1, y1, x2, y2 = map(int, m.groups())
        out.append({"text": text, "desc": desc, "cls": n.get("class"), "pkg": n.get("package"),
                    "rid": n.get("resource-id") or "",
                    "bounds": b, "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
                    "clickable": n.get("clickable")})
    return out


def main():
    cmd = sys.argv[1] if len(sys.argv) > 1 else "dump"
    if cmd == "dump":
        for n in nodes():
            print(f"{n['cx']:5d},{n['cy']:5d}  {n['pkg'] or '':28s} {n['cls'] or '':34s} {n['text'] or n['desc']}")
        return 0
    if cmd == "tap":
        key = sys.argv[2]
        for n in nodes():
            if key in n["text"] or key in n["desc"]:
                run("shell", "input", "tap", str(n["cx"]), str(n["cy"]))
                print(f"tapped {n['cx']},{n['cy']}  {n['text'] or n['desc']}")
                return 0
        print(f"not found: {key}")
        return 1
    if cmd == "tape":
        # 精确匹配（"配对" 不会误中 "配对码"）
        key = sys.argv[2]
        for n in nodes():
            if n["text"] == key or n["desc"] == key:
                run("shell", "input", "tap", str(n["cx"]), str(n["cy"]))
                print(f"tapped {n['cx']},{n['cy']}  {n['text'] or n['desc']}")
                return 0
        print(f"not found: {key}")
        return 1
    if cmd == "code":
        for n in nodes():
            t = n["text"].strip()
            if re.fullmatch(r"\d{6}", t):
                print(t)
                return 0
        print("no code")
        return 1
    print("unknown command")
    return 2


if __name__ == "__main__":
    sys.exit(main())
