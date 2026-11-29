# NewsDesk

Galib's free news aggregator for FX, metals, indices and oil: one Windows window (C# WinForms).
Read README.md first.

## Making a change

1. Edit `src\*.cs` or `defaults\*.txt`.
2. Bump `Program.Version` and add a CHANGELOG.md entry. Update README.md if behaviour, sources or files change.
3. Build: `powershell -ExecutionPolicy Bypass -File .\build.ps1`. It must end with `0 warnings`. NewsDesk must be closed, because a running exe is locked.
4. Test without the user:
   - `bin\NewsDesk.exe --check <file>` reads every feed once and writes a report: status, counts, sample headlines with tags, and a tag test.
   - `bin\NewsDesk.exe --shot <folder>` opens the window, captures each tab after 25 s to `shot_<n>.png` and closes. It doesn't save window settings.
   - Both read the real feeds. FinancialJuice and ForexFactory answer HTTP 429 when read a few times in minutes, so don't run either more than about once every 15 minutes.
5. Commit and push only when Galib asks.

## Conventions

- C# 5 only: Windows' own .NET Framework `csc.exe` builds it, so no `$""`, `?.`, `=>` members, `nameof` or property initialisers. Keep the sources ASCII (write `·`, not the character), and keep `build.ps1` ASCII, because Windows PowerShell 5.1 reads BOM-less files as ANSI.
- MetaEditor style, like the mt5-indicators repo: 3-space indent, `//+---` separators.
- Threads: only `FeedReader.Fetch` runs on pool threads. It reads its `FeedState` and never writes it. Everything else runs on the UI thread (`Apply` comes back through `BeginInvoke`).
- The user's lists live in `%APPDATA%\NewsDesk`, written from the embedded `defaults\` on the first run. A change to `defaults\` reaches an existing install only through Restore defaults, so say so when changing a feed address.
- Be polite to the sources: keep the interval floors (30 s per feed, 15 min for the calendar), the conditional requests and the back-off. Never get around a site that blocks readers (the RBA's 403); leave it off and say so.
- Panels are led by words, and details appear in the box on click (Galib's dashboards rule). The display runs at 150% scaling: scale pixel sizes with `S()`.
