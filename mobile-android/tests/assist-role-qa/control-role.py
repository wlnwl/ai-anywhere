"""Normal system UI selection for the owned AVD, outside instrumentation/UiAutomation."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", default="emulator-5588")
    parser.add_argument("--action", choices=("enable", "restore"), required=True)
    parser.add_argument("--state", type=Path, required=True)
    args = parser.parse_args()

    def adb(*words):
        return subprocess.check_output([args.adb, "-s", args.serial, *words],
                                       timeout=20, encoding="utf-8", errors="replace").strip()

    if args.serial != "emulator-5588" or adb("shell", "getprop", "ro.kernel.qemu") != "1" or adb("emu", "avd", "name").splitlines()[0] != "mika-ui-api31":
        raise SystemExit("Only the owned emulator-5588 / mika-ui-api31 is allowed")

    def state():
        result = {}
        for key in ("assistant", "voice_interaction_service"):
            value = adb("shell", "settings", "get", "secure", key)
            result[key] = "" if value == "null" else value
        return result

    def write(record):
        args.state.parent.mkdir(parents=True, exist_ok=True)
        args.state.write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    current = state()
    if args.action == "enable":
        if any(current.values()):
            raise SystemExit("Expected no original default assistant; refusing to replace one")
        if args.state.exists() and not json.loads(args.state.read_text(encoding="utf-8")).get("restored", False):
            raise SystemExit("An earlier owned role change still needs restoration")
        record = {"serial": args.serial, "avd": "mika-ui-api31", "original": current, "restored": False}
        write(record)
    else:
        record = json.loads(args.state.read_text(encoding="utf-8"))
        if record["serial"] != args.serial or record["avd"] != "mika-ui-api31" or any(record["original"].values()):
            raise SystemExit("Role restoration ownership mismatch")
        if any(v and not v.startswith("local.ai.anywhere/") for v in current.values()):
            raise SystemExit("A different assistant is now selected; refusing to alter it")
        if not any(current.values()):
            record.update(restored=True, final=current)
            write(record)
            print(json.dumps(record))
            return

    def tree():
        adb("shell", "uiautomator", "dump", "/sdcard/qa-owned-assist-role.xml")
        return ET.fromstring(adb("shell", "cat", "/sdcard/qa-owned-assist-role.xml"))

    def tap(root, labels, title_only=False):
        parents = {child: parent for parent in root.iter() for child in parent}
        for node in root.iter("node"):
            if node.get("text") not in labels and node.get("content-desc") not in labels:
                continue
            if title_only and node.get("resource-id") != "android:id/title":
                continue
            hit = node
            while hit is not None and hit.get("clickable") != "true":
                hit = parents.get(hit)
            if hit is None:
                continue
            bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", hit.get("bounds", ""))
            if bounds:
                left, top, right, bottom = map(int, bounds.groups())
                adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
                return True
        return False

    adb("shell", "am", "start", "-a", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS")
    target = {"AI Anywhere"} if args.action == "enable" else {"None", "无"}
    selected = False
    deadline = time.monotonic() + 45
    try:
        while time.monotonic() < deadline:
            current = state()
            complete = current["voice_interaction_service"].startswith("local.ai.anywhere/") if args.action == "enable" else not any(current.values())
            if complete:
                record.update(current=current, restored=args.action == "restore")
                write(record)
                print(json.dumps(record, ensure_ascii=False))
                return
            root = tree()
            if selected:
                tap(root, {"OK", "确定", "Allow", "ALLOW", "允许"})
            elif tap(root, target, title_only=True):
                selected = True
            else:
                tap(root, {"Default digital assistant app", "Digital assistant app", "默认数字助理", "默认数字助理应用", "数字助理应用"})
            time.sleep(.25)
        args.state.with_suffix(".failure.xml").write_text(ET.tostring(root, encoding="unicode"), encoding="utf-8")
        raise RuntimeError("System UI did not complete the requested assistant selection")
    finally:
        adb("shell", "rm", "/sdcard/qa-owned-assist-role.xml")


if __name__ == "__main__":
    main()
