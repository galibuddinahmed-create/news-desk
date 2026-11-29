package com.galib.newsdesk

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object Notifier {
    private const val CH_IMPORTANT = "important"
    private const val CH_ALL = "headlines"
    private const val CH_CAL = "calendar"
    private const val CH_LIVE = "live"
    private const val GROUP = "news"
    private const val SUMMARY_ID = 1
    const val LIVE_ID = 2
    const val EXTRA_KEY = "item_key"
    const val EXTRA_TAB = "tab"
    private const val BLUE = 0xFF1C64B9.toInt()

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_IMPORTANT, "Important headlines", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Rate decisions, interventions, missiles, tariffs ... (the ! words in tags.txt)"
            },
            NotificationChannel(CH_ALL, "Every new headline", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_CAL, "Calendar warnings", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "5 minutes before each high-impact event"
            },
            NotificationChannel(CH_LIVE, "Live mode", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while live mode keeps checking the feeds"
                setShowBadge(false)
            },
        ))
    }

    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    private fun openIntent(ctx: Context, key: String?, tab: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_TAB, tab)
        if (key != null) i.putExtra(EXTRA_KEY, key)
        return PendingIntent.getActivity(ctx, (key ?: "tab$tab").hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** New headlines: important ones if that's on, all of them if "every new headline" is on; never filtered-out kinds. */
    fun alert(ctx: Context, items: List<NewsItem>) {
        if (items.isEmpty() || !canPost(ctx)) return
        val s = Prefs.state.value
        val shown = items.filter { !it.hidden && it.kind !in s.hiddenKinds && ((it.important && s.notifyImportant) || s.notifyAll) }
        if (shown.isEmpty()) return
        for (n in shown.take(6)) {
            val tags = if (n.tags.isNotEmpty()) " · " + n.tags.joinToString(" ") else ""
            val b = NotificationCompat.Builder(ctx, if (n.important) CH_IMPORTANT else CH_ALL)
                .setSmallIcon(R.drawable.ic_stat_news)
                .setColor(BLUE)
                .setContentTitle(n.source + tags)
                .setContentText(n.title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(n.title))
                .setWhen(n.time)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setGroup(GROUP)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(if (n.important) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(openIntent(ctx, n.key, 0))
            post(ctx, n.key.hashCode(), b.build())
        }
        if (shown.size > 1) {
            val sum = NotificationCompat.Builder(ctx, if (shown.any { it.important }) CH_IMPORTANT else CH_ALL)
                .setSmallIcon(R.drawable.ic_stat_news)
                .setColor(BLUE)
                .setContentTitle("${shown.size} new headlines")
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(openIntent(ctx, null, 0))
                .build()
            post(ctx, SUMMARY_ID, sum)
        }
    }

    /** 5 minutes before a high-impact event, with a countdown to it. */
    fun calendarWarning(ctx: Context, title: String, ccy: String, forecast: String, previous: String, time: Long) {
        if (!canPost(ctx)) return
        val fp = listOfNotNull(forecast.ifEmpty { null }?.let { "forecast $it" }, previous.ifEmpty { null }?.let { "previous $it" }).joinToString(", ")
        val b = NotificationCompat.Builder(ctx, CH_CAL)
            .setSmallIcon(R.drawable.ic_stat_news)
            .setColor(BLUE)
            .setContentTitle("$ccy high impact: $title")
            .setContentText(if (fp.isEmpty()) "In 5 minutes" else "In 5 minutes · $fp")
            .setWhen(time)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setTimeoutAfter(maxOf(60_000L, time - System.currentTimeMillis() + 10 * 60_000L))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent(ctx, null, 1))
        post(ctx, "$time|$ccy|$title".hashCode(), b.build())
    }

    /** The live service's own quiet notification. */
    fun live(ctx: Context): Notification {
        val st = Store.status.value
        val last = st.maxOfOrNull { it.lastCheck } ?: 0L
        val ok = st.count { it.enabled && it.fails == 0 && it.lastCheck > 0 }
        val text = if (last == 0L) "Starting" else "Checked ${Fmt.hm(last)} · $ok of ${st.count { it.enabled }} feeds OK"
        return NotificationCompat.Builder(ctx, CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat_news)
            .setColor(BLUE)
            .setContentTitle("NewsDesk live")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent(ctx, null, 0))
            .build()
    }

    fun updateLive(ctx: Context) {
        if (canPost(ctx)) post(ctx, LIVE_ID, live(ctx))
    }

    @SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, n: Notification) {
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (e: SecurityException) {
        }
    }
}
