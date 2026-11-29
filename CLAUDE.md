# NewsDesk

Galib's free news aggregator for FX, metals, indices and oil: a Windows app (C# WinForms) with its
installer, and an Android app (Kotlin, Jetpack Compose) for his POCO F6 Pro. Read README.md first.

## Making a change

1. Edit the code, or `defaults\*.txt` (the feed and tag lists both apps use).
2. Bump the version: Windows `Program.Version` (src\Program.cs; the installer takes it from there), Android `versionCode` + `versionName` (android\app\build.gradle.kts). Add a CHANGELOG.md entry, and update README.md if behaviour, sources or files change.
3. Build:
   - Windows: `powershell -ExecutionPolicy Bypass -File .\build.ps1`. It must end with `0 warnings` for both the app and the installer. A NewsDesk running from `bin\` must be closed first.
   - Android: `powershell -ExecutionPolicy Bypass -File .\build-android.ps1`. It runs the unit tests first and must end with `BUILD SUCCESSFUL`.
4. Test without Galib:
   - `bin\NewsDesk.exe --check <file>` reads every feed once (no window) and writes a report.
   - `bin\NewsDesk.exe --shot <folder>` captures each tab after 25 s and closes, without saving window settings.
   - `NewsDesk-Setup.exe /S /nolaunch` installs silently, and `"Uninstall NewsDesk.exe" /uninstall /S` removes it.
   - `build-android.ps1 -Live` reads the real feeds through the Kotlin reader into `android\app\build\feed-check.txt`.
   - FinancialJuice and ForexFactory answer HTTP 429 when read a few times in minutes, so don't run the feed checks more than about once every 15 minutes. The Android live test leaves both out.
   - Nothing here runs the phone app (no emulator): ask Galib to check it on the phone.
5. Commit and push only when Galib asks. Releases go to GitHub Releases on the private repo: `NewsDesk-Setup.exe` and `NewsDesk.apk`.

## Conventions

- **Windows C#:** C# 5 only. Windows' own .NET Framework `csc.exe` builds it, so no `$""`, `?.`, `=>` members, `nameof` or property initialisers. Keep the sources ASCII (write `·` or a regex `\xA0`, not the character). The Write tool turns a ` ` escape into the real character, so check with a byte count. Keep `build.ps1` and `build-android.ps1` ASCII, because Windows PowerShell 5.1 reads BOM-less files as ANSI. MetaEditor style: 3-space indent, `//+---` separators.
- **Two copies of the rules:** the Android app's `Config.kt` / `TagSet`, `FeedReader.kt` and `Store.kt` (merge, back-off, alert rule) copy `src\Config.cs`, `Feeds.cs`, `Calendar.cs` and `MainForm.cs`'s `Apply` / `Merge`. Change both, and keep `android\app\src\test\...\LogicTest.kt`'s samples equal to `Checker`'s tag test in src\Program.cs.
- **Windows threads:** only `FeedReader.Fetch` runs on pool threads. It reads its `FeedState` and never writes it; `Apply` runs on the UI thread through `BeginInvoke`.
- **Android threads:** `Store` is one object for the screens, `PollWorker`, `LiveService` and the receivers. Its state changes under `synchronized(lock)`, network reads run on `Dispatchers.IO`, and one refresh runs at a time (`refreshing` mutex). `FeedReader` stays plain JVM code (no android.* classes), so the unit tests can run it.
- **Windows lists:** the user's copies live in `%APPDATA%\NewsDesk`, written from the embedded `defaults\` on the first run. A change to `defaults\` reaches an existing Windows install only through Restore defaults, so say so when changing a feed address. The phone reads `defaults\` as packed in its APK.
- **Android signing:** the key is `%USERPROFILE%\Android\newsdesk-release.jks`, with its password in `newsdesk-signing.properties` next to it, both outside the repo. Never make a new one: the phone would refuse the update. Never print the password.
- **Android SDK tools:** use `sdkmanager` from cmdline-tools 19.0. Version 23's hands over to `android.exe`, which can't run here. Install new packages by running sdkmanager's Java class directly with answers on stdin (the .bat swallows piped input), and accept only the licences Galib has accepted: delete any other record in `Sdk\licenses`.
- **Being polite to the sources:** keep the interval floors (30 s per feed, 15 min for the calendar), the conditional requests and the back-off. Never get around a site that blocks readers (the RBA's 403); leave it off and say so.
- **Look:** panels are led by words, with details on click (Galib's dashboards rule). The PC display runs at 150% scaling, so scale pixel sizes with `S()`. The phone is dark only, pure black by default.
