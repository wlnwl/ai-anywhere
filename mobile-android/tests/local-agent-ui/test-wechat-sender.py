"""Dedicated AVD only: install a no-network synthetic WeChat and restore exact prior state."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--fixture-apk", type=Path, required=True)
    parser.add_argument("--record", type=Path, required=True)
    parser.add_argument("--target", choices=("wechat", "qq", "generic"), default="wechat")
    parser.add_argument("--shared-service", action="store_true", help="Use only the general communication service for a minimal WeChat positive check")
    args = parser.parse_args()
    if args.shared_service and args.target != "wechat":
        raise SystemExit("The shared-service comparison applies only to WeChat")
    if args.serial != "emulator-5588":
        raise SystemExit("Synthetic package installation is restricted to emulator-5588")

    def adb(*parts, timeout=45):
        return subprocess.check_output([args.adb, "-s", args.serial, *parts],
                                       timeout=timeout, text=True, encoding="utf-8", errors="replace").strip()

    if adb("shell", "getprop", "ro.kernel.qemu") != "1" or adb("emu", "avd", "name").splitlines()[0] != "mika-ui-api31":
        raise SystemExit("Dedicated emulator ownership mismatch")
    if re.findall(r"UserInfo\{(\d+):", adb("shell", "pm", "list", "users")) != ["0"]:
        raise SystemExit("Synthetic package fixture requires only the dedicated Owner user")
    package = {"wechat": "com.tencent.mm", "qq": "com.tencent.mobileqq",
               "generic": "local.ai.anywhere.syntheticmessenger"}[args.target]
    # -u also sees uninstalled packages with retained data; neither may be overwritten.
    if "package:" + package in adb("shell", "pm", "list", "packages", "-u", package).splitlines():
        raise SystemExit("Refusing to replace any existing WeChat installation or retained package")
    if args.record.exists() and not json.loads(args.record.read_text(encoding="utf-8-sig")).get("restored", False):
        raise SystemExit("An unfinished fixture journal must be reviewed before another run")
    expected_hash = hashlib.sha256(args.fixture_apk.read_bytes()).hexdigest()
    names = ("enabled_accessibility_services", "accessibility_enabled")
    original = {key: adb("shell", "settings", "get", "secure", key) for key in names}
    record = {"serial": args.serial, "avd": "mika-ui-api31", "package": package, "fixture_sha256": expected_hash,
              "wechat_absent_before": True, "original_settings": original,
              "installed": False, "restored": False}
    args.record.parent.mkdir(parents=True, exist_ok=True)

    def save():
        args.record.write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    def installed_hash():
        paths = adb("shell", "pm", "path", package).splitlines()
        if len(paths) != 1 or not paths[0].startswith("package:"):
            raise RuntimeError("Synthetic package path is absent or unexpected")
        return adb("shell", "sha256sum", paths[0][8:]).split()[0]

    save()
    try:
        result = adb("install", str(args.fixture_apk.resolve()))
        if "Success" not in result:
            raise RuntimeError("Synthetic fixture installation failed: " + result)
        record["installed"] = True
        save()
        if installed_hash() != expected_hash:
            raise RuntimeError("Installed fixture does not match the owned APK")
        component = "local.ai.anywhere/local.ai.anywhere." + ("WechatMessageAccessibilityService" if args.target == "wechat" and not args.shared_service else "ChatMessageAccessibilityService")
        services = [] if original[names[0]] in ("", "null") else original[names[0]].split(":")
        services = [service for service in services if service != component]
        if args.shared_service:
            services = [service for service in services if service != "local.ai.anywhere/local.ai.anywhere.WechatMessageAccessibilityService"]
        record["service_component"] = component
        record["runs"] = []
        for mode in (("positive",) if args.shared_service else ("disabled", "all")):
            active_services = services if mode == "disabled" else services + [component]
            if active_services:
                adb("shell", "settings", "put", "secure", names[0], ":".join(active_services))
            else:
                adb("shell", "settings", "delete", "secure", names[0])
            adb("shell", "settings", "put", "secure", names[1], "1" if active_services else "0")
            print("Running LocalAgentWechatSmoke " + args.target + " " + mode, flush=True)
            output = adb("shell", "am", "instrument", "-w", "-e", "wechat", mode, "-e", "sender", args.target,
                         "-e", "service", "shared" if args.shared_service else "default",
                         "local.ai.anywhere.localagentqa/local.ai.anywhere.qa.LocalAgentWechatSmoke", timeout=480)
            print(output, flush=True)
            okay = "INSTRUMENTATION_RESULT: ok=true" in output.splitlines() and "INSTRUMENTATION_CODE: -1" in output.splitlines()
            record["runs"].append({"mode": mode, "ok": okay})
            if not okay:
                raise RuntimeError("Synthetic WeChat instrumentation failed: " + mode)
        record["instrumentation_ok"] = True
    finally:
        try:
            for key, value in original.items():
                if value == "null":
                    adb("shell", "settings", "delete", "secure", key)
                else:
                    adb("shell", "settings", "put", "secure", key, value)
            if record["installed"]:
                if installed_hash() != expected_hash:
                    raise RuntimeError("Refusing to remove a package that no longer matches this fixture")
                adb("shell", "am", "force-stop", package)
                if "Success" not in adb("uninstall", package):
                    raise RuntimeError("Owned fixture uninstall failed")
            final = {key: adb("shell", "settings", "get", "secure", key) for key in names}
            absent = "package:" + package not in adb("shell", "pm", "list", "packages", "-u", package).splitlines()
            record.update(final_settings=final, wechat_absent_after=absent,
                          restored=(final == original and absent))
            if not record["restored"]:
                raise RuntimeError("Fixture settings or package restoration failed")
        finally:
            save()
        print("Synthetic WeChat fixture restored: true", flush=True)


if __name__ == "__main__":
    main()
