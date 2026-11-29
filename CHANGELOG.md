# Changelog

## Windows 1.01 and Android 1.0 (30 Nov 2026)

Windows 1.01:
- **Installer:** `NewsDesk-Setup.exe` installs for the current user (no admin) in `%LOCALAPPDATA%\Programs\NewsDesk`, with Start menu and desktop shortcuts and an optional start with Windows (`/minimized`). It registers in Settings > Apps, and its uninstaller keeps or deletes your lists and headlines, as you choose. Silent use: `/S`, `/S /nolaunch`, `/uninstall /S`.
- **Icon:** a blue rounded square with a white N, drawn by `build.ps1` at every Windows size. The window and the tray icon use it.
- **Version details:** NewsDesk.exe carries its version in the file properties.
- **Bloomberg label:** Google News's "Bloomberg.com" items are shown as Bloomberg, like the rest.
- **Tested:** silent install, uninstall and reinstall. The files, both shortcuts and the Apps entry were there, and were gone after the uninstall, while `%APPDATA%\NewsDesk` was kept.

Android 1.0 (`android\`, Kotlin and Jetpack Compose):
- **Shared with Windows:** the same feeds, tags, de-duplication, back-off and calendar. `defaults\feeds.txt` and `tags.txt` are packed as the app's lists, and the rules are a Kotlin copy of the C#.
- **Screens:** News (filter chips, search, pull to refresh, story sheet with Open and Share), Calendar (by day, countdowns, impact and currency filters), Sources (state and an on / off switch per feed) and Settings.
- **Alerts:**
  - notifications for important headlines (or every headline);
  - an exact alarm 5 minutes before each high-impact event, with a countdown;
  - checks every 15 minutes in the background, or every 20 s in live mode (a foreground service with a quiet notification);
  - alarms and live mode come back after a restart.
- **POCO F6 Pro:**
  - pure-black dark theme for the OLED screen;
  - asks for the screen's fastest mode (120 Hz) while open;
  - edge-to-edge around the punch-hole;
  - Settings shortcuts to HyperOS's notification, battery (No restrictions) and Autostart settings.
- **Tested:** the unit tests run the tag rules on the Windows app's 10 samples (same tags), plus dates, text, RSS, Google News and the calendar JSON. The live test read 20 feeds through the Kotlin reader, all with headlines (FinancialJuice and ForexFactory are left out to stay under their limits). Not yet run on the phone itself.

## 1.00 (30 Nov 2026)

First version: a Windows window (C# WinForms, built with Windows' own `csc.exe`).

- **Feeds:** 21 free feeds (fast news, Reuters and Bloomberg through Google News, CNBC, MarketWatch, commodities, 8 central bank feeds, ING THINK) and ForexFactory's week calendar, each on its own interval. Polite reading: ETag / Last-Modified, gzip, back-off after errors, Retry-After.
- **De-duplication:** one list, newest first, with duplicates merged by headline. Investing.com repeats Reuters, and the detail box says "Also from".
- **Tags:** markets from `tags.txt` (the 8 currencies, CNY, SGD, MXN, XAU, XAG, OIL, SES's 8 indices, DATA), including EURUSD-style pairs. `!` marks important headlines (rate decisions, interventions, missiles, tariffs ...), and `-` hides junk pages (Reuters quote pages, Kitco price pages, Bloomberg profiles).
- **Alerts:** sound (important / every headline / off), Windows notifications for important headlines, and a warning 5 minutes before high-impact calendar events.
- **Restarts:** the last 7 days of headlines and the last calendar read are kept across restarts.
- **Testing:** `--check report.txt` reads every feed once without a window; `--shot folder` captures each tab.

Tested on 30 Nov 2026: all 22 sources read. FinancialJuice and ForexFactory answered HTTP 429 after repeated test reads, which is why FinancialJuice is read every 3 minutes and the calendar hourly.
