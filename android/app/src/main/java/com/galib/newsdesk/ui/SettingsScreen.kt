package com.galib.newsdesk.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galib.newsdesk.Alarms
import com.galib.newsdesk.BuildConfig
import com.galib.newsdesk.LiveService
import com.galib.newsdesk.Prefs
import com.galib.newsdesk.Store

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(bottom: Dp) {
    val ctx = LocalContext.current
    val s by Prefs.state.collectAsStateWithLifecycle()
    val meta by Store.meta.collectAsStateWithLifecycle()
    // re-read the system's answers when coming back from its settings screens
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumed++ }
    val notifications = remember(resumed) { NotificationManagerCompat.from(ctx).areNotificationsEnabled() }
    val unrestricted = remember(resumed) {
        ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottom)) {
        TopAppBar(
            title = { Text("Settings", style = MaterialTheme.typography.titleLarge) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Section("Alerts")
            SwitchRow("Important headlines", "A notification for rate decisions, interventions, missiles, tariffs ... (the ! words in tags.txt)",
                s.notifyImportant) { v -> Prefs.update { it.copy(notifyImportant = v) } }
            SwitchRow("Every new headline", "Quiet notifications for all the rest too. Busy in London and New York hours.",
                s.notifyAll) { v -> Prefs.update { it.copy(notifyAll = v) } }
            SwitchRow("Calendar warning", "5 minutes before each high-impact event" + (if (s.calCcy.isNotEmpty()) " for ${s.calCcy}" else "") +
                ", with a countdown", s.calWarn) { v ->
                Prefs.update { it.copy(calWarn = v) }
                Alarms.schedule(ctx, Store.calendar.value)
            }

            Section("Background")
            SwitchRow(
                "Live mode",
                "Keeps checking the fast feeds every minute, even with NewsDesk closed, and shows a small silent notification " +
                    "while it does. Uses a little more battery. Off: Android lets NewsDesk check every 15 minutes.",
                s.live,
            ) { v ->
                Prefs.update { it.copy(live = v) }
                if (v) LiveService.start(ctx) else LiveService.stop(ctx)
            }

            Section("POCO / HyperOS")
            ActionRow(
                "Notifications",
                if (notifications) "Allowed" else "Off: NewsDesk can't alert you",
                if (notifications) Palette.Ok else Palette.Important,
                if (notifications) "Settings" else "Allow",
            ) { openNotificationSettings(ctx) }
            ActionRow(
                "Battery",
                if (unrestricted) "No restrictions" else "Restricted: HyperOS may stop background checks and live mode",
                if (unrestricted) Palette.Ok else Palette.Medium,
                "Change",
            ) { askUnrestricted(ctx) }
            ActionRow(
                "Autostart",
                "HyperOS won't start NewsDesk in the background (checks, alarms after a restart) unless Autostart is on",
                Palette.Muted,
                "Open",
            ) { openAutostart(ctx) }
            Text(
                "For live mode on HyperOS, also lock NewsDesk in Recents (open Recents, press and hold its card, tap the lock) " +
                    "so clearing Recents doesn't stop it.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )

            Section("Display")
            SwitchRow("Pure black", "A black background: easier on the eyes at night and on the OLED screen's battery",
                s.black) { v -> Prefs.update { it.copy(black = v) } }

            Section("About")
            Text(
                "NewsDesk for Android ${BuildConfig.VERSION_NAME}. Reads ${meta.feeds.count { !it.isCalendar }} free feeds and " +
                    "ForexFactory's calendar: the same lists as the Windows app. Times are in your phone's time zone. " +
                    "Personal use only.",
                style = MaterialTheme.typography.bodySmall, color = Palette.Muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.labelLarge, color = Palette.Accent,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp))
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(text, style = MaterialTheme.typography.bodySmall, color = Palette.Muted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ActionRow(title: String, state: String, stateColor: Color, button: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(state, style = MaterialTheme.typography.bodySmall, color = stateColor)
        }
        TextButton(onClick = onClick) { Text(button) }
    }
}

private fun start(ctx: Context, i: Intent): Boolean =
    try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

private fun appDetails(ctx: Context) {
    start(ctx, Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
}

private fun openNotificationSettings(ctx: Context) {
    val i = Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, ctx.packageName)
    if (!start(ctx, i)) appDetails(ctx)
}

@SuppressLint("BatteryLife")
private fun askUnrestricted(ctx: Context) {
    val i = Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
    if (!start(ctx, i)) appDetails(ctx)
}

// HyperOS / MIUI keep their Autostart list in the Security app; other phones: the app's details
private fun openAutostart(ctx: Context) {
    val miui = Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
    if (!start(ctx, miui)) appDetails(ctx)
}
