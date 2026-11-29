package com.galib.newsdesk

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// The headlines, the calendar and each feed's state, shared by the screens, the live service
// and the background worker (one process). Saved to files/store.json. The merge and back-off
// rules are a copy of MainForm.cs's Apply / Merge: change both.

private class FeedRuntime {
    var etag: String? = null
    var lastModified: String? = null
    var nextDue = 0L
    var lastCheck = 0L
    var lastOk = 0L                   // 0: never read on this phone (no alerts from the first read)
    var newest = 0L
    var fails = 0
    var count = 0
    var status = "waiting"
}

object Store {
    private const val KEEP_DAYS = 7
    private const val MAX_ITEMS = 3000
    private const val FRESH_MINUTES = 30
    private const val DAY = 86_400_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val refreshing = Mutex()
    private var loadJob: Deferred<Unit>? = null
    private var saveJob: Job? = null

    private var feeds: List<FeedDef> = emptyList()
    private var feedByName: Map<String, FeedDef> = emptyMap()
    private var tags = TagSet()
    private val runtime = HashMap<String, FeedRuntime>()
    private val byKey = HashMap<String, NewsItem>()
    private val list = ArrayList<NewsItem>()          // newest first
    private var cal: List<CalEvent> = emptyList()
    private var calChanged = false

    private val _items = MutableStateFlow<List<NewsItem>>(emptyList())
    private val _calendar = MutableStateFlow<List<CalEvent>>(emptyList())
    private val _status = MutableStateFlow<List<FeedStatus>>(emptyList())
    private val _meta = MutableStateFlow(Meta())
    private val _busy = MutableStateFlow(false)
    val items: StateFlow<List<NewsItem>> = _items
    val calendar: StateFlow<List<CalEvent>> = _calendar
    val status: StateFlow<List<FeedStatus>> = _status
    val meta: StateFlow<Meta> = _meta
    val busy: StateFlow<Boolean> = _busy

    fun init(ctx: Context) {
        synchronized(lock) {
            if (loadJob != null) return
            app = ctx.applicationContext
            FeedReader.userAgent = "NewsDesk-Android/${BuildConfig.VERSION_NAME} (personal feed reader)"
            loadJob = scope.async { load() }
        }
    }

    suspend fun ready() {
        loadJob?.await()
    }

    // ------------------------------------------------------------ loading and saving

    private fun load() {
        val problems = ArrayList<String>()
        val defs = Config.parseFeeds(asset("feeds.txt"), problems)
        val tagSet = TagSet.parse(asset("tags.txt"), problems)
        synchronized(lock) {
            feeds = defs
            feedByName = defs.associateBy { it.name.lowercase() }
            tags = tagSet
            for (d in defs) runtime.getOrPut(d.name) { FeedRuntime() }
            readSaved()
            _meta.value = Meta(defs, ArrayList(tagSet.order), problems)
        }
        publish()
    }

    private fun asset(name: String): String = app.assets.open(name).bufferedReader().use { it.readText() }

    private val file: File get() = File(app.filesDir, "store.json")

    private fun readSaved() {
        val f = file
        if (!f.exists()) return
        try {
            val o = JSONObject(f.readText())
            val oldest = System.currentTimeMillis() - KEEP_DAYS * DAY
            val arr = o.optJSONArray("items") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val j = arr.getJSONObject(i)
                val time = j.getLong("t")
                if (time < oldest) continue
                val title = j.getString("ti")
                val key = FeedReader.key(title)
                if (key.length < 6 || byKey.containsKey(key)) continue
                val feed = j.getString("f")
                val item = retag(NewsItem(key, time, j.optLong("s", time), feed, j.optString("k"), j.optString("so", feed), title,
                    j.optString("su"), j.optString("l"), strings(j.optJSONArray("a")), unread = j.optBoolean("u", false)))
                byKey[key] = item
                list.add(item)
            }
            list.sortByDescending { it.time }
            o.optJSONObject("feeds")?.let { fo ->
                for (name in fo.keys()) {
                    val r = runtime[name] ?: continue
                    val j = fo.getJSONObject(name)
                    r.etag = j.optString("e").ifEmpty { null }
                    r.lastModified = j.optString("m").ifEmpty { null }
                    r.nextDue = j.optLong("n")
                    r.lastCheck = j.optLong("c")
                    r.lastOk = j.optLong("o")
                    r.newest = j.optLong("w")
                    r.fails = j.optInt("x")
                    r.count = j.optInt("k")
                    r.status = j.optString("st", "waiting")
                }
            }
            o.optJSONArray("cal")?.let { ca ->
                val events = ArrayList<CalEvent>()
                for (i in 0 until ca.length()) {
                    val j = ca.getJSONObject(i)
                    events.add(CalEvent(j.getLong("t"), j.optString("c"), j.optString("i"), j.optString("ti"), j.optString("f"), j.optString("p")))
                }
                cal = events
            }
        } catch (e: Exception) {
            // a damaged file: start again from the feeds
        }
    }

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        return List(a.length()) { a.getString(it) }
    }

    private fun scheduleSave() {
        synchronized(lock) {
            saveJob?.cancel()
            saveJob = scope.launch {
                delay(1500)
                saveNow()
            }
        }
    }

    /** Write store.json now (the worker and the service call it before they stop). */
    fun saveNow() {
        if (loadJob?.isCompleted != true) return
        val json = synchronized(lock) { toJson().toString() }
        try {
            val tmp = File(app.filesDir, "store.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(file)) {
                file.writeText(json)
                tmp.delete()
            }
        } catch (e: Exception) {
        }
    }

    private fun toJson(): JSONObject {
        val o = JSONObject()
        val arr = JSONArray()
        for (it in list) {
            val j = JSONObject()
            j.put("t", it.time).put("s", it.seen).put("f", it.feed).put("k", it.kind).put("so", it.source)
            j.put("ti", it.title).put("su", if (it.summary.length > 1500) it.summary.substring(0, 1500) + " ..." else it.summary)
            j.put("l", it.link).put("u", it.unread)
            if (it.also.isNotEmpty()) j.put("a", JSONArray(it.also))
            arr.put(j)
        }
        o.put("items", arr)
        val fo = JSONObject()
        for ((name, r) in runtime) {
            fo.put(name, JSONObject().put("e", r.etag ?: "").put("m", r.lastModified ?: "").put("n", r.nextDue).put("c", r.lastCheck)
                .put("o", r.lastOk).put("w", r.newest).put("x", r.fails).put("k", r.count).put("st", r.status))
        }
        o.put("feeds", fo)
        val ca = JSONArray()
        for (e in cal) ca.put(JSONObject().put("t", e.time).put("c", e.currency).put("i", e.impact).put("ti", e.title).put("f", e.forecast).put("p", e.previous))
        o.put("cal", ca)
        return o
    }

    // ------------------------------------------------------------ reading the feeds

    /**
     * Reads every feed that is due (force: also the ones not due yet, but never one in back-off,
     * and the calendar at most every 15 minutes). Returns the new headlines worth an alert:
     * unread, from a feed read before on this phone. Only one refresh runs at a time.
     */
    suspend fun refreshDue(force: Boolean = false): List<NewsItem> {
        ready()
        if (!refreshing.tryLock()) return emptyList()
        try {
            val now = System.currentTimeMillis()
            val disabled = Prefs.state.value.disabledFeeds
            val due = synchronized(lock) {
                feeds.filter { d ->
                    val r = runtime.getValue(d.name)
                    d.name !in disabled && (now >= r.nextDue ||
                        (force && r.fails == 0 && (!d.isCalendar || now - r.lastCheck >= 15 * 60_000L)))
                }.map { d ->
                    val r = runtime.getValue(d.name)
                    r.status = "checking..."
                    Triple(d, r.etag, r.lastModified)
                }
            }
            if (due.isEmpty()) return emptyList()
            _busy.value = true
            publishStatus()
            val results = coroutineScope {
                due.map { (d, etag, lm) -> async(Dispatchers.IO) { d to FeedReader.fetch(d, etag, lm) } }.awaitAll()
            }
            val alerts = ArrayList<NewsItem>()
            val changedCal: Boolean
            synchronized(lock) {
                calChanged = false
                val t = System.currentTimeMillis()
                for ((d, r) in results) alerts.addAll(apply(d, r, t))
                trim(t)
                changedCal = calChanged
            }
            publish()
            scheduleSave()
            if (changedCal) Alarms.schedule(app, cal)
            return alerts
        } finally {
            _busy.value = false
            refreshing.unlock()
        }
    }

    private fun apply(d: FeedDef, r: FetchResult, now: Long): List<NewsItem> {
        val rt = runtime.getValue(d.name)
        rt.lastCheck = now
        if (r.error != null) {
            rt.fails++
            rt.status = r.error
            // 2 min or the feed's own interval, up to 15 min, times the failures in a row; at most an hour
            var wait = minOf(3600, minOf(maxOf(d.every, 120), 900) * minOf(rt.fails, 5))
            if (r.retryAfter > wait) wait = minOf(r.retryAfter, 3600)
            rt.nextDue = now + wait * 1000L
            return emptyList()
        }
        rt.fails = 0
        rt.nextDue = now + d.every * 1000L
        r.etag?.let { rt.etag = it }
        r.lastModified?.let { rt.lastModified = it }
        val readBefore = rt.lastOk > 0
        rt.lastOk = now
        if (r.notModified) {
            rt.status = "OK, no change"
            return emptyList()
        }
        r.events?.let {
            cal = it
            rt.count = it.size
            rt.status = "OK"
            calChanged = true
            return emptyList()
        }
        val raw = r.items ?: return emptyList()
        val alerts = ArrayList<NewsItem>()
        var added = 0
        for (x in raw) {
            x.time?.let { if (it > rt.newest) rt.newest = it }
            val item = merge(x, d, now, readBefore) ?: continue
            added++
            if (item.unread && readBefore) alerts.add(item)
        }
        rt.count = raw.size
        rt.status = if (added > 0 && readBefore) "OK, $added new" else "OK"
        return alerts
    }

    private fun merge(x: RawItem, d: FeedDef, now: Long, readBefore: Boolean): NewsItem? {
        val key = FeedReader.key(x.title)
        if (key.length < 6) return null
        val old = byKey[key]
        if (old != null) {
            // the same headline from another feed (Investing.com repeats Reuters, for one)
            if (!old.feed.equals(d.name, ignoreCase = true) && d.name !in old.also) replace(old, old.copy(also = old.also + d.name))
            return null
        }
        var t = x.time ?: now
        // Google News gives some stories a date without a time (00:00 UTC): after the first read, one that turns up now is new now
        if (x.time != null && d.viaGoogle && readBefore && t % DAY == 0L) t = now
        if (t > now) t = now
        if (t < now - KEEP_DAYS * DAY) return null
        val item = retag(NewsItem(key, t, now, d.name, d.kind, x.source ?: d.name, x.title, x.summary, x.link,
            unread = now - t <= FRESH_MINUTES * 60_000L))
        byKey[key] = item
        list.add(insertPos(t), item)
        return item
    }

    private fun retag(it: NewsItem): NewsItem {
        val d = feedByName[it.feed.lowercase()]
        val (t, important) = tags.apply(it.title, d?.tags ?: emptyList())
        val hidden = tags.hidden(it.title)
        return it.copy(kind = d?.kind ?: it.kind, tags = t, important = important, hidden = hidden, unread = it.unread && !hidden)
    }

    private fun insertPos(t: Long): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (list[mid].time >= t) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun replace(old: NewsItem, upd: NewsItem) {
        val i = list.indexOfFirst { it.key == old.key }
        if (i >= 0) list[i] = upd
        byKey[upd.key] = upd
    }

    private fun trim(now: Long) {
        val oldest = now - KEEP_DAYS * DAY
        while (list.isNotEmpty() && (list.size > MAX_ITEMS || list[list.size - 1].time < oldest)) {
            byKey.remove(list[list.size - 1].key)
            list.removeAt(list.size - 1)
        }
    }

    // ------------------------------------------------------------ read state

    fun markRead(key: String) {
        synchronized(lock) {
            val old = byKey[key] ?: return
            if (!old.unread) return
            replace(old, old.copy(unread = false))
        }
        publishItems()
        scheduleSave()
    }

    fun markAllRead() {
        synchronized(lock) {
            for (i in list.indices) {
                if (!list[i].unread) continue
                val u = list[i].copy(unread = false)
                list[i] = u
                byKey[u.key] = u
            }
        }
        publishItems()
        scheduleSave()
    }

    // ------------------------------------------------------------ to the screens

    private fun publish() {
        publishItems()
        _calendar.value = synchronized(lock) { cal }
        publishStatus()
    }

    private fun publishItems() {
        _items.value = synchronized(lock) { ArrayList(list) }
    }

    fun publishStatus() {
        val disabled = Prefs.state.value.disabledFeeds
        _status.value = synchronized(lock) {
            feeds.map { d ->
                val r = runtime.getValue(d.name)
                FeedStatus(d.name, d.kind, d.every, d.url, d.name !in disabled, r.status, r.fails, r.count, r.newest, r.lastCheck, r.nextDue)
            }
        }
    }
}
