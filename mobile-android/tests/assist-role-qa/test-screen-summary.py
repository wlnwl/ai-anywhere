"""Use normal system UI for the owned AVD role, then the real Assist summary fixture."""
import argparse
import json
from pathlib import Path
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", default="emulator-5588")
    parser.add_argument("--state", type=Path, required=True)
    args = parser.parse_args()
    controller = Path(__file__).with_name("control-role.py")
    command = [sys.executable, "-B", str(controller), "--adb", args.adb,
               "--serial", args.serial, "--state", str(args.state)]
    instrumenting = False
    try:
        subprocess.run([*command, "--action", "enable"], check=True, timeout=90)
        instrumenting = True
        result = subprocess.run(
            [args.adb, "-s", args.serial, "shell", "am", "instrument", "-w", "-r",
             "-e", "summary", "screen-preauthorized",
             "local.ai.anywhere.localagentqa/local.ai.anywhere.qa.AssistSummarySmoke"],
            check=True, timeout=185, capture_output=True, encoding="utf-8", errors="replace")
        instrumenting = False
        print(result.stdout, flush=True)
        if "INSTRUMENTATION_RESULT: ok=true" not in result.stdout.splitlines():
            raise RuntimeError("Actual system-assist summary did not pass")
    finally:
        if instrumenting:
            # A host adb timeout does not terminate remote instrumentation.
            # Stop only this guarded test's target before the UI restoration.
            subprocess.run([args.adb, "-s", args.serial, "shell", "am", "force-stop",
                            "local.ai.anywhere"], check=True, timeout=20)
        # The role controller validates the journal and current identity itself.
        # Never run a second UiAutomation client while instrumentation is alive.
        if args.state.exists():
            saved = json.loads(args.state.read_text(encoding="utf-8"))
            if not saved.get("restored", False):
                subprocess.run([*command, "--action", "restore"], check=True, timeout=90)


if __name__ == "__main__":
    main()
