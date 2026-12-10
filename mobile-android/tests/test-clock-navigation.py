"""Exercise the shipping UI and Android's real DeskClock on the dedicated emulator."""
import argparse
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    options = parser.parse_args()
    if not options.serial.startswith("emulator-"):
        raise SystemExit("An isolated Android emulator is required")

    def adb(*args):
        return subprocess.check_output([options.adb, "-s", options.serial, *args], timeout=45)

    assert adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1"
    key = "enabled_accessibility_services"
    component = "local.ai.anywhere/local.ai.anywhere.OrganizerAccessibility"
    settings = ("shell", "settings")
    before = adb(*settings, "get", "secure", key).decode().strip()
    original_enabled = adb(*settings, "get", "secure", "accessibility_enabled").decode().strip()
    services = [] if before in ("", "null") else before.split(":")
    activity = "local.ai.anywhere/.MainActivity"

    def find(label, scroll=False):
        for attempt in range(6):
            raw = adb("exec-out", "uiautomator", "dump", "--compressed", "/dev/tty")
            start, end = raw.find(b"<?xml"), raw.rfind(b"</hierarchy>")
            if start >= 0 and end >= 0:
                nodes = list(ET.fromstring(raw[start:end+12]).iter("node"))
                for node in nodes:
                    if node.get("package") != "local.ai.anywhere":
                        continue
                    if any(node.get(key, "").startswith(label) for key in ("text", "content-desc")):
                        return node
                if scroll and attempt < 4:
                    pane = next((n for n in nodes if n.get("scrollable") == "true" and n.get("package")=="local.ai.anywhere"), None)
                    if pane is not None:
                        x,y,r,b = map(int,re.findall(r"\d+",pane.get("bounds")))
                        adb("shell","input","swipe",str((x+r)//2),str(b-30),str((x+r)//2),str(y+30),"360")
            time.sleep(.25)
        raise AssertionError("Missing control/result: " + label)

    def tap(label):
        node = find(label, scroll=True)
        x,y,r,b = map(int, re.findall(r"\d+", node.get("bounds")))
        adb("shell","input","tap",str((x+r)//2),str((y+b)//2))

    def reset_setting(name, original):
        if original == "null":
            adb(*settings, "delete", "secure", name)
        else:
            adb(*settings, "put", "secure", name, original)

    def wait_clock_return():
        # Android's shell UIAutomator may temporarily suppress ordinary accessibility
        # services. Observe focus without starting UIAutomator while DeskClock is open.
        deadline = time.monotonic() + 12
        stable_since = None
        while time.monotonic() < deadline:
            focus = adb("shell", "dumpsys", "window").decode(errors="replace")
            own = any("mCurrentFocus=" in line and "local.ai.anywhere/" in line for line in focus.splitlines())
            if own:
                if stable_since is None:
                    stable_since = time.monotonic()
                if time.monotonic() - stable_since >= 2.5:
                    return
            else:
                stable_since = None
            time.sleep(.35)
        raise AssertionError("AI Anywhere did not regain window focus after visiting the clock")

    try:
        adb("shell","am","force-stop","local.ai.anywhere")
        adb("shell","am","start","-W","-n",activity)
        if component not in services:
            services.append(component)
        adb(*settings, "put", "secure", key, ":".join(services))
        adb(*settings, "put", "secure", "accessibility_enabled", "1")
        tap("打开手机 Agent")
        tap("手机 Agent 对话选项")
        tap("设备工具")
        tap("时钟与日历")
        tap("切换至秒表")
        wait_clock_return()
        find("已在系统时钟确认「秒表」标签处于选中状态。")
        tap("返回时钟与日历")
        tap("查看可见闹钟")
        wait_clock_return()
        rows = find("系统时钟当前屏幕显示的闹钟").get("text", "")
        assert re.search(r"\d{1,2}:\d{2}[^\n]* · (开启|关闭)", rows), rows
        tap("关闭")
        print("Verified actual DeskClock tab click, selected-state observation, visible alarm time and switch, return to AI Anywhere.")
    finally:
        reset_setting(key, before)
        reset_setting("accessibility_enabled", original_enabled)


if __name__ == "__main__":
    main()
