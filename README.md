# NewsDesk

Free FX, metals, index and oil news in one place: a Windows app and an Android app (built for a
POCO F6 Pro). Both read the free feeds below every 1 to 15 minutes and merge them into one list
with duplicates removed. They tag each headline with the markets it mentions (USD, XAU, US500,
OIL ...) and show this week's economic calendar with countdowns.

It is not a Bloomberg or Reuters terminal: the fast feeds are seconds to a minute behind
the wires, the Reuters and Bloomberg headlines come through Google News minutes later,
and there are no "sources say" exclusives.

## Installing

**Windows**: run `NewsDesk-Setup.exe`.
- **Where it goes:** your account only (no admin) in `%LOCALAPPDATA%\Programs\NewsDesk`, with Start menu and desktop shortcuts. There's an option to start with Windows, minimised.
- **Updating:** run a newer setup. It closes NewsDesk, replaces it and keeps your lists and headlines.
- **Removing:** Settings > Apps > NewsDesk > Uninstall.

**Android** (`NewsDesk.apk`, Android 8 or later):
1. Open the APK on the phone and allow your browser or file manager to install apps when it asks.
2. Open NewsDesk and allow notifications.
3. On HyperOS (POCO / Xiaomi), go to NewsDesk's **Settings** tab and set:
   - **Battery** to No restrictions.
   - **Autostart** on.

   Without these, HyperOS stops the background checks and the calendar alarms after a restart.
4. Optional: **Live mode** keeps checking every minute with NewsDesk closed, and shows a small silent notification while it runs. Lock NewsDesk in Recents so clearing them doesn't stop it.

Updates install over the old app, keeping its headlines and settings, because every APK is signed with the same key.

## Sources (all free)

| Kind | Feeds | Every |
|---|---|---|
| Fast news | investingLive (ForexLive until 2025), FinancialJuice, FXStreet, Investing.com forex | 1-5 min |
| Wires | Reuters and Bloomberg headlines, through Google News search feeds | 5 min |
| Markets | CNBC Markets, CNBC Economy, MarketWatch bulletins | 5-10 min |
| Commodities | Investing.com commodities, Kitco (through Google News), OilPrice | 5-15 min |
| Central banks | Fed (press releases, speeches), ECB, Bank of England, Bank of Japan, SNB, Bank of Canada, RBNZ | 5-10 min |
| Research | ING THINK | 15 min |
| Calendar | ForexFactory, this week | 1 h |

Not included:

- **X / Twitter squawk accounts**: X's API isn't free.
- **The RBA's own feed**: it turns feed readers away (HTTP 403). investingLive and FinancialJuice report RBA decisions.
- **Audio squawks**: FinancialJuice's and Newsquawk's are paid.

## Using it on Windows

Its icon sits by the clock, and right-clicking the icon gives Exit.

- **Headlines**:
  - **The list:** newest first, in your PC's time zone. **Bold** means new in the last 30 minutes and not clicked yet; **red** means important; **blue** means a central bank's own release.
  - **Filtering:** search box, Market (one tag), Important only, and the Show boxes (one per kind of source).
  - **Reading:** click a headline for its details below the list. Enter or double-click opens the article in your browser.
  - **Alerts:** Sound is Important / Every new headline / Off, and "Pop-ups for important" shows a Windows notification. Neither fires for headlines that were already there when you started, or for ones the filters hide.
- **Calendar**: this week's events, with filters for impact and currency, the next event in bold, and a countdown. "Warn 5 min before high impact" plays a sound and shows a notification. The status line always shows the next high-impact event.
- **Sources**: every feed's state (OK, no change, or the error and the next try), its newest headline and when it was last checked. The buttons:
  - **Edit feeds / Edit tags** open the lists in Notepad. **Reload feeds and tags** applies the changes.
  - **Restore defaults** puts back NewsDesk's own lists.
  - **Check all now** reads every feed at once (or press F5).
- **Keys:** F5 checks all feeds now, Ctrl+F jumps to the search box, Esc clears it.

## Using it on the phone

The tabs are News, Calendar, Sources and Settings, with the same colours as on Windows. The phone version is tuned for the POCO F6 Pro: a pure-black background for the OLED screen, and the screen's 120 Hz mode while NewsDesk is open.

- **News**:
  - **Filters:** chips for Important, a market, and each kind of source. The search button sits at the top.
  - **Reading:** tap a headline for its story, Open article and Share.
  - **Refreshing:** pull down to check now. A "new" button appears when headlines arrive above where you're reading.
- **Calendar**: grouped by day, with countdowns and filters for impact, currency and past events. The bell turns the 5-minute warning on or off. The warning is an exact alarm, so it fires on time even with the phone asleep, and its notification counts down to the event.
- **Sources**: each feed's state, with a switch to turn a feed off.
- **Settings**: notifications for important headlines (on) or every headline (off), the calendar warning, live mode, HyperOS's notification, battery and autostart settings, and pure black.

In the background the phone checks every 15 minutes, Android's minimum (every minute in live mode). It alerts only for headlines from the last 30 minutes.

## Your files

**Windows** (`%APPDATA%\NewsDesk`):

| File | What |
|---|---|
| `feeds.txt` | `name \| kind \| every (s) \| tags \| address`, one feed per line; `#` turns a line off |
| `tags.txt` | `TAG = word, word, phrase`. `!` marks important headlines, `-` hides junk ones. A lower-case word matches in any case. A word with capitals matches as written or in all capitals, so `Fed` doesn't match "fed up". |
| `settings.txt` | window place and filters |
| `items.tsv` | the last 7 days of headlines, so a restart keeps them |
| `calendar.json` | the last calendar read, so a restart within the hour doesn't ask ForexFactory again |

They are written from `defaults\` on the first run. Later changes to `defaults\` reach an
existing install only through **Restore defaults**.

**Phone**: the app's own storage. The lists are `defaults\` as they were when the APK was built,
so a change to them reaches the phone with the next APK.

## Building

**Windows**:

```
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Check
```

- **Compiler:** `build.ps1` uses the `csc.exe` that ships with Windows (.NET Framework 4), so nothing needs installing, and the C# has to stay C# 5.
- **Output:** `bin\NewsDesk.ico`, `bin\NewsDesk.exe` and `bin\NewsDesk-Setup.exe`, with the app inside the setup.
- **`-Check`:** reads every feed once and writes `bin\check.txt` (each feed's status and samples, plus a tag test).
- **Before building:** close a NewsDesk that runs from `bin\`.

**Android**:

```
powershell -ExecutionPolicy Bypass -File .\build-android.ps1
powershell -ExecutionPolicy Bypass -File .\build-android.ps1 -Live
powershell -ExecutionPolicy Bypass -File .\build-android.ps1 -Install
```

- **Tools:** in `%USERPROFILE%\Android`: Temurin JDK 17, the Android SDK (platform 35, build-tools 35, platform-tools) and Gradle 8.11.1. Use command-line tools 19.0 for `sdkmanager`: version 23's hands over to an `android.exe` that needs a missing DLL here.
- **Output:** the unit tests run, then `bin\NewsDesk.apk` (release, minified, signed).
- **`-Live`:** the tests also read the real feeds through the Kotlin reader, into `android\app\build\feed-check.txt`.
- **`-Install`:** installs the APK on a phone connected by USB with USB debugging on.
- **Signing key:** made on the first build as `%USERPROFILE%\Android\newsdesk-release.jks`, with its password in `newsdesk-signing.properties` next to it, both outside the repo. **Keep both** (back them up): Android installs an update only if it is signed with the same key.

## Being polite

These are the publishers' free feeds, so use them for yourself only and don't pass them on.
NewsDesk identifies itself as `NewsDesk/<version>` (`NewsDesk-Android/<version>` on the phone). It sends
`If-None-Match` / `If-Modified-Since` so unchanged feeds cost nothing, accepts gzip, and backs off
after an error (longer each time, and as long as the site's `Retry-After` asks).

- **FinancialJuice:** answers "too many requests" when read every minute, so it is read every 3 minutes. With the PC and the phone both running on one connection, that's two reads every 3 minutes. If FinancialJuice starts failing on the Sources tab, turn it off on one of them.
- **ForexFactory:** asks for few reads, so the calendar is read hourly.
