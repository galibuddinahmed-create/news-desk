package com.galib.newsdesk

// feeds.txt and tags.txt: the same files as the Windows app (defaults\, packed as assets).
// The rules here are a copy of src\Config.cs: change both.

object Config {
    /** The kinds of feed, in the order of the filter chips. */
    val KINDS = listOf("Fast", "Wire", "Markets", "Commodities", "CB", "Research")

    fun kindLabel(kind: String): String = when (kind) {
        "Fast" -> "Fast news"
        "Wire" -> "Wires"
        "CB" -> "Central banks"
        else -> kind
    }

    /** feeds.txt: name | kind | every (s) | tags | url */
    fun parseFeeds(text: String, problems: MutableList<String>): List<FeedDef> {
        val list = ArrayList<FeedDef>()
        val names = HashSet<String>()
        text.lines().forEachIndexed { i, raw ->
            val s = raw.trim()
            if (s.isEmpty() || s.startsWith("#")) return@forEachIndexed
            val p = s.split('|')
            if (p.size < 5) {
                problems.add("feeds.txt line ${i + 1}: needs 5 parts separated by |")
                return@forEachIndexed
            }
            val name = p[0].trim()
            val kind = p[1].trim()
            // politeness floors: 30 s for a feed, 15 min for the calendar
            val every = maxOf(if (kind == "Calendar") 900 else 30, p[2].trim().toIntOrNull() ?: 300)
            val url = p.subList(4, p.size).joinToString("|").trim()
            if (name.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
                problems.add("feeds.txt line ${i + 1}: needs a name and an http(s) address")
                return@forEachIndexed
            }
            if (!names.add(name.lowercase())) {
                problems.add("feeds.txt line ${i + 1}: the name $name is used twice")
                return@forEachIndexed
            }
            list.add(FeedDef(name, kind, every, TagSet.splitList(p[3]), url))
        }
        return list
    }
}

/**
 * The tags of tags.txt, in its order. "!" marks a headline as important instead of tagging it;
 * "-" hides it. A lower-case word matches in any case; one with capitals matches as written or
 * in all capitals (Fed = Fed or FED, not "fed up"). EURUSD / EUR/USD give both currencies.
 */
class TagSet {
    private val rules = ArrayList<Pair<String, Regex>>()
    private val hide = ArrayList<Regex>()
    private val ccy = HashSet<String>()
    val order = ArrayList<String>()          // every tag but "!" and "-": the Market list

    fun add(tag: String, re: Regex) {
        if (tag == "-") {
            hide.add(re)
            return
        }
        rules.add(tag to re)
        if (tag != "!" && tag !in order) order.add(tag)
        if (tag.length == 3 && tag.uppercase() == tag) ccy.add(tag)
    }

    fun hidden(title: String): Boolean = hide.any { it.containsMatchIn(title) }

    /** The headline's tags in tags.txt's order, and whether it is important. */
    fun apply(title: String, extra: List<String>): Pair<List<String>, Boolean> {
        var important = false
        val t = ArrayList<String>()
        for (x in extra) if (x !in t) t.add(x)
        for ((tag, re) in rules) {
            if (!re.containsMatchIn(title)) continue
            if (tag == "!") important = true else if (tag !in t) t.add(tag)
        }
        for (m in PAIR.findAll(title)) {
            val a = m.groupValues[1]
            val b = m.groupValues[2]
            if (a !in ccy || b !in ccy) continue
            if (a !in t) t.add(a)
            if (b !in t) t.add(b)
        }
        t.sortBy { tag -> order.indexOf(tag).let { if (it < 0) Int.MAX_VALUE else it } }
        return t to important
    }

    companion object {
        private val PAIR = Regex("(?<![A-Za-z0-9])([A-Z]{3})/?([A-Z]{3})(?![A-Za-z0-9])")
        private const val SPECIAL = "\\.[]{}()*+?^\$|"

        /** tags.txt: TAG = word, word, phrase */
        fun parse(text: String, problems: MutableList<String>): TagSet {
            val set = TagSet()
            text.lines().forEachIndexed { i, raw ->
                val s = raw.trim()
                if (s.isEmpty() || s.startsWith("#")) return@forEachIndexed
                val eq = s.indexOf('=')
                if (eq <= 0) {
                    problems.add("tags.txt line ${i + 1}: expected TAG = word, word")
                    return@forEachIndexed
                }
                val words = splitList(s.substring(eq + 1))
                if (words.isEmpty()) return@forEachIndexed
                val pattern = "(?<![\\p{L}\\p{N}])(?:" + words.joinToString("|") { wordPattern(it) } + ")(?![\\p{L}\\p{N}])"
                try {
                    set.add(s.substring(0, eq).trim(), Regex(pattern))
                } catch (e: Exception) {
                    problems.add("tags.txt line ${i + 1}: ${e.message}")
                }
            }
            return set
        }

        fun wordPattern(w: String): String {
            val esc = escape(w)
            if (w == w.lowercase()) return "(?i:$esc)"
            val up = w.uppercase()
            if (up == w) return esc
            return esc + "|" + escape(up)
        }

        private fun escape(w: String): String = buildString {
            for (c in w) {
                when {
                    c == ' ' -> append("\\s+")
                    SPECIAL.indexOf(c) >= 0 -> append('\\').append(c)
                    else -> append(c)
                }
            }
        }

        fun splitList(s: String): List<String> = s.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
