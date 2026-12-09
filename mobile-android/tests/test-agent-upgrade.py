"""Install the supplied APKs and run the Android Agent release checks on an isolated AVD."""
import argparse
import json
import re
from contextlib import contextmanager
from pathlib import Path
import subprocess
import sys


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", required=True)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--qa-apk", type=Path, required=True)
    parser.add_argument("--mika-apk", type=Path, help="Legacy mika-chat suite only (AI Anywhere through 0.8.38): signed Mika Dev APK")
    parser.add_argument("--suite", choices=("full", "mika-chat", "app-links", "performance", "file-handoff", "readiness", "phone-tasks", "wechat", "communications", "workspaces", "workspaces-ui"), default="full",
                        help="Run all release checks or a focused Mika, app-link, performance, file-handoff, or readiness upgrade regression")
    parser.add_argument("--mika-history-fixture-apk", type=Path,
                        help="Separately signed test-only Mika persisted-history seed/cleanup instrumentation")
    parser.add_argument("--previous-apk", type=Path, help="Seed a model profile and queue on the supplied previous APK before upgrading the isolated AVD")
    parser.add_argument("--mika-state-file", type=Path, help="Dedicated AVD package-state journal for phone-tasks; defaults beside the target APK")
    parser.add_argument("--wechat-fixture-apk", type=Path, help="No-network synthetic com.tencent.mm; only used by the dedicated wechat suite")
    parser.add_argument("--qq-fixture-apk", type=Path, help="No-network synthetic com.tencent.mobileqq for communications suite")
    parser.add_argument("--generic-fixture-apk", type=Path, help="No-network isolated generic messenger for communications suite")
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
    if args.mika_apk and args.suite != "mika-chat":
        raise SystemExit("--mika-apk applies only to the legacy mika-chat suite through AI Anywhere 0.8.38")
    if args.suite in ("app-links", "performance", "file-handoff", "readiness", "phone-tasks", "wechat", "communications", "workspaces", "workspaces-ui") and not dedicated:
        raise SystemExit("Focused receiver/performance fixtures require the dedicated emulator-5588")
    if args.suite == "wechat" and not args.wechat_fixture_apk:
        raise SystemExit("The wechat suite requires an explicitly supplied synthetic fixture APK")
    if args.suite == "communications" and not all((args.wechat_fixture_apk,args.qq_fixture_apk,args.generic_fixture_apk)):
        raise SystemExit("The communications suite requires all three explicit no-network fixture APKs")

    def install(apk, previous=False):
        if not apk.is_file():
            raise SystemExit(f"Missing APK: {apk}")
        # Re-running a real upgrade on the guarded emulator may begin at the target version.
        # Keep app data and the signing boundary while allowing only the explicit baseline rollback.
        output = adb("install", "-r", *(("-d",) if previous else ()), apk)
        if "Success" not in output.splitlines():
            raise RuntimeError(output)

    def run(component, mode=None, option="recovery", timeout=185):
        options = ["-e", option, mode] if mode else []
        print(f"Running {component} {mode or ''}", flush=True)
        result = adb("shell", "am", "instrument", "-w", "-r", *options,
                     f"local.ai.anywhere.localagentqa/local.ai.anywhere.qa.{component}", timeout=timeout)
        print(result, flush=True)
        if "INSTRUMENTATION_RESULT: ok=true" not in result.splitlines():
            raise RuntimeError(f"{component} {mode or ''} failed")

    @contextmanager
    def mika_disabled():
        if not dedicated:
            raise RuntimeError("Mika package isolation is restricted to the owned emulator-5588")
        journal = args.mika_state_file or args.apk.parent / "mika-package-state.json"
        if journal.exists() and not json.loads(journal.read_text(encoding="utf-8")).get("restored"):
            raise RuntimeError(f"Earlier package state needs restoration before another run: {journal}")
        packages = ("com.wangzan101.mika.dev", "com.wangzan101.mika")
        installed = set(adb("shell", "pm", "list", "packages", "com.wangzan101.mika").splitlines())
        saved = []

        def enabled(package):
            dump = adb("shell", "dumpsys", "package", package)
            found = re.search(r"User 0:.*?\benabled=(\d+)", dump)
            if not found or int(found.group(1)) not in range(5):
                raise RuntimeError(f"Cannot read current-user package state: {package}")
            return int(found.group(1))

        for package in packages:
            if "package:" + package in installed:
                saved.append({"package": package, "enabled": enabled(package)})
        state = {"serial": args.serial, "avd": "mika-ui-api31", "user": 0,
                 "packages": saved, "restored": False}
        journal.parent.mkdir(parents=True, exist_ok=True)

        def write_state():
            journal.write_text(json.dumps(state, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

        write_state()
        try:
            for item in saved:
                adb("shell", "pm", "disable-user", "--user", "0", item["package"])
                if enabled(item["package"]) != 3:
                    raise RuntimeError("Mika isolation did not reach disabled-user")
            print("Mika isolation: " + json.dumps(state, ensure_ascii=False), flush=True)
            yield
        finally:
            failures = []
            commands = {0: "default-state", 1: "enable", 2: "disable", 3: "disable-user", 4: "disable-until-used"}
            for item in saved:
                try:
                    adb("shell", "pm", commands[item["enabled"]], "--user", "0", item["package"])
                    if enabled(item["package"]) != item["enabled"]:
                        raise RuntimeError("Restored enabled value does not match")
                except (RuntimeError, subprocess.SubprocessError) as error:
                    failures.append(item["package"] + ": " + str(error))
            state["restored"] = not failures
            if failures:
                state["restore_errors"] = failures
            write_state()
            print("Mika state restored: " + str(state["restored"]), flush=True)
            if failures:
                raise RuntimeError("; ".join(failures))

    install(args.qa_apk)
    if args.mika_apk:
        if not dedicated:
            raise SystemExit("Real Mika authorization fixtures require dedicated emulator-5588 / mika-ui-api31")
        install(args.mika_apk)
    mika_upgrade_mode = "legacy"
    if args.previous_apk:
        install(args.previous_apk, previous=True)
        if args.suite in ("app-links", "performance", "file-handoff", "readiness", "phone-tasks", "wechat", "communications", "workspaces", "workspaces-ui"):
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
    if args.suite == "mika-chat":
        version = re.search(r"\bversionName=(\d+)\.(\d+)\.(\d+)",
                            adb("shell", "dumpsys", "package", "local.ai.anywhere"))
        if not version or tuple(map(int, version.groups())) >= (0, 8, 39):
            raise SystemExit("The Mika chat suite is legacy-only; use phone-tasks for AI Anywhere 0.8.39 or later")
    if args.previous_apk:
        run("LocalAgentUiSmoke", "verify", "profileUpgrade")
        if args.suite in ("app-links", "performance", "file-handoff", "readiness", "phone-tasks", "wechat", "communications", "workspaces", "workspaces-ui"):
            run("LocalAgentAppLinkSmoke", "verify", "links")
        if args.mika_apk:
            run("LocalAgentMikaLocalReadSmoke",
                "verify" if mika_upgrade_mode == "local" else "legacy_verify", "localRead")
    if args.suite in ("workspaces", "workspaces-ui"):
        run("NativeWorkspaceSmoke")
        run("AssistSummarySmoke")
        if args.suite == "workspaces":
            run("OfflineLinuxSmoke", timeout=1500)
        run("LocalAgentQueueSmoke")
        return
    if args.suite in ("wechat", "communications"):
        fixtures = [("wechat", args.wechat_fixture_apk)]
        if args.suite == "communications":
            fixtures.extend((("qq",args.qq_fixture_apk),("generic",args.generic_fixture_apk)))
        for target, apk in fixtures:
            subprocess.run([sys.executable, "-B", str(Path(__file__).with_name("local-agent-ui") / "test-wechat-sender.py"),
                            "--adb", args.adb, "--serial", args.serial, "--target", target,
                            "--fixture-apk", str(apk),
                            "--record", str(args.apk.parent / (target + "-fixture-state.json"))], check=True, timeout=600)
            if args.suite == "communications" and target == "wechat":
                subprocess.run([sys.executable, "-B", str(Path(__file__).with_name("local-agent-ui") / "test-wechat-sender.py"),
                                "--adb", args.adb, "--serial", args.serial, "--target", "wechat", "--shared-service",
                                "--fixture-apk", str(apk),
                                "--record", str(args.apk.parent / "wechat-shared-fixture-state.json")], check=True, timeout=180)
        if args.suite == "communications":
            run("LocalAgentWebSearchSmoke")
        run("LocalAgentQueueSmoke")
        return
    if args.suite == "phone-tasks":
        with mika_disabled():
            run("LocalAgentPhoneTasksSmoke")
            run("LocalAgentReadinessSmoke")
        run("LocalAgentQueueSmoke")
        run("LocalAgentQueueSmoke", "seed", "queue")
        adb("shell", "am", "force-stop", "local.ai.anywhere")
        run("LocalAgentQueueSmoke", "verify", "queue")
        run("LocalAgentSystemScreensSmoke")
        return
    if args.suite == "readiness":
        with mika_disabled():
            run("LocalAgentReadinessSmoke")
        return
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
    if dedicated:
        with mika_disabled():
            run("LocalAgentPhoneTasksSmoke")
            run("LocalAgentReadinessSmoke")
    else:
        print("Skipping Mika package changes outside dedicated AVD; running ordinary native task checks.", flush=True)
        run("LocalAgentPhoneTasksSmoke", "ordinary", "phoneTasks")
        run("LocalAgentReadinessSmoke", "ordinary", "readiness")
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
