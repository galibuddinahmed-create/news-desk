package com.galib.newsdesk

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/** Times in the phone's time zone, worded like the Windows app. */
object Fmt {
    private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val DHM = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)
    private val DMHM = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)
    private val FULL = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)
    private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)

    fun local(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

    fun hm(ms: Long): String = HM.format(local(ms))
    fun full(ms: Long): String = FULL.format(local(ms))
    fun utcHm(ms: Long): String = HM.format(Instant.ofEpochMilli(ms).atZone(ZoneId.of("UTC")))

    /** 13:05 today, Fri 13:05 this week, 27 Nov 13:05 before. */
    fun time(ms: Long): String {
        val t = local(ms)
        val today = LocalDate.now()
        val days = ChronoUnit.DAYS.between(t.toLocalDate(), today)
        return when {
            days == 0L -> HM.format(t)
            days in 1..6 -> DHM.format(t)
            else -> DMHM.format(t)
        }
    }

    fun day(d: LocalDate): String {
        val today = LocalDate.now()
        val name = DAY.format(d)
        return when (d) {
            today -> "Today · $name"
            today.plusDays(1) -> "Tomorrow · $name"
            today.minusDays(1) -> "Yesterday · $name"
            else -> name
        }
    }

    /** in 2h 05m / now / 12m ago */
    fun ago(t: Long, now: Long): String {
        val m = (t - now) / 60_000.0
        if (abs(m) < 1) return "now"
        val d = span(abs(m))
        return if (m > 0) "in $d" else "$d ago"
    }

    private fun span(minutes: Double): String {
        val m = floor(minutes).toInt()
        return when {
            m < 60 -> "${m}m"
            m < 48 * 60 -> "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m"
            else -> "${m / 1440}d"
        }
    }

    fun every(s: Int): String = when {
        s % 3600 == 0 -> "${s / 3600} h"
        s % 60 == 0 -> "${s / 60} min"
        else -> "$s s"
    }
}
