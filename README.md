# NewsDesk

Free FX, metals, index and oil news in one Windows window. It reads the free feeds of the
sites below every 1 to 15 minutes, merges them into one list with duplicates removed, tags each
headline with the markets it mentions (USD, XAU, US500, OIL ...), and shows this week's
economic calendar with countdowns.

It is not a Bloomberg or Reuters terminal: the fast feeds are seconds to a minute behind
the wires, the Reuters and Bloomberg headlines come through Google News minutes later,
and there are no "sources say" exclusives.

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

## Using it

Run `bin\NewsDesk.exe`. Its icon sits by the clock, and right-clicking the icon gives Exit.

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

## Your files (`%APPDATA%\NewsDesk`)

| File | What |
|---|---|
| `feeds.txt` | `name \| kind \| every (s) \| tags \| address`, one feed per line; `#` turns a line off |
| `tags.txt` | `TAG = word, word, phrase`. `!` marks important headlines, `-` hides junk ones. A lower-case word matches in any case. A word with capitals matches as written or in all capitals, so `Fed` doesn't match "fed up". |
| `settings.txt` | window place and filters |
| `items.tsv` | the last 7 days of headlines, so a restart keeps them |
| `calendar.json` | the last calendar read, so a restart within the hour doesn't ask ForexFactory again |

They are written from `defaults\` on the first run. Later changes to `defaults\` reach an
existing install only through **Restore defaults**.

## Building

```
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Check
```

`build.ps1` compiles `src\*.cs` with the `csc.exe` that ships with Windows (.NET Framework 4),
so nothing needs installing, and the C# has to stay C# 5. `-Check` then reads every feed once
and writes `bin\check.txt`: each feed's status, item count, newest time, sample headlines with
their tags, and a tag test. Close NewsDesk before building, since Windows locks a running exe.

## Being polite

These are the publishers' free feeds, so use them for yourself only and don't pass them on.
NewsDesk identifies itself as `NewsDesk/<version>`. It sends `If-None-Match` / `If-Modified-Since`
so unchanged feeds cost nothing, accepts gzip, and backs off after an error (longer each time,
and as long as the site's `Retry-After` asks). FinancialJuice answers "too many requests" when
read every minute, so it is read every 3; ForexFactory asks for few reads, so the calendar is
read hourly.
