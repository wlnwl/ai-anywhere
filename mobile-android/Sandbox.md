# Offline phone sandbox

prepare-sandbox.py downloads only the URLs and SHA-256 values checked into
sandbox-sources.json, then assembles a v86 version-3 9p filesystem. It does not
run the downloaded APK package scripts on the host. Python 3 and Node are real
x86 Linux programs. The generated assets/sandbox/fs/ files have content-hash
names; this avoids Android asset filename rules and enables demand loading.

    python mobile-android/prepare-sandbox.py
    ./mobile-android/test-sandbox.ps1

Tests use Node.js for real v86 execution, then a separately created headless
Chromium profile for actual HTML, WebAssembly, IndexedDB and origin isolation.
Set SANDBOX_TEST_BROWSER or pass -Browser for a different Chromium binary.
The browser test uses the existing project's ws package and Python cryptography
to generate a temporary localhost TLS certificate. Only its disposable browser
profile bypasses that fixture certificate; production TLS is unchanged. No phone
is needed.

Both WASM artifacts are canonically re-encoded using pinned WABT 1.0.39.
This preserves all instructions while shortening LLVM 19's padded zero
call_indirect table index to the legacy single zero byte accepted by WebView 91.
The preparation step checks unchanged imports/exports and binary round-trip
idempotence. The non-SIMD fallback remains separately available.

The native host serves these static assets at a different HTTPS origin for
each conversation, with no native JavaScript interface and no outbound URL
loading. The guest has no NIC (net_device.type = none with the pinned v86
revision) and no relay. A host-side socket/server is not exposed to the guest.
The only web requests are same-origin packaged assets.

The cmd URL fragment fills the draft and never executes it. Explicit UI
execution or the native user's Agent workflow can call:

- aiaGuest.status() → {ready,busy}
- aiaGuest.run(code) → {accepted:true} or {accepted:false,error}
- aiaGuest.result() → {done,output,exitCode,error?}; output is this command
  only, at most 64,000 characters. A null exitCode is not success.
- aiaGuest.exportInfo() → {size,name:"workspace.tar"} freezes the currently
  committed archive; exportChunk(offset,length) returns base64 for up to
  32 KiB. Callers must retain this export snapshot through the whole export.

Each command is capped at 120 seconds and 16,000 input characters. Commands
operate in /work. Completion saves a tar archive atomically in IndexedDB,
with a 32 MiB / 4096 item limit. Other guest system modifications and processes
are temporary. A page hide, explicit stop or boot timeout destroys the guest;
only the previous completed save survives. No automatic command replay occurs.
An imported file is one explicit browser file selection, at most 16 MiB, and
is copied into /work; it is not uploaded to a model by this page.

The guest uses 192 MiB of virtual RAM and 1 MiB of VGA memory. A phone's WebView/OS can reclaim it under
memory pressure. Save failures and guest failures are shown; they never replace
the last successfully committed archive with a partial save.

See assets/sandbox/licenses.txt and the pinned artifact/source manifest.
The guest boots the Alpine filesystem directly from the bundled 9p tree.
The [Android 0.9.1 release](https://github.com/wlnwl/ai-anywhere/releases/tag/android-v0.9.1)
provides the Linux 6.8.12 source archive, configuration, build script and guest kernel.
The same unmodified archive is available from [kernel.org](https://cdn.kernel.org/pub/linux/kernel/v6.x/linux-6.8.12.tar.xz).
For a local rebuild, use a clean Alpine Linux 3.22 x86_64 directory with
build-base, linux-headers, perl, python3, bc, bison, flex, openssl-dev, elfutils-dev,
xz and tar. The reference build uses GCC 14.2.0-r6, binutils 2.44-r3 and make 4.4.1-r3.
Place the archive in the current directory and run `sh /path/to/mobile-android/build-sandbox-kernel.sh`.
The script checks both the source and output SHA-256. Copy the resulting
`kernel.bin` to `mobile-android/out/sandbox-prep/` to use it without downloading a release binary.
