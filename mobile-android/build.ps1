param([string]$SigningKeystore = "")
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:JAVA_HOME='C:\Program Files\Java\jdk-21'
$sdk="$env:LOCALAPPDATA\Android\Sdk"
$bt="$sdk\build-tools\35.0.0"
$jar="$sdk\platforms\android-35\android.jar"
$guestAssets = Join-Path $PSScriptRoot 'assets/sandbox'
$guestIndex = Join-Path $guestAssets 'fs.json'
$kernelPath = Join-Path $guestAssets 'kernel.bin'
$kernel = (Get-Content -Raw -LiteralPath 'sandbox-sources.json' | ConvertFrom-Json).artifacts | Where-Object name -eq 'kernel.bin'
if (!(Test-Path -LiteralPath $kernelPath) -or (Get-FileHash -LiteralPath $kernelPath).Hash -ne $kernel.sha256 -or
    !(Test-Path -LiteralPath $guestIndex) -or !(Test-Path -LiteralPath (Join-Path $guestAssets 'v86-fallback.wasm'))) {
    & python (Join-Path $PSScriptRoot 'prepare-sandbox.py')
    if ($LASTEXITCODE -ne 0) { throw 'Could not prepare the offline Linux runtime.' }
}
$manifest=[xml](Get-Content -LiteralPath AndroidManifest.xml -Raw)
$version=$manifest.DocumentElement.GetAttribute('versionName','http://schemas.android.com/apk/res/android')
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Missing or invalid Android versionName.' }
$apk="out/AIAnywhere-$version.apk"
Remove-Item -Recurse -Force out/classes,out/dex -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force res,out/classes,out/dex | Out-Null
& "$bt\aapt.exe" package -f -M AndroidManifest.xml -S res -A assets -I $jar -F out/base.apk
if ($LASTEXITCODE -ne 0) { throw 'Android packaging failed.' }
javac -encoding UTF-8 -source 8 -target 8 -classpath "$jar;libs/zxing-core-3.5.3.jar" -d out/classes src/local/ai/anywhere/*.java
if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }
# Pass one archive to D8 so the Windows command line also works in deep checkouts.
& "$env:JAVA_HOME\bin\jar.exe" --create --file out/classes.jar --no-manifest -C out/classes .
if ($LASTEXITCODE -ne 0) { throw 'Could not package compiled Java classes.' }
& "$bt\d8.bat" --lib $jar --output out/dex out/classes.jar libs/zxing-core-3.5.3.jar
if ($LASTEXITCODE -ne 0) { throw 'DEX compilation failed.' }
Copy-Item out/base.apk out/unsigned.apk -Force
Push-Location out/dex
& "$bt\aapt.exe" add ../unsigned.apk classes.dex
if ($LASTEXITCODE -ne 0) { throw 'Android packaging failed.' }
Pop-Location
& "$bt\zipalign.exe" -f 4 out/unsigned.apk out/aligned.apk
if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }
$keytool=Join-Path $env:JAVA_HOME bin/keytool.exe
if ($SigningKeystore) {
    $SigningKeystore = (Resolve-Path -LiteralPath $SigningKeystore -ErrorAction Stop).Path
} else {
    $SigningKeystore = Join-Path $PSScriptRoot 'out/development.jks'
}
if(!(Test-Path -LiteralPath $SigningKeystore)){& $keytool -genkeypair -keystore $SigningKeystore -storepass android -keypass android -alias development -dname 'CN=AI Anywhere Local' -keyalg RSA -validity 3650}
& "$bt\apksigner.bat" sign --ks $SigningKeystore --ks-pass pass:android --out $apk out/aligned.apk
if ($LASTEXITCODE -ne 0) { throw 'APK signing or verification failed.' }
& "$bt\apksigner.bat" verify $apk
if ($LASTEXITCODE -ne 0) { throw 'APK signing or verification failed.' }
