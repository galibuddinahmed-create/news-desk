package com.galib.newsdesk

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galib.newsdesk.ui.App
import com.galib.newsdesk.ui.NewsTheme

class MainActivity : ComponentActivity() {
    private val openKey = mutableStateOf<String?>(null)
    private val openTab = mutableStateOf<Int?>(null)
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        // light status-bar icons on the black background, whatever the phone's theme
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        preferFastestRefreshRate()
        handle(intent)

        if (Build.VERSION.SDK_INT >= 33 && !Prefs.state.value.askedNotify &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Prefs.update { it.copy(askedNotify = true) }
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Prefs.state.value.live) LiveService.start(this)

        setContent {
            val s by Prefs.state.collectAsStateWithLifecycle()
            NewsTheme(black = s.black) { App(openKey, openTab) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    // from a notification: the headline to open, or the Calendar tab
    private fun handle(i: Intent?) {
        if (i == null) return
        i.getStringExtra(Notifier.EXTRA_KEY)?.let { openKey.value = it }
        val tab = i.getIntExtra(Notifier.EXTRA_TAB, -1)
        if (tab >= 0) openTab.value = tab
    }

    // The POCO F6 Pro's screen runs at up to 120 Hz: ask for its fastest mode at the current
    // resolution while NewsDesk is open, so scrolling stays smooth (HyperOS may still decide).
    private fun preferFastestRefreshRate() {
        if (Build.VERSION.SDK_INT < 30) return
        val d = display ?: return
        val cur = d.mode
        val best = d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        if (best.modeId != cur.modeId) {
            window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
        }
    }
}
