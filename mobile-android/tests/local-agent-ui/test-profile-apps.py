"""Create one isolated managed-profile fixture, exercise ordinary app APIs, and remove only that profile."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import uuid


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", default="emulator-5588", choices=["emulator-5588"])
    parser.add_argument("--qa-apk", required=True, type=Path)
    parser.add_argument("--record", required=True, type=Path)
    parser.add_argument("--component", default="LocalAgentProfileProbe", choices=["LocalAgentProfileProbe", "LocalAgentProfileAppsSmoke"])
    args = parser.parse_args()

    def adb(*words, timeout=90):
        return subprocess.check_output([args.adb, "-s", args.serial, *map(str, words)], timeout=timeout,
                                       encoding="utf-8", errors="replace", stderr=subprocess.STDOUT).strip()

    def guard():
        if adb("shell", "getprop", "ro.kernel.qemu") != "1" or adb("emu", "avd", "name").splitlines()[0] != "mika-ui-api31":
            raise RuntimeError("Only the owned mika-ui-api31 emulator-5588 is allowed")

    def users():
        return {int(uid): {"name": name, "flags": int(flags, 16)}
                for uid, name, flags in re.findall(r"UserInfo\{(\d+):([^:}]+):([a-fA-F0-9]+)\}", adb("shell", "pm", "list", "users"))}

    def save():
        args.record.parent.mkdir(parents=True, exist_ok=True)
        args.record.write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding="utf-8")

    guard()
    initial = users()
    if set(initial) != {0}:
        raise RuntimeError("Expected the dedicated AVD with only its owner; will not alter existing profiles")
    if "android.software.managed_users" not in adb("shell", "pm", "list", "features"):
        raise RuntimeError("Managed profiles are not supported by this platform")
    if not args.qa_apk.is_file():
        raise RuntimeError("Missing QA APK")
    if args.record.exists():
        previous = json.loads(args.record.read_text(encoding="utf-8-sig"))
        if previous.get("createdUserId") in initial and not previous.get("removed"):
            raise RuntimeError("Previous fixture still exists; inspect its ownership record before cleanup")
    if "Success" not in adb("install", "-r", args.qa_apk):
        raise RuntimeError("QA installation failed")
    nonce = uuid.uuid4().hex
    name = "AIAnywhere-QA-" + nonce
    record = {"serial": args.serial, "avd": "mika-ui-api31", "nonce": nonce,
              "initialUserIds": sorted(initial), "profileName": name, "createdUserId": None, "removed": False}
    save()
    output = adb("shell", "pm", "create-user", "--profileOf", "0", "--managed", name)
    match = re.search(r"Success: created user id (\d+)", output)
    if not match:
        raise RuntimeError("Profile creation failed: " + output)
    profile = int(match.group(1))
    record["createdUserId"] = profile
    record["runs"] = []
    save()
    def require_owned():
        guard()
        current = users()
        if profile in initial or profile <= 0 or current.get(profile, {}).get("name") != name or not current[profile]["flags"] & 0x20:
            raise RuntimeError("New managed-profile ownership mismatch")

    def instrument(mode, token=""):
        print("Running " + args.component + " " + mode, flush=True)
        token_args = ("-e", "profileToken", token) if token else ()
        output = adb("shell", "am", "instrument", "-w", "-r", "-e", "profile", profile,
                     "-e", "mode", mode, *token_args,
                     "local.ai.anywhere.localagentqa/local.ai.anywhere.qa." + args.component, timeout=185)
        print(output, flush=True)
        passed = "INSTRUMENTATION_RESULT: ok=true" in output.splitlines()
        record["runs"].append({"mode": mode, "ok": passed, "instrumentation": output})
        record["ok"] = all(run["ok"] for run in record["runs"])
        save()
        if not passed:
            raise RuntimeError("Profile instrumentation failed: " + mode)
        match = re.search(r"^INSTRUMENTATION_RESULT: work_profile=(serial:\d+)$", output, re.MULTILINE)
        return match.group(1) if match else ""

    token = ""
    try:
        require_owned()
        installed = adb("shell", "pm", "install-existing", "--user", profile, "local.ai.anywhere.localagentqa")
        if "installed" not in installed.lower():
            raise RuntimeError("QA profile install failed: " + installed)
        started = adb("shell", "am", "start-user", "-w", profile)
        if "Success" not in started:
            raise RuntimeError("Managed profile did not start: " + started)
        # Run as the ordinary owner application UID; no cross-user shell identity is adopted in the probe.
        token = instrument("all")
        if args.component == "LocalAgentProfileAppsSmoke":
            if not token:
                raise RuntimeError("Missing public serial for the created profile")
            for state, command, restore in (("disabled", "disable-user", "enable"), ("suspended", "suspend", "unsuspend")):
                require_owned()
                record[state + "Setup"] = adb("shell", "pm", command, "--user", profile, "local.ai.anywhere.localagentqa")
                save()
                try:
                    instrument(state, token)
                finally:
                    require_owned()
                    record[state + "Restore"] = adb("shell", "pm", restore, "--user", profile, "local.ai.anywhere.localagentqa")
                    save()
            require_owned()
            record["stopResult"] = adb("shell", "am", "stop-user", "-w", "-f", profile)
            save()
            instrument("unavailable", token)
    finally:
        guard()
        current = users()
        if profile in current:
            if profile in initial or profile <= 0 or current[profile]["name"] != name or not current[profile]["flags"] & 0x20:
                raise RuntimeError("Refusing to remove a user not owned by this invocation")
            record["removeResult"] = adb("shell", "pm", "remove-user", profile)
            for _ in range(40):
                if profile not in users():
                    break
                time.sleep(0.25)
        record["removed"] = profile not in users()
        record["finalUserIds"] = sorted(users())
        save()
        if not record["removed"] or record["finalUserIds"] != record["initialUserIds"]:
            raise RuntimeError("Fixture cleanup did not restore the initial user set")
        print("Removed only script-created managed profile " + str(profile), flush=True)
    if args.component == "LocalAgentProfileAppsSmoke":
        instrument("removed", token)


if __name__ == "__main__":
    main()
