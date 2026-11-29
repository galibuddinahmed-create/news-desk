package com.galib.newsdesk

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

// How NewsDesk keeps checking when its screen isn't open:
//   PollWorker   every 15 minutes (Android's minimum), always
//   LiveService  every 20 s while live mode is on (a foreground service with a quiet notification)
//   Alarms       an exact alarm 5 minutes before each high-impact calendar event

class NewsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Store.init(this)
        Notifier.channels(this)
        PollWorker.schedule(this)
    }
}

class PollWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx)
        Store.init(ctx)
        Notifier.alert(ctx, Store.refreshDue())
        Store.saveNow()
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val req = PeriodicWorkRequestBuilder<PollWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("poll", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        Store.init(this)
        try {
            ServiceCompat.startForeground(this, Notifier.LIVE_ID, Notifier.live(this),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Prefs.state.value.live) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop == null) {
            loop = scope.launch {
                while (isActive) {
                    Notifier.alert(this@LiveService, Store.refreshDue())
                    Notifier.updateLive(this@LiveService)
                    delay(20_000)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        Store.saveNow()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, LiveService::class.java))
            } catch (e: Exception) {
                // Android refuses to start it from the background; the next app start does it
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, LiveService::class.java))
        }
    }
}

object Alarms {
    private const val WARN = 5 * 60_000L
    private const val ACTION = "com.galib.newsdesk.CALENDAR_WARNING"

    /** An exact alarm 5 minutes before each coming high-impact event (the calendar's currency filter applies). */
    fun schedule(ctx: Context, events: List<CalEvent>) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val sp = ctx.getSharedPreferences("alarms", Context.MODE_PRIVATE)
        for (code in sp.getStringSet("codes", emptySet()) ?: emptySet()) {
            code.toIntOrNull()?.let { am.cancel(pending(ctx, it, null)) }
        }
        val s = Prefs.state.value
        val now = System.currentTimeMillis()
        val codes = HashSet<String>()
        if (s.calWarn) {
            val coming = events.filter { it.impact == "High" && it.time - WARN > now && (s.calCcy.isEmpty() || it.currency == s.calCcy) }
            for (e in coming.take(40)) {
                val code = e.key.hashCode()
                val pi = pending(ctx, code, e)
                val at = e.time - WARN
                try {
                    if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                    else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                    codes.add(code.toString())
                } catch (ex: SecurityException) {
                }
            }
        }
        sp.edit().putStringSet("codes", codes).apply()
    }

    private fun pending(ctx: Context, code: Int, e: CalEvent?): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION)
        if (e != null) {
            i.putExtra("title", e.title).putExtra("ccy", e.currency).putExtra("forecast", e.forecast)
                .putExtra("previous", e.previous).putExtra("time", e.time)
        }
        return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Prefs.init(ctx)
        if (!Prefs.state.value.calWarn) return
        val title = intent.getStringExtra("title") ?: return
        Notifier.calendarWarning(ctx, title, intent.getStringExtra("ccy") ?: "", intent.getStringExtra("forecast") ?: "",
            intent.getStringExtra("previous") ?: "", intent.getLongExtra("time", System.currentTimeMillis()))
    }
}

/** After a restart (or an update): the alarms again, the worker, and live mode if it was on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        Prefs.init(app)
        Store.init(app)
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                Store.ready()
                Alarms.schedule(app, Store.calendar.value)
                PollWorker.schedule(app)
                if (Prefs.state.value.live) LiveService.start(app)
            } finally {
                result.finish()
            }
        }
    }
}
