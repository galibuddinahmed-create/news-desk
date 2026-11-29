package com.galib.newsdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant

// The Kotlin copy of the rules against the same samples as the Windows app's --check.
// gradle testDebugUnitTest            tags, dates, text, calendar
// gradle testDebugUnitTest -Plive=1   also reads the real feeds (not FinancialJuice or ForexFactory:
//                                     they answer 429 when read often) into app/build/feed-check.txt
class LogicTest {
    private fun defaults(name: String): String = File("../../defaults/$name").readText()

    private fun tags(): TagSet {
        val problems = ArrayList<String>()
        val t = TagSet.parse(defaults("tags.txt"), problems)
        assertTrue(problems.toString(), problems.isEmpty())
        return t
    }

    private fun check(t: TagSet, title: String, want: String, important: Boolean) {
        val (got, imp) = t.apply(title, emptyList())
        assertEquals(title, want, got.joinToString(" "))
        assertEquals("$title (important)", important, imp)
    }

    @Test
    fun tagsMatchTheWindowsApp() {
        val t = tags()
        check(t, "USD/JPY rises as BoJ holds rates, yen weakest since July", "USD JPY", true)
        check(t, "Fed's Waller: more cuts likely; gold jumps to record", "USD XAU", false)
        check(t, "EURUSD slips below 1.05 after ECB rate decision", "USD EUR", true)
        check(t, "Traders fed up with choppy markets", "", false)
        check(t, "U.S. stocks: S&P 500 and Nasdaq close higher, Dow flat", "USD US500 NAS100 US30", false)
        check(t, "OPEC+ agrees to delay output increase; Brent up 2%", "OIL", false)
        check(t, "US ISM Manufacturing PMI Actual 48.2 (Forecast 48.5, Previous 48.7)", "USD DATA", false)
        check(t, "Kiwi falls after RBNZ surprise cut", "NZD", true)
        check(t, "Bank of Canada raises the policy rate by 25 basis points", "CAD", true)
        check(t, "Federal Reserve issues FOMC statement", "USD", true)
        check(t, "Antonelli wins in Qatar as debris dashes Russell's hopes", "", false)
        assertTrue(t.hidden("Eason Technology Ltd (DXF.P) | Stock Price & Latest News"))
        assertTrue(!t.hidden("Gold climbs above \$3,650"))
    }

    @Test
    fun feedsParse() {
        val problems = ArrayList<String>()
        val feeds = Config.parseFeeds(defaults("feeds.txt"), problems)
        assertTrue(problems.toString(), problems.isEmpty())
        assertEquals(22, feeds.size)
        assertEquals(1, feeds.count { it.isCalendar })
        assertEquals(180, feeds.first { it.name == "FinancialJuice" }.every)
    }

    private fun utc(s: String): Long = Instant.parse(s).toEpochMilli()

    @Test
    fun dates() {
        assertEquals(utc("2026-11-29T20:17:47Z"), FeedReader.parseDate("Sun, 29 Nov 2026 20:17:47 GMT"))
        assertEquals(utc("2026-11-29T21:58:42Z"), FeedReader.parseDate("Sun, 29 Nov 2026 15:58:42 -0600"))
        assertEquals(utc("2026-11-27T14:00:00Z"), FeedReader.parseDate("Fri, 27 Nov 2026  09:00:00 EST"))
        assertEquals(utc("2026-11-29T12:28:00Z"), FeedReader.parseDate("Sun, 29 Nov 2026 12:28 GMT"))
        assertEquals(utc("2026-11-28T08:00:00Z"), FeedReader.parseDate("Sat, 28 Nov 2026 09:00:00 +0100"))
        assertEquals(utc("2026-11-26T16:06:00Z"), FeedReader.parseDate("2026-11-26T16:06:00+00:00"))
        assertEquals(utc("2026-11-29T21:56:59Z"), FeedReader.parseDate("2026-11-29T21:56:59Z"))
        assertEquals(utc("2026-11-29T15:06:23Z"), FeedReader.parseDate("2026-11-29 15:06:23"))
        assertEquals(null, FeedReader.parseDate("not a date"))
    }

    @Test
    fun text() {
        assertEquals("Brasília – ASBA", FeedReader.clean("<p>Bras&iacute;lia &ndash; ASBA</p>"))
        assertEquals("a\nb", FeedReader.clean("a<br/>b"))
        assertEquals("Fed rate decision", FeedReader.oneLine("Fed \n rate   decision "))
        assertEquals("usdjpyrises", FeedReader.key("USD/JPY rises!"))
    }

    @Test
    fun rssAndCalendar() {
        val rss = """<?xml version="1.0" encoding="UTF-8"?><rss><channel>
            <item><title>FinancialJuice: Saudi intercepts missiles</title><link>https://x/1</link>
            <pubDate>Sun, 29 Nov 2026 20:16:00 GMT</pubDate><description>&lt;b&gt;Riyadh&lt;/b&gt; &amp;nbsp;airport</description></item>
            <item><title><![CDATA[2026-11-26 - SNB Economic Studies]]></title><link>https://x/2</link></item>
            </channel></rss>""".toByteArray()
        val def = FeedDef("FinancialJuice", "Fast", 180, emptyList(), "https://www.financialjuice.com/feed.ashx?xy=rss")
        val items = FeedReader.parse(rss, def)
        assertEquals(2, items.size)
        assertEquals("Saudi intercepts missiles", items[0].title)
        assertEquals("Riyadh  airport".replace(" ", " ").replace("  ", " "), items[0].summary.replace(" ", " ").replace("  ", " "))
        assertEquals(utc("2026-11-29T20:16:00Z"), items[0].time)
        assertEquals("SNB Economic Studies", items[1].title)

        val atomGoogle = """<rss><channel><item><title>OPEC+ fails to make progress - Reuters</title>
            <link>https://news.google.com/rss/articles/abc</link><pubDate>Sun, 29 Nov 2026 19:13:00 GMT</pubDate>
            <description>&lt;a href="x"&gt;link&lt;/a&gt;</description><source url="https://www.reuters.com">Reuters</source></item></channel></rss>""".toByteArray()
        val g = FeedReader.parse(atomGoogle, FeedDef("Reuters", "Wire", 300, emptyList(), "https://news.google.com/rss/search?q=x"))
        assertEquals("OPEC+ fails to make progress", g[0].title)
        assertEquals("Reuters", g[0].source)
        assertEquals("", g[0].summary)
        val bbg = """<rss><channel><item><title>Korean Stocks Bust - Bloomberg.com</title><link>https://news.google.com/x</link>
            <source url="https://www.bloomberg.com">Bloomberg.com</source></item></channel></rss>""".toByteArray()
        val b = FeedReader.parse(bbg, FeedDef("Bloomberg", "Wire", 300, emptyList(), "https://news.google.com/rss/search?q=y"))
        assertEquals("Korean Stocks Bust", b[0].title)
        assertEquals("Bloomberg", b[0].source)

        val cal = """[{"title":"ISM Manufacturing PMI","country":"USD","date":"2026-12-01T10:00:00-05:00","impact":"High","forecast":"48.5","previous":"48.7"},
            {"title":"OPEC Meetings","country":"All","date":"2026-11-29T06:15:00-05:00","impact":"Medium","forecast":"","previous":""}]""".toByteArray()
        val ev = FeedReader.parseCalendar(cal)
        assertEquals(2, ev.size)
        assertEquals("OPEC Meetings", ev[0].title)
        assertEquals(utc("2026-12-01T15:00:00Z"), ev[1].time)
    }

    @Test
    fun liveFeeds() {
        assumeTrue(System.getProperty("newsdesk.live") == "1")
        val problems = ArrayList<String>()
        val feeds = Config.parseFeeds(defaults("feeds.txt"), problems)
        val tagSet = tags()
        val sb = StringBuilder("NewsDesk Android feed check (Kotlin reader), ${Instant.now()}\n")
        var ok = 0
        var tried = 0
        for (d in feeds) {
            if (d.name == "FinancialJuice" || d.isCalendar) continue
            tried++
            val r = FeedReader.fetch(d, null, null)
            if (r.error != null) {
                sb.append("\n${d.name}: FAILED ${r.error}\n")
                continue
            }
            val items = r.items ?: emptyList()
            if (items.isNotEmpty()) ok++
            val dated = items.count { it.time != null }
            val hidden = items.count { tagSet.hidden(it.title) }
            sb.append("\n${d.name}: ${items.size} items ($dated dated, $hidden hidden)\n")
            for (x in items.take(3)) {
                val (t, imp) = tagSet.apply(x.title, d.tags)
                val time = x.time?.let { Instant.ofEpochMilli(it).toString().substring(5, 16) } ?: "--"
                sb.append("   $time [${t.joinToString(" ")}${if (imp) " !" else ""}] ${x.source?.let { "$it: " } ?: ""}${x.title}\n")
            }
        }
        File("build/feed-check.txt").writeText(sb.toString())
        assertTrue("only $ok of $tried feeds gave headlines (see app/build/feed-check.txt)", ok >= tried - 2)
    }
}
