# Changelog

## 1.00 (30 Nov 2026)

First version: a Windows window (C# WinForms, built with Windows' own `csc.exe`).

- **Feeds:** 21 free feeds (fast news, Reuters and Bloomberg through Google News, CNBC, MarketWatch, commodities, 8 central bank feeds, ING THINK) and ForexFactory's week calendar, each on its own interval. Polite reading: ETag / Last-Modified, gzip, back-off after errors, Retry-After.
- **De-duplication:** one list, newest first, with duplicates merged by headline. Investing.com repeats Reuters, and the detail box says "Also from".
- **Tags:** markets from `tags.txt` (the 8 currencies, CNY, SGD, MXN, XAU, XAG, OIL, SES's 8 indices, DATA), including EURUSD-style pairs. `!` marks important headlines (rate decisions, interventions, missiles, tariffs ...), and `-` hides junk pages (Reuters quote pages, Kitco price pages, Bloomberg profiles).
- **Alerts:** sound (important / every headline / off), Windows notifications for important headlines, and a warning 5 minutes before high-impact calendar events.
- **Restarts:** the last 7 days of headlines and the last calendar read are kept across restarts.
- **Testing:** `--check report.txt` reads every feed once without a window; `--shot folder` captures each tab.

Tested on 30 Nov 2026: all 22 sources read. FinancialJuice and ForexFactory answered HTTP 429 after repeated test reads, which is why FinancialJuice is read every 3 minutes and the calendar hourly.
