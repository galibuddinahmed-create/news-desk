package com.galib.newsdesk

// Times are epoch milliseconds (UTC); the screens show them in the phone's time zone.

data class FeedDef(
    val name: String,
    val kind: String,          // Fast, Wire, Markets, Commodities, CB, Research, Calendar
    val every: Int,            // seconds between checks
    val tags: List<String>,    // added to every headline from this feed
    val url: String,
) {
    val viaGoogle: Boolean get() = url.contains("news.google.com", ignoreCase = true)
    val isCalendar: Boolean get() = kind == "Calendar"
}

/** One item as a feed gives it. */
data class RawItem(
    val title: String,
    val link: String,
    val summary: String,
    val source: String?,       // the publisher, for Google News items
    val time: Long?,
)

data class NewsItem(
    val key: String,           // the headline in lower case, letters and digits only: the de-duplication key
    val time: Long,            // published (first seen if the feed gives no time)
    val seen: Long,            // first seen on this phone
    val feed: String,
    val kind: String,
    val source: String,
    val title: String,
    val summary: String,
    val link: String,
    val also: List<String> = emptyList(),   // other feeds that had the same headline
    val tags: List<String> = emptyList(),
    val important: Boolean = false,         // matched a "!" word in tags.txt
    val hidden: Boolean = false,            // matched a "-" word in tags.txt: never shown
    val unread: Boolean = false,            // new, not opened yet
)

data class CalEvent(
    val time: Long,
    val currency: String,
    val impact: String,        // High, Medium, Low, Holiday ...
    val title: String,
    val forecast: String,
    val previous: String,
) {
    val key: String get() = "$time|$currency|$title"
}

/** A feed's state, for the Sources screen. */
data class FeedStatus(
    val name: String,
    val kind: String,
    val every: Int,
    val url: String,
    val enabled: Boolean,
    val status: String,
    val fails: Int,
    val count: Int,
    val newest: Long,
    val lastCheck: Long,
    val nextDue: Long,
)

/** What the lists gave, for the filters. */
data class Meta(
    val feeds: List<FeedDef> = emptyList(),
    val tagOrder: List<String> = emptyList(),
    val problems: List<String> = emptyList(),
) {
    val kinds: List<String>
        get() {
            val present = feeds.map { it.kind }.filter { it != "Calendar" }.distinct()
            return Config.KINDS.filter { it in present } + present.filter { it !in Config.KINDS }
        }
}
