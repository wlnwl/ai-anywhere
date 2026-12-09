# Isolated single-recipient sender fixture

This is a synthetic native Android app, not a real messaging application. The build parameter
`-Target wechat|qq|generic` permits exactly `com.tencent.mm`, `com.tencent.mobileqq`, or
`local.ai.anywhere.syntheticmessenger` and writes into the corresponding `out/<target>-fixture`.
It has no network, contacts, account or storage permissions and no messaging implementation.
Its native controls record only generated test input and click counts in its own private preferences.
Passing this test proves the application's visible-control state machine against these layouts;
it does not prove compatibility with every real WeChat, QQ, or other messaging release or recipient delivery.

Build with the same local QA signing key:

```powershell
foreach ($target in 'wechat', 'qq', 'generic') {
  ./mobile-android/tests/local-agent-ui/wechat-fixture/build.ps1 `
    -Target $target `
    -SigningKey "$PWD/mobile-android/out/development.jks" `
    -Sdk "$env:LOCALAPPDATA/Android/Sdk" -Jdk 'C:/Program Files/Java/jdk-21'
}
```

Then build the ordinary `local-agent-ui` QA APK and invoke the sustainable runner:

```powershell
python -B mobile-android/tests/test-agent-upgrade.py `
  --adb adb --serial emulator-5588 `
  --apk <candidate.apk> --previous-apk <explicit-baseline.apk> `
  --qa-apk mobile-android/out/local-agent-ui-qa/LocalAgentUiSmoke.apk `
  --suite communications `
  --wechat-fixture-apk mobile-android/out/wechat-fixture/SyntheticWechatFixture.apk `
  --qq-fixture-apk mobile-android/out/qq-fixture/SyntheticWechatFixture.apk `
  --generic-fixture-apk mobile-android/out/generic-fixture/SyntheticWechatFixture.apk
```

`test-wechat-sender.py` refuses any device except the dedicated `emulator-5588` /
`mika-ui-api31` with only user 0. It refuses any existing or retained target
package, uses install without replacement, and records the original accessibility settings.
The finally block restores those exact values and only uninstalls the APK when its installed
SHA-256 still matches this run's fixture. An unfinished journal blocks another run.

Instrumentation uses `FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES` and rebinds the exact service
after Android's instrumentation startup force-stop. Its temporary test permission is dropped
before ordinary accessibility performs any action. The disabled-service case runs separately.
Success, duplicate submit, same-name contacts, `查看更多联系人`, group results, wrong titles,
an existing draft, a misleading message named `发送`, and an unconfirmed single click are observed
through independent fixture receipts. An old same-text right-side bubble exists before sending;
only a newly added bubble may confirm the UI result.

The communications suite separately enables only the required service for each target,
verifies its live package filter, and puts a different QA package in the foreground to check
that an ongoing search stops. The generic fixture also supplies an unrecognized screen.
Web search uses an Android instrumentation launch interceptor, records the actual production
`ACTION_VIEW`/`BROWSABLE` URI and decoded query, and blocks the launch so no website is loaded.
The interceptor can immediately return `RESULT_CANCELED`; checks distinguish the initial
handoff receipt from the subsequent return receipt, without treating that result code as
proof of a completed or cancelled search. The query is compared after JSON and URI decoding.
