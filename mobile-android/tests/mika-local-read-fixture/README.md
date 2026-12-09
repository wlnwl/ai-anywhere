# Mika local-read completed-history fixture

This is the source of a **separate instrumentation test APK**, never included in
AI Anywhere or Mika. It targets the installed `com.wangzan101.mika.dev` package
and must be signed with the same development certificate as that Mika APK.
No APK, signing key, password or authorization credential belongs in this directory.

## Rebuild

Requirements: PowerShell, JDK 17 or newer, Android SDK platform 36 and build-tools
36.0.0, a Kotlin standard-library JAR, and a completed Mika Dev debug build containing
the local-read provider. The fixed receipt APIs also exist in upstream Mika `6b90394`.

First build the Mika checkout with `:app:assembleDebug -PdevInstall` using its normal
build instructions. The fixture compiles against that checkout's existing
`app/build/intermediates/compile_app_classes_jar/debug/bundleDebugClassesToCompileJar/classes.jar`
and `core/build/libs/core.jar`; it does not package or modify those classes.

Set these environment variables to **your own** tool/build locations and the
password for your existing Mika Dev signing key, then run from the AIA checkout:

```powershell
./mobile-android/tests/mika-local-read-fixture/build.ps1 `
  -MikaSourceRoot $env:MIKA_SOURCE_ROOT `
  -SdkRoot $env:ANDROID_SDK_ROOT `
  -JdkHome $env:JAVA_HOME `
  -KotlinStdlib $env:KOTLIN_STDLIB_JAR `
  -SigningKeystore $env:MIKA_DEBUG_KEYSTORE
```

The signing password is read by `apksigner` from
`MIKA_FIXTURE_KEYSTORE_PASSWORD`, not passed as a plaintext command-line value.
`-KeystorePasswordEnv` can select another environment-variable name. Do not put a
private key or password in this source tree. The script only builds and verifies;
it never discovers, connects to, installs on or operates a device.

The default artifact is `mobile-android/out/mika-local-read-fixture/MikaLocalReadHistoryFixture.apk`,
under the ignored `out` directory. The script prints its size, SHA-256 and certificate
fingerprint. Compare the certificate with the target Mika APK before installation.
`-OutputDirectory`, `-CompileSdk` and `-BuildToolsVersion` are explicit overrides.

## Fixture behavior and ownership

Only an unlocked `ranchu`/`goldfish` emulator and the debuggable Mika Dev target are
accepted. The receipt database must be empty or contain only the exact fixed fixture.
Before opening the production store, the test refuses other records and verifies
any existing fixed-ID row's goal, conversation and complete result. It never clears
the database, app data, grants or user settings.

`seed` calls the installed Mika `RemoteTaskReceipts.insert/finish` in one transaction,
then closes/reopens the real `remote-tasks.db` using Mika's production record codec
to prove durability. It never submits a task, uses a model, shell or network, or
starts a phone helper. `Application.onCreate` is suppressed **only in this fixture's
instrumentation process** to avoid starting Mika's normal recovery/helper work.

`verify` reopens and checks the exact stored record. `cleanup` verifies ownership,
uses the production `forget` API, and removes only its exact fixed-ID tombstone in
the same transaction. A missing fixture is a successful, harmless cleanup.

The fixed task ID is `34aa7234-6270-4a11-b33e-c01bac8a19f4`; its conversation is
`mcp-34aa7234-6270-4a11-b33e-c01bac8a19f4`. Its goal begins `QA 本机只读历史`, and its
answer contains `LOCAL_READ_FIXTURE_34AA7234`. The state is completed but explicitly
unverified, with an unconfirmed note that no actual task was executed. This validates
reading a real stored result, not execution of an agent task or a populated Mika chat.

## Device-coordinator sequence

The coordinator must select a **dedicated disposable emulator** explicitly, never a
physical phone. With the final AIA and Mika Dev APKs already installed, substitute
the coordinator's emulator serial for `$fixtureEmulator`:

```powershell
$fixtureApk = './mobile-android/out/mika-local-read-fixture/MikaLocalReadHistoryFixture.apk'
$fixtureComponent = 'com.wangzan101.mika.localread.fixture/com.wangzan101.mika.localread.fixture.LocalReadHistoryFixture'
adb -s $fixtureEmulator install -r $fixtureApk
try {
    adb -s $fixtureEmulator shell am instrument -w -e mode seed $fixtureComponent
    # Check completed=true and instrumentation code -1 before continuing.
    adb -s $fixtureEmulator shell am force-stop com.wangzan101.mika.dev
    # AIA: real user authorization -> real Provider list -> selected task GET -> explicit save.
    # The force-stop makes Provider reads start normal Mika, not the seed process.
    adb -s $fixtureEmulator shell am instrument -w -e mode verify $fixtureComponent
} finally {
    adb -s $fixtureEmulator shell am instrument -w -e mode cleanup $fixtureComponent
    # Check completed=true and code -1; retain the harness if cleanup failed.
    adb -s $fixtureEmulator shell am force-stop com.wangzan101.mika.dev
}
# Independently verify the authorized Provider list is empty again, then uninstall only this fixture.
adb -s $fixtureEmulator uninstall com.wangzan101.mika.localread.fixture
```

The placeholder is intentionally not a default device selection. The APK itself
also checks emulator hardware before reading or writing any receipt. Production
Provider authorization remains unchanged and is verified from the real AIA process.
