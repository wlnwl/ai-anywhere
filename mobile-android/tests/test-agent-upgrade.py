"""Install the supplied APKs and run the Android Agent release checks on an isolated AVD."""
import argparse
import re
from pathlib import Path
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--qa-apk", type=Path, required=True)
    parser.add_argument("--mika-apk", type=Path, help="Real signed Mika Dev APK for the dedicated emulator's local-read consent tests")
    parser.add_argument("--suite", choices=("full", "mika-chat", "app-links", "performance", "file-handoff"), default="full",
                        help="Run all release checks or a focused Mika, app-link, performance, or file-handoff upgrade regression")
    parser.add_argument("--mika-history-fixture-apk", type=Path,
                        help="Separately signed test-only Mika persisted-history seed/cleanup instrumentation")
    parser.add_argument("--previous-apk", type=Path, help="Seed a model profile and queue on the supplied previous APK before upgrading the isolated AVD")
    args = parser.parse_args()

    def adb(*words, timeout=120):
        return subprocess.check_output(
            [args.adb, "-s", args.serial, *map(str, words)], timeout=timeout,
            encoding="utf-8", errors="replace", stderr=subprocess.STDOUT,
        ).strip()

    if (not args.serial.startswith("emulator-")
            or adb("shell", "getprop", "ro.kernel.qemu") != "1"):
        raise SystemExit("Use an isolated Android emulator")
    dedicated = (args.serial == "emulator-5588"
                 and adb("emu", "avd", "name").splitlines()[0] == "mika-ui-api31")
    if args.suite == "mika-chat" and (not dedicated or not args.mika_apk
                                     or not args.mika_history_fixture_apk):
        raise SystemExit("Mika chat checks require the dedicated AVD and both signed Mika APKs")
    if args.suite in ("app-links", "performance", "file-handoff") and not dedicated:
        raise SystemExit("Focused receiver/performance fixtures require the dedicated emulator-5588")

    def install(apk, previous=False):
        if not apk.is_file():
            raise SystemExit(f"Missing APK: {apk}")
        # Re-running a real upgrade on the guarded emulator may begin at the target version.
        # Keep app data and the signing boundary while allowing only the explicit baseline rollback.
        output = adb("install", "-r", *(("-d",) if previous else ()), apk)
        if "Success" not in output.splitlines():
            raise RuntimeError(output)

    def run(component, mode=None, option="recovery"):
        options = ["-e", option, mode] if mode else []
        print(f"Running {component} {mode or ''}", flush=True)
        result = adb("shell", "am", "instrument", "-w", "-r", *options,
                     f"local.ai.anywhere.localagentqa/local.ai.anywhere.qa.{component}", timeout=185)
        print(result, flush=True)
        if "INSTRUMENTATION_RESULT: ok=true" not in result.splitlines():
            raise RuntimeError(f"{component} {mode or ''} failed")

    install(args.qa_apk)
    if args.mika_apk:
        if not dedicated:
            raise SystemExit("Real Mika authorization fixtures require dedicated emulator-5588 / mika-ui-api31")
        install(args.mika_apk)
    mika_upgrade_mode = "legacy"
    if args.previous_apk:
        install(args.previous_apk, previous=True)
        if args.suite in ("app-links", "performance", "file-handoff"):
            run("LocalAgentAppLinkSmoke", "seed", "links")
        if args.mika_apk:
            baseline = re.search(r"\bversionName=(\d+)\.(\d+)\.(\d+)",
                                 adb("shell", "dumpsys", "package", "local.ai.anywhere"))
            if not baseline:
                raise RuntimeError("Cannot identify installed baseline version")
            mika_upgrade_mode = "local" if tuple(map(int, baseline.groups())) >= (0, 8, 34) else "legacy"
            run("LocalAgentMikaLocalReadSmoke",
                "seed" if mika_upgrade_mode == "local" else "legacy_seed", "localRead")
        run("LocalAgentUiSmoke", "seed", "profileUpgrade")
    install(args.apk)
    if args.previous_apk:
        run("LocalAgentUiSmoke", "verify", "profileUpgrade")
        if args.suite in ("app-links", "performance", "file-handoff"):
            run("LocalAgentAppLinkSmoke", "verify", "links")
        if args.mika_apk:
            run("LocalAgentMikaLocalReadSmoke",
                "verify" if mika_upgrade_mode == "local" else "legacy_verify", "localRead")
    if args.suite == "file-handoff":
        run("LocalAgentFileHandoffSmoke")
        run("LocalAgentTextPreviewSmoke")
        run("LocalAgentAppsSmoke")
        run("LocalAgentQueueSmoke")
        run("LocalAgentQueueSmoke", "seed", "queue")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentQueueSmoke", "verify", "queue")
        run("LocalAgentAppLinkSmoke")
        return
    if args.suite == "performance":
        run("LocalAgentPerformanceSmoke")
        run("LocalAgentNetworkSmoke")
        run("LocalAgentQueueSmoke")
        run("LocalAgentQueueSmoke", "seed", "queue")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentQueueSmoke", "verify", "queue")
        run("LocalAgentAppLinkSmoke")
        return
    if args.suite == "app-links":
        run("LocalAgentAppLinkSmoke")
        run("LocalAgentSystemScreensSmoke")
        run("LocalAgentAppsSmoke")
        run("LocalAgentNetworkSmoke")
        run("LocalAgentShortcutSmoke")
        return
    if args.suite == "mika-chat":
        run("LocalAgentShortcutSmoke")
        run("LocalAgentMikaHistorySmoke")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentMikaHistorySmoke", "verify_clear", "credentials")
        fixture_package = "com.wangzan101.mika.localread.fixture"

        def mika_fixture(mode):
            print(f"Running MikaLocalReadHistoryFixture {mode}", flush=True)
            result = adb("shell", "am", "instrument", "-w", "-e", "mode", mode,
                         fixture_package + "/" + fixture_package + ".LocalReadHistoryFixture")
            print(result, flush=True)
            if "INSTRUMENTATION_RESULT: completed=true" not in result.splitlines():
                raise RuntimeError(f"Mika persisted fixture {mode} failed")

        install(args.mika_history_fixture_apk)
        try:
            mika_fixture("seed")
            adb("shell", "am", "force-stop", "com.wangzan101.mika.dev")
            run("LocalAgentMikaModelSmoke")
            mika_fixture("verify")
        finally:
            # Cleanup checks the exact synthetic record before touching the real store.
            mika_fixture("cleanup")
            adb("shell", "am", "force-stop", "com.wangzan101.mika.dev")
            adb("uninstall", fixture_package)
        run("LocalAgentMikaLocalReadSmoke", "empty", "localRead")
        run("LocalAgentHistoryRecallSmoke")
        run("LocalAgentQueueSmoke")
        run("LocalAgentQueueSmoke", "seed", "queue")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentQueueSmoke", "verify", "queue")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentMikaHistorySmoke", "verify_clear", "credentials")
        return
    run("LocalAgentUiSmoke")
    run("LocalAgentModelDiscoverySmoke")
    run("LocalAgentModelRolesSmoke")
    run("LocalAgentModelRolesSmoke", "seed", "roles")
    adb("shell", "am", "force-stop", "local.ai.anywhere")
    run("LocalAgentModelRolesSmoke", "verify", "roles")
    run("LocalAgentDeviceSmoke")
    run("LocalAgentPerformanceSmoke")
    run("LocalAgentFileHandoffSmoke")
    run("LocalAgentTextPreviewSmoke")
    if args.serial == "emulator-5588" and adb("emu", "avd", "name").splitlines()[0] == "mika-ui-api31":
        subprocess.run([sys.executable, str(Path(__file__).with_name("local-agent-ui") / "test-network-diagnostics.py"),
                        "--adb", args.adb, "--serial", args.serial,
                        "--record", str(args.apk.parent / ("publish-" + args.apk.stem.removeprefix("AIAnywhere-")) / "network-fixture.json")],
                       check=True, timeout=480)
    else:
        print("Skipping radio changes: requires dedicated emulator-5588 / mika-ui-api31; continuing read-only network and other checks.", flush=True)
        run("LocalAgentNetworkSmoke")
    run("LocalAgentMikaHistorySmoke")
    adb("shell", "am", "force-stop", "local.ai.anywhere")
    run("LocalAgentMikaHistorySmoke", "verify_clear", "credentials")
    if args.mika_apk:
        run("LocalAgentMikaLocalReadSmoke", "seed", "localRead")
        paired = True
        try:
            run("MikaLocalReadIdentitySmoke")
            adb("shell", "am", "force-stop", "local.ai.anywhere")
            adb("shell", "am", "force-stop", "com.wangzan101.mika.dev")
            run("LocalAgentMikaLocalReadSmoke", "verify", "localRead")
            paired = False
        finally:
            if paired:
                run("LocalAgentMikaLocalReadSmoke", "cleanup", "localRead")
    else:
        print("Skipping real two-application Mika consent: supply --mika-apk on the dedicated AVD; legacy HTTP checks still ran.", flush=True)
    run("LocalAgentMediaSmoke")
    run("LocalAgentFolderSmoke")
    run("LocalAgentContextSmoke")
    run("LocalAgentHistoryRecallSmoke")
    run("LocalAgentAppsSmoke")
    if args.serial == "emulator-5588" and adb("emu", "avd", "name").splitlines()[0] == "mika-ui-api31":
        subprocess.run([sys.executable, str(Path(__file__).with_name("local-agent-ui") / "test-profile-apps.py"),
                        "--adb", args.adb, "--serial", args.serial, "--qa-apk", str(args.qa_apk),
                        "--record", str(args.apk.parent / ("publish-" + args.apk.stem.removeprefix("AIAnywhere-")) / "profile-fixture.json"),
                        "--component", "LocalAgentProfileAppsSmoke"], check=True, timeout=480)
    else:
        print("Skipping managed-profile creation/removal: requires dedicated emulator-5588 / mika-ui-api31; continuing all other checks.", flush=True)
    run("LocalAgentRecurringSmoke")
    run("LocalAgentOrganizerSmoke")
    calendar_permissions = ("android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR")
    package_state = adb("shell", "dumpsys", "package", "local.ai.anywhere")
    already_granted = {
        permission: bool(re.search(r"^\s*" + re.escape(permission) + r": granted=true\b", package_state, re.MULTILINE))
        for permission in calendar_permissions
    }
    try:
        run("LocalAgentCalendarSmoke")
        run("LocalAgentCalendarChatSmoke")
    finally:
        # A permission revoke can terminate the target process, so restore only after instrumentation.
        for permission in calendar_permissions:
            if not already_granted[permission]:
                adb("shell", "pm", "revoke", "--user", "0", "local.ai.anywhere", permission)
    run("LocalAgentTaskCenterSmoke")
    run("LocalAgentQueueSmoke")
    run("LocalAgentQueueSmoke", "seed", "queue")
    adb("shell", "am", "force-stop", "local.ai.anywhere")
    run("LocalAgentQueueSmoke", "verify", "queue")
    for choice in ("verify", "discard"):
        run("LocalAgentUiSmoke", "seed")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentUiSmoke", choice)
    subprocess.run([sys.executable, str(Path(__file__).with_name("test-clock-navigation.py")),
                    "--adb", args.adb, "--serial", args.serial], check=True, timeout=185)


if __name__ == "__main__":
    main()
