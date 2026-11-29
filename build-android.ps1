# Builds NewsDesk for Android: bin\NewsDesk.apk (release, signed, minified).
# Uses the tools in %USERPROFILE%\Android (JDK 17, SDK, Gradle 8.11.1); see README.md.
# Keep this file ASCII-only: Windows PowerShell 5.1 reads BOM-less files as ANSI.
#
#   powershell -ExecutionPolicy Bypass -File .\build-android.ps1            unit tests + APK
#   powershell -ExecutionPolicy Bypass -File .\build-android.ps1 -Live      also reads the real feeds in the tests
#   powershell -ExecutionPolicy Bypass -File .\build-android.ps1 -Install   also installs on a phone connected with USB debugging

param([switch]$Live, [switch]$Install)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$android = Join-Path $root 'android'
$tools = Join-Path $env:USERPROFILE 'Android'
$env:JAVA_HOME = Join-Path $tools 'jdk17'
$env:ANDROID_HOME = Join-Path $tools 'Sdk'
if (-not (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { throw "JDK 17 not found in $env:JAVA_HOME" }
if (-not (Test-Path (Join-Path $env:ANDROID_HOME 'platforms\android-35'))) { throw "Android SDK platform 35 not found in $env:ANDROID_HOME" }
$gradle = Join-Path $tools 'gradle-8.11.1\bin\gradle.bat'
if (-not (Test-Path $gradle)) { $gradle = Join-Path $android 'gradlew.bat' }

# where the SDK is, for Gradle
Set-Content -Path (Join-Path $android 'local.properties') -Value ('sdk.dir=' + ($env:ANDROID_HOME -replace '\\', '/')) -Encoding ASCII

# the release signing key, made once and kept outside the repo
$signing = Join-Path $tools 'newsdesk-signing.properties'
if (-not (Test-Path $signing)) {
   $ks = Join-Path $tools 'newsdesk-release.jks'
   $pw = [guid]::NewGuid().ToString('N')
   $ErrorActionPreference = 'Continue'   # keytool reports progress on stderr
   & (Join-Path $env:JAVA_HOME 'bin\keytool.exe') -genkeypair -keystore $ks -alias newsdesk -keyalg RSA -keysize 2048 -validity 10000 `
      -storepass $pw -keypass $pw -dname 'CN=NewsDesk' 2>&1 | Out-Null
   $ErrorActionPreference = 'Stop'
   if ($LASTEXITCODE -ne 0) { throw 'keytool could not make the signing key' }
   @(('storeFile=' + ($ks -replace '\\', '/')), "storePassword=$pw", 'keyAlias=newsdesk', "keyPassword=$pw") |
      Set-Content -Path $signing -Encoding ASCII
   "Made the signing key $ks. Keep it (and $signing): Android installs updates only when they carry the same key."
}

$gradleArgs = @('testDebugUnitTest', ':app:assembleRelease', '--console=plain', '--warning-mode=summary')
if ($Live) { $gradleArgs += '-Plive=1' }
Push-Location $android
$ErrorActionPreference = 'Continue'   # Gradle writes warnings and progress on stderr
try {
   $out = & $gradle @gradleArgs 2>&1
   $code = $LASTEXITCODE
} finally {
   Pop-Location
   $ErrorActionPreference = 'Stop'
}
$out | ForEach-Object { "$_" } | Where-Object { $_ -match '^(e|w): |FAILED|BUILD |error:|warning:|Test.*>|tests completed|What went wrong|^\s+at |Exception' } | Select-Object -First 80
if ($code -ne 0) { throw "gradle failed (exit $code)" }

$apk = Join-Path $android 'app\build\outputs\apk\release\app-release.apk'
$bin = Join-Path $root 'bin'
New-Item -ItemType Directory -Force $bin | Out-Null
Copy-Item $apk (Join-Path $bin 'NewsDesk.apk') -Force
"Built " + (Join-Path $bin 'NewsDesk.apk') + ("  ({0:N1} MB)" -f ((Get-Item $apk).Length / 1MB))
$check = Join-Path $android 'app\build\feed-check.txt'
if ($Live -and (Test-Path $check)) { "Feed check: $check" }

if ($Install) {
   $adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
   & $adb install -r (Join-Path $bin 'NewsDesk.apk')
}
