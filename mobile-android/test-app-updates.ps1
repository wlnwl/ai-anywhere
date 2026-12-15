param(
    [string]$JavaHome='C:\Program Files\Java\jdk-21',
    [string]$AndroidJar="$env:LOCALAPPDATA\Android\Sdk\platforms\android-35\android.jar",
    [string]$JsonJar=(Join-Path $PSScriptRoot 'out/local-agent-tests/android-json-0.0.20131108.vaadin1.jar')
)
$ErrorActionPreference='Stop'
$out=Join-Path $PSScriptRoot 'out/app-updates-tests'
New-Item -ItemType Directory -Force -Path $out | Out-Null
if (!(Test-Path -LiteralPath $JsonJar)) {
    $JsonJar=Join-Path $out 'android-json-0.0.20131108.vaadin1.jar'
    if (!(Test-Path -LiteralPath $JsonJar)) {
        & curl.exe --fail --location --connect-timeout 15 --max-time 60 --output $JsonJar 'https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar'
        if ($LASTEXITCODE -ne 0) { throw 'Could not download test-only Android JSON library.' }
    }
}
if ((Get-FileHash -LiteralPath $JsonJar -Algorithm SHA256).Hash -ne 'DFB7BAE2F404CFE0B72B4D23944698CB716B7665171812A0A4D0F5926C0FAC79') {
    throw 'Test JSON library checksum mismatch.'
}
$source=Join-Path $PSScriptRoot 'src/local/ai/anywhere'
$files=@("$source/UpdateRelease.java","$source/UpdateApkProvider.java","$source/AppUpdates.java",
    "$PSScriptRoot/tests/UpdateReleaseTest.java","$PSScriptRoot/tests/AppUpdatesTest.java")
& "$JavaHome/bin/javac.exe" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -classpath "$JsonJar;$AndroidJar" -d $out @files
if ($LASTEXITCODE -ne 0) { throw 'Update test compilation failed.' }
foreach ($test in 'UpdateReleaseTest','AppUpdatesTest') {
    & "$JavaHome/bin/java.exe" -cp "$out;$JsonJar;$AndroidJar" "local.ai.anywhere.$test"
    if ($LASTEXITCODE -ne 0) { throw "$test failed." }
}
