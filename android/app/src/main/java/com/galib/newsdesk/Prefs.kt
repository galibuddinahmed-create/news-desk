package com.galib.newsdesk

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The phone's settings and filters. */
data class Settings(
    val market: String = "",
    val importantOnly: Boolean = false,
    val hiddenKinds: Set<String> = emptySet(),
    val disabledFeeds: Set<String> = emptySet(),
    val notifyImportant: Boolean = true,
    val notifyAll: Boolean = false,
    val calWarn: Boolean = true,
    val calHigh: Boolean = true,
    val calMedium: Boolean = true,
    val calLow: Boolean = false,
    val calPast: Boolean = false,
    val calCcy: String = "",
    val live: Boolean = false,
    val black: Boolean = true,
    val askedNotify: Boolean = false,
)

object Prefs {
    private lateinit var sp: SharedPreferences
    private val _state = MutableStateFlow(Settings())
    val state: StateFlow<Settings> = _state

    fun init(ctx: Context) {
        synchronized(this) {
            if (::sp.isInitialized) return
            sp = ctx.applicationContext.getSharedPreferences("newsdesk", Context.MODE_PRIVATE)
            val d = Settings()
            _state.value = Settings(
                market = sp.getString("market", d.market) ?: "",
                importantOnly = sp.getBoolean("important_only", d.importantOnly),
                hiddenKinds = sp.getStringSet("hidden_kinds", d.hiddenKinds)?.toSet() ?: emptySet(),
                disabledFeeds = sp.getStringSet("disabled_feeds", d.disabledFeeds)?.toSet() ?: emptySet(),
                notifyImportant = sp.getBoolean("notify_important", d.notifyImportant),
                notifyAll = sp.getBoolean("notify_all", d.notifyAll),
                calWarn = sp.getBoolean("cal_warn", d.calWarn),
                calHigh = sp.getBoolean("cal_high", d.calHigh),
                calMedium = sp.getBoolean("cal_medium", d.calMedium),
                calLow = sp.getBoolean("cal_low", d.calLow),
                calPast = sp.getBoolean("cal_past", d.calPast),
                calCcy = sp.getString("cal_ccy", d.calCcy) ?: "",
                live = sp.getBoolean("live", d.live),
                black = sp.getBoolean("black", d.black),
                askedNotify = sp.getBoolean("asked_notify", d.askedNotify),
            )
        }
    }

    fun update(change: (Settings) -> Settings) {
        val s = synchronized(this) {
            val s = change(_state.value)
            _state.value = s
            s
        }
        sp.edit()
            .putString("market", s.market)
            .putBoolean("important_only", s.importantOnly)
            .putStringSet("hidden_kinds", HashSet(s.hiddenKinds))
            .putStringSet("disabled_feeds", HashSet(s.disabledFeeds))
            .putBoolean("notify_important", s.notifyImportant)
            .putBoolean("notify_all", s.notifyAll)
            .putBoolean("cal_warn", s.calWarn)
            .putBoolean("cal_high", s.calHigh)
            .putBoolean("cal_medium", s.calMedium)
            .putBoolean("cal_low", s.calLow)
            .putBoolean("cal_past", s.calPast)
            .putString("cal_ccy", s.calCcy)
            .putBoolean("live", s.live)
            .putBoolean("black", s.black)
            .putBoolean("asked_notify", s.askedNotify)
            .apply()
    }
}
