"""Exercise network diagnostics and restore radios on the dedicated, owned Android AVD."""
import argparse
import json
from pathlib import Path
import queue
import subprocess
import threading
import time


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", default="emulator-5588", choices=["emulator-5588"])
    parser.add_argument("--record", type=Path, required=True)
    args = parser.parse_args()

    def adb(*words, timeout=45):
        return subprocess.check_output([args.adb, "-s", args.serial, *map(str, words)], timeout=timeout,
                                       encoding="utf-8", errors="replace", stderr=subprocess.STDOUT).strip()

    def guard():
        if adb("shell", "getprop", "ro.kernel.qemu") != "1" or adb("emu", "avd", "name").splitlines()[0] != "mika-ui-api31":
            raise RuntimeError("Only owned emulator-5588 / mika-ui-api31 may change test radios")

    def switches():
        return {key: adb("shell", "settings", "get", "global", key) for key in ("wifi_on", "mobile_data")}

    def save():
        args.record.parent.mkdir(parents=True, exist_ok=True)
        args.record.write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding="utf-8")

    def run(mode, expected=None, change_in_panel=False):
        print("Running LocalAgentNetworkSmoke " + mode, flush=True)
        extras = ("-e", "expectedDefault", str(expected).lower()) if expected is not None else ()
        command = ("shell", "am", "instrument", "-w", "-r", "-e", "network", mode, *extras,
                   "local.ai.anywhere.localagentqa/local.ai.anywhere.qa.LocalAgentNetworkSmoke")
        if change_in_panel:
            process = subprocess.Popen([args.adb, "-s", args.serial, *command], stdout=subprocess.PIPE,
                                       stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
            lines = queue.Queue()
            def read_lines():
                for line in process.stdout:
                    lines.put(line)
                lines.put(None)
            reader = threading.Thread(target=read_lines, daemon=True)
            reader.start()
            captured = []
            deadline = time.monotonic() + 185
            changed = False
            try:
                while True:
                    if time.monotonic() >= deadline:
                        raise TimeoutError("Network settings-return instrumentation timed out")
                    try:
                        line = lines.get(timeout=.2)
                    except queue.Empty:
                        continue
                    if line is None:
                        break
                    captured.append(line)
                    if line.strip() == "INSTRUMENTATION_STATUS: network_panel_ready=true":
                        if changed:
                            raise RuntimeError("Duplicate network-panel readiness signal")
                        guard()
                        record["radiosChanged"] = True
                        record["changedOnlyAfterActualSystemPanel"] = True
                        save()
                        adb("shell", "svc", "wifi", "disable")
                        adb("shell", "svc", "data", "disable")
                        changed = True
                if process.wait(timeout=5) != 0 or not changed:
                    raise RuntimeError("No successful guarded network-panel handoff")
            finally:
                if process.poll() is None:
                    process.kill()
                    process.wait(timeout=5)
                    adb("shell", "am", "force-stop", "local.ai.anywhere")
                record["settingsPanelInstrumentation"] = "".join(captured)
                save()
            output = "".join(captured)
        else:
            output = adb(*command, timeout=185)
        print(output, flush=True)
        fields = {}
        for line in output.splitlines():
            if line.startswith("INSTRUMENTATION_RESULT: "):
                key, value = line.removeprefix("INSTRUMENTATION_RESULT: ").split("=", 1)
                fields[key] = value
        record["runs"].append({"mode": mode, "fields": fields, "instrumentation": output})
        save()
        if fields.get("ok") != "true":
            raise RuntimeError("Network instrumentation failed: " + mode)
        return fields

    guard()
    before = switches()
    if any(value not in ("0", "1") for value in before.values()):
        raise RuntimeError("Cannot safely restore unknown original radio states: " + str(before))
    record = {"serial": args.serial, "avd": "mika-ui-api31", "before": before,
              "radiosChanged": False, "radiosRestored": False, "runs": []}
    save()
    initial = run("all")
    expected = initial.get("baseline_default_network") == "true"
    if initial.get("baseline_default_network") not in ("true", "false"):
        raise RuntimeError("Missing actual default-network baseline")
    if not expected:
        raise RuntimeError("Dedicated loss/recovery test requires an initially visible default network; no radio settings changed")
    try:
        guard()
        run("panel_change", change_in_panel=True)
        offline = run("offline", False)
        record["defaultNetworkLost"] = offline.get("actual_default_network") == "false"
        save()
    finally:
        # These are fixed AVD radio operations, never host networking or another ADB device.
        guard()
        adb("shell", "svc", "wifi", "enable" if before["wifi_on"] == "1" else "disable")
        adb("shell", "svc", "data", "enable" if before["mobile_data"] == "1" else "disable")
        deadline = time.monotonic() + 15
        while True:
            record["after"] = switches()
            record["radiosRestored"] = record["after"] == before
            save()
            if record["radiosRestored"] or time.monotonic() >= deadline:
                break
            time.sleep(.25)
        if not record["radiosRestored"]:
            raise RuntimeError("Original AVD radio settings did not restore; inspect fixture record")
    restored = run("restored", expected)
    record["defaultNetworkRecovered"] = restored.get("actual_default_network") == "true"
    record["ok"] = True
    save()
    print("Verified actual default-network loss/recovery; restored original dedicated AVD radio states.", flush=True)


if __name__ == "__main__":
    main()
