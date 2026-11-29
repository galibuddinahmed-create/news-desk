package com.galib.newsdesk

import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.charset.Charset
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

// Reading feeds: HTTP (polite: ETag / Last-Modified, back-off is the Store's), RSS 2.0 / RSS 1.0 /
// Atom, dates, HTML out of the text, and ForexFactory's calendar JSON. A copy of src\Feeds.cs and
// src\Calendar.cs: change both. Plain JVM code (no android.* classes), so the unit tests can run it.

class FetchResult(
    val notModified: Boolean = false,
    val error: String? = null,
    val retryAfter: Int = 0,
    val etag: String? = null,
    val lastModified: String? = null,
    val items: List<RawItem>? = null,
    val events: List<CalEvent>? = null,
    val data: ByteArray? = null,
)

/** A small element tree: enough of the XML for a feed. */
class XNode(val name: String) {
    val attrs = HashMap<String, String>()
    val children = ArrayList<XNode>()
    val text = StringBuilder()

    fun child(n: String): XNode? = children.firstOrNull { it.name == n }
    fun textOf(n: String): String = child(n)?.allText()?.trim() ?: ""
    fun allText(): String {
        if (children.isEmpty()) return text.toString()
        val sb = StringBuilder(text)
        for (c in children) sb.append(c.allText())
        return sb.toString()
    }
}

object FeedReader {
    @Volatile var userAgent = "NewsDesk-Android (personal feed reader)"
    private const val MAX_BYTES = 8 * 1024 * 1024

    /** One check of one feed (blocking: call it off the main thread). */
    fun fetch(def: FeedDef, etag: String?, lastModified: String?): FetchResult {
        var conn: HttpURLConnection? = null
        var data: ByteArray? = null
        var newEtag: String? = null
        var newLm: String? = null
        try {
            conn = URL(def.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, application/json, */*;q=0.5")
            if (!etag.isNullOrEmpty()) conn.setRequestProperty("If-None-Match", etag)
            if (!lastModified.isNullOrEmpty()) conn.setRequestProperty("If-Modified-Since", lastModified)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return FetchResult(notModified = true)
            if (code !in 200..299) {
                val ra = conn.getHeaderField("Retry-After")?.trim()?.toIntOrNull() ?: 0
                return FetchResult(error = ("HTTP $code " + (conn.responseMessage ?: "")).trim(), retryAfter = ra)
            }
            data = conn.inputStream.use { readCapped(it) }
            newEtag = conn.getHeaderField("ETag")
            newLm = conn.getHeaderField("Last-Modified")
        } catch (e: SocketTimeoutException) {
            return FetchResult(error = "timed out")
        } catch (e: Exception) {
            return FetchResult(error = e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
        val bytes = data ?: return FetchResult(error = "no data")
        return try {
            if (def.isCalendar) FetchResult(etag = newEtag, lastModified = newLm, events = parseCalendar(bytes), data = bytes)
            else FetchResult(etag = newEtag, lastModified = newLm, items = parse(bytes, def))
        } catch (e: Exception) {
            FetchResult(error = "could not read it: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) throw IOException("the feed is over 8 MB")
        }
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- feeds

    private val SNB_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}\\s+-\\s+")

    fun parse(data: ByteArray, def: FeedDef): List<RawItem> {
        val root = parseXml(data)
        val nodes = ArrayList<XNode>()
        collect(root, nodes)
        return nodes.mapNotNull { toItem(it, def) }
    }

    private fun collect(n: XNode, out: MutableList<XNode>) {
        for (c in n.children) {
            if (c.name == "item" || c.name == "entry") out.add(c) else collect(c, out)
        }
    }

    private fun toItem(n: XNode, def: FeedDef): RawItem? {
        var title = oneLine(clean(n.textOf("title")))
        if (title.isEmpty()) return null
        var sum = n.textOf("description")
            .ifEmpty { n.textOf("summary") }
            .ifEmpty { n.textOf("encoded") }
            .ifEmpty { n.textOf("content") }
        sum = clean(sum)
        if (sum.length > 4000) sum = sum.substring(0, 4000) + " ..."
        val date = n.textOf("pubDate")
            .ifEmpty { n.textOf("published") }
            .ifEmpty { n.textOf("updated") }
            .ifEmpty { n.textOf("date") }
        var source: String? = null
        if (def.viaGoogle) {
            // "Headline - Reuters": the publisher is in <source>; Google's description is only a link
            val src = oneLine(clean(n.textOf("source")))
            if (src.isNotEmpty()) {
                if (title.endsWith(" - $src", ignoreCase = true)) title = title.substring(0, title.length - src.length - 3).trimEnd()
                // "Bloomberg.com" and "Bloomberg" are the same publisher
                source = if (src.equals(def.name + ".com", ignoreCase = true)) def.name else src
            }
            sum = ""
        }
        // "FinancialJuice: headline", and the SNB's "2026-11-26 - headline"
        val pre = def.name + ":"
        if (title.startsWith(pre, ignoreCase = true)) title = title.substring(pre.length).trim()
        title = title.replace(SNB_DATE, "")
        if (title.isEmpty()) return null
        return RawItem(title, link(n), sum, source, parseDate(date))
    }

    private fun link(n: XNode): String {
        var other: String? = null
        for (c in n.children) {
            if (c.name != "link") continue
            val href = c.attrs["href"]
            if (href == null) {
                val t = c.allText().trim()
                if (t.isNotEmpty()) return t
                continue
            }
            val rel = c.attrs["rel"]
            if (rel == null || rel == "alternate") return href.trim()
            if (other == null) other = href.trim()
        }
        val guid = n.textOf("guid")
        if (guid.startsWith("http")) return guid
        return other ?: ""
    }

    private val AMP_FIX = Regex("&(?!(?:amp|lt|gt|quot|apos|#[0-9]+|#x[0-9a-fA-F]+);)")
    private val DOCTYPE = Regex("<!DOCTYPE[^>]*>", RegexOption.IGNORE_CASE)
    private val XML_DECL = Regex("^\\s*<\\?xml[^>]*\\?>")

    private fun parseXml(data: ByteArray): XNode =
        try {
            pull { it.setInput(ByteArrayInputStream(data), null) }
        } catch (e: Exception) {
            // HTML entities (&nbsp;) or a stray & in a feed: escape them and try again
            val text = decode(data).replace(AMP_FIX, "&amp;").replace(DOCTYPE, "").replace(XML_DECL, "")
            pull { it.setInput(StringReader(text)) }
        }

    private fun pull(setInput: (XmlPullParser) -> Unit): XNode {
        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false
        val p = factory.newPullParser()
        setInput(p)
        val root = XNode("#root")
        val stack = arrayListOf(root)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> {
                    val n = XNode(local(p.name))
                    for (i in 0 until p.attributeCount) n.attrs[local(p.getAttributeName(i))] = p.getAttributeValue(i)
                    stack[stack.size - 1].children.add(n)
                    stack.add(n)
                }
                XmlPullParser.END_TAG -> if (stack.size > 1) stack.removeAt(stack.size - 1)
                XmlPullParser.TEXT -> stack[stack.size - 1].text.append(p.text)
            }
            ev = p.next()
        }
        return root
    }

    private fun local(n: String): String = n.substringAfter(':')

    private fun decode(data: ByteArray): String {
        if (data.size >= 3 && data[0] == 0xEF.toByte() && data[1] == 0xBB.toByte() && data[2] == 0xBF.toByte())
            return String(data, 3, data.size - 3, Charsets.UTF_8)
        val head = String(data, 0, minOf(300, data.size), Charsets.ISO_8859_1)
        Regex("encoding=[\"']([A-Za-z0-9_\\-]+)[\"']").find(head)?.let {
            try {
                return String(data, Charset.forName(it.groupValues[1]))
            } catch (e: Exception) {
            }
        }
        return String(data, Charsets.UTF_8)
    }

    // ---------------------------------------------------------------- text

    private val SCRIPT = Regex("<(script|style)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE)
    private val BREAK = Regex("<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<[^>]+>")
    private val SPACES = Regex("[ \\t\\xA0]+")
    private val LINES = Regex(" *\\r?\\n[ \\r\\n]*")
    private val WS = Regex("\\s+")

    /** Text: tags out, entities decoded, paragraphs kept. */
    fun clean(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        var t = s.replace(SCRIPT, " ").replace(BREAK, "\n").replace(TAG, " ")
        t = decodeEntities(t)
        t = t.replace(SPACES, " ").replace(LINES, "\n")
        return t.trim()
    }

    fun oneLine(s: String?): String = (s ?: "").replace(WS, " ").trim()

    fun key(title: String): String {
        val sb = StringBuilder(title.length)
        for (c in title.lowercase()) if (c.isLetterOrDigit()) sb.append(c)
        return sb.toString()
    }

    private val ENTITY = Regex("&(#[0-9]+|#[xX][0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);")
    private val NAMED = mapOf(
        "amp" to 38, "lt" to 60, "gt" to 62, "quot" to 34, "apos" to 39, "nbsp" to 160,
        "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216, "rsquo" to 8217, "sbquo" to 8218,
        "ldquo" to 8220, "rdquo" to 8221, "bdquo" to 8222, "hellip" to 8230, "bull" to 8226,
        "middot" to 183, "euro" to 8364, "pound" to 163, "yen" to 165, "cent" to 162,
        "copy" to 169, "reg" to 174, "trade" to 8482, "deg" to 176, "plusmn" to 177,
        "times" to 215, "divide" to 247, "frac12" to 189, "frac14" to 188, "frac34" to 190,
        "laquo" to 171, "raquo" to 187, "prime" to 8242, "minus" to 8722,
        "aacute" to 225, "eacute" to 233, "iacute" to 237, "oacute" to 243, "uacute" to 250,
        "Aacute" to 193, "Eacute" to 201, "Iacute" to 205, "Oacute" to 211, "Uacute" to 218,
        "agrave" to 224, "egrave" to 232, "igrave" to 236, "ograve" to 242, "ugrave" to 249,
        "acirc" to 226, "ecirc" to 234, "icirc" to 238, "ocirc" to 244, "ucirc" to 251,
        "auml" to 228, "euml" to 235, "iuml" to 239, "ouml" to 246, "uuml" to 252,
        "Auml" to 196, "Ouml" to 214, "Uuml" to 220, "szlig" to 223, "ccedil" to 231,
        "Ccedil" to 199, "ntilde" to 241, "Ntilde" to 209, "atilde" to 227, "otilde" to 245,
        "aring" to 229, "Aring" to 197, "aelig" to 230, "oslash" to 248, "Oslash" to 216,
        "scaron" to 353, "Scaron" to 352, "zcaron" to 382, "Zcaron" to 381, "ccaron" to 269, "Ccaron" to 268,
    )

    fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        return ENTITY.replace(s) { m ->
            val e = m.groupValues[1]
            val cp = when {
                e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)
                e.startsWith("#") -> e.substring(1).toIntOrNull()
                else -> NAMED[e]
            }
            if (cp == null || cp <= 0 || cp > 0x10FFFF) m.value else String(Character.toChars(cp))
        }
    }

    // ---------------------------------------------------------------- dates

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val RFC = Regex("(\\d{1,2})\\s+([A-Za-z]{3})[A-Za-z]*\\.?\\s+(\\d{2,4})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\s*([A-Za-z]+|[+-]\\d{2}:?\\d{2})?")

    /** RFC 822 (Sun, 29 Nov 2026 20:17:47 GMT / -0600 / EST, seconds optional) or ISO 8601; no zone = UTC. */
    fun parseDate(s: String?): Long? {
        if (s.isNullOrBlank()) return null
        val t = s.trim()
        val m = RFC.find(t)
        if (m != null) {
            val mon = MONTHS.indexOf(m.groupValues[2].lowercase()) + 1
            if (mon > 0) {
                return try {
                    var year = m.groupValues[3].toInt()
                    if (year < 100) year += 2000
                    val ldt = LocalDateTime.of(year, mon, m.groupValues[1].toInt(), m.groupValues[4].toInt(),
                        m.groupValues[5].toInt(), m.groupValues[6].ifEmpty { "0" }.toInt())
                    ldt.toInstant(ZoneOffset.UTC).toEpochMilli() - zoneMinutes(m.groupValues[7]) * 60_000L
                } catch (e: Exception) {
                    null
                }
            }
        }
        try {
            return OffsetDateTime.parse(t).toInstant().toEpochMilli()
        } catch (e: Exception) {
        }
        try {
            return LocalDateTime.parse(t.replace(' ', 'T')).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: Exception) {
        }
        return null
    }

    private fun zoneMinutes(z: String): Int {
        if (z.isEmpty()) return 0
        if (z[0] == '+' || z[0] == '-') {
            val d = z.substring(1).replace(":", "")
            val v = d.substring(0, 2).toInt() * 60 + d.substring(2, 4).toInt()
            return if (z[0] == '-') -v else v
        }
        return when (z.uppercase()) {
            "EST" -> -300; "EDT" -> -240; "CST" -> -360; "CDT" -> -300
            "MST" -> -420; "MDT" -> -360; "PST" -> -480; "PDT" -> -420
            "BST" -> 60; "CET" -> 60; "CEST" -> 120; "JST" -> 540
            "AEST" -> 600; "AEDT" -> 660; "NZST" -> 720; "NZDT" -> 780
            else -> 0   // GMT, UT, UTC, Z and anything unknown
        }
    }

    // ---------------------------------------------------------------- calendar

    /** ForexFactory's week: [{"title","country","date":"2026-11-29T05:15:00-05:00","impact","forecast","previous"}] */
    fun parseCalendar(data: ByteArray): List<CalEvent> {
        val arr = JSONArray(String(data, Charsets.UTF_8))
        val list = ArrayList<CalEvent>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = try {
                OffsetDateTime.parse(o.optString("date")).toInstant().toEpochMilli()
            } catch (e: Exception) {
                continue
            }
            list.add(CalEvent(t, o.optString("country").trim(), o.optString("impact").trim(), o.optString("title").trim(),
                o.optString("forecast").trim(), o.optString("previous").trim()))
        }
        list.sortBy { it.time }
        return list.distinctBy { it.key }   // a repeated entry would repeat a list key
    }
}
