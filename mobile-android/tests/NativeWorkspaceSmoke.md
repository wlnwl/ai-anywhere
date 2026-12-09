# Native workspace validation

The focused suite runs only on `emulator-5588` / `mika-ui-api31`. It refuses a real
remote account or saved model profile. It uses synthetic water/custom-form data,
creates one future price condition with a reserved `.invalid` URL, checks the
actual Android periodic job registration and restore method, pauses it, rejects
its stale result, and removes only that condition. It does not fetch that URL.

It exercises actual composer and native controls for the original requests
`给我做个喝水记录` and `这周喝了多少水？`, water preview/cancel and record/query/undo,
an editable natural-language custom schema and text/number/boolean records, a
confirmed future countdown followed by explicit cancellation, and a monetary
drop of 50 in the page currency. The price form is cancelled before any fetch.
It also covers selected-text preview cancellation and media mode selection without
an upload. It does not send messages, read contacts or user documents, change the
default assistant, or run a model. Notification delivery and a real device reboot
are separate checks; invoking the receiver in this fixture does not prove them.

Build the ordinary `tests/local-agent-ui/build.ps1` test APK, then run:

```powershell
python -B mobile-android/tests/test-agent-upgrade.py `
  --adb adb --serial emulator-5588 `
  --apk <signed-candidate.apk> --previous-apk <explicit-baseline.apk> `
  --qa-apk mobile-android/out/local-agent-ui-qa/LocalAgentUiSmoke.apk `
  --suite workspaces
```

To rerun only the native component after a QA correction:

```powershell
adb -s emulator-5588 shell am instrument -w `
  local.ai.anywhere.localagentqa/local.ai.anywhere.qa.NativeWorkspaceSmoke
```

`--suite workspaces` also runs `AssistSummarySmoke` (one real loopback HTTPS
request, no tools or persistent chat data), `OfflineLinuxSmoke` (actual bundled
Python, Node and sh; reopening and per-chat file isolation), and the queue
regression. When the exact same signed APK has already completed the expensive
VM check, `--suite workspaces-ui` runs the upgrade and UI/summary/queue groups
without repeating that VM run. Record both APK hashes and results together.

For the real system-assist path, first install the separately built
`tests/assist-role-qa` fixture and the normal QA APK, then run:

```powershell
python -B mobile-android/tests/assist-role-qa/test-screen-summary.py `
  --adb adb --serial emulator-5588 `
  --state <owned-output-directory>/assistant-role-state.json
```

The wrapper requires an empty original assistant, selects AI Anywhere by actual
system UI controls, then runs `AssistSummarySmoke -e summary screen-preauthorized`.
It invokes Assist only on the synthetic public page and restores None through
system UI in `finally`. The system UI controller runs outside instrumentation,
so there is never a competing UiAutomation client. The retained source contains
no real messages. The ordinary summary mode verifies explicitly marked today-only
segments; the screen fixture has no dates and must report that date limitation.

`tests/test-local-workspaces.ps1` separately verifies real atomic-file persistence,
corruption preservation, Monday-based local weekly totals, typed schema drafts,
exact amount/percentage price comparisons, version-1 percentage migration, missing/changed offers,
stale-result suppression, HTTP bounds, and controlled real TLS requests. Production
`PricePageReader.read` always requires public HTTPS destinations; the package-local
transport seam permits only the trusted test code to supply a loopback destination
and test TLS factory.

Design reference (not a copy of the upstream executable environment): Mika commit
`7d5bc78b7111c20477a29acc58a8044e764d489e`,
`core/src/main/kotlin/com/wangzan101/mika/core/miniapp/MiniAppTools.kt` and
`core/src/main/kotlin/com/wangzan101/mika/core/trigger/ConditionCheck.kt`.
This implementation supplies native forms/data/query/undo and a fixed public-price
condition. It does not implement Mika's arbitrary HTML/JS/SQL mini-app execution,
model-run background actions, account login or payments.
