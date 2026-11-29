package com.galib.newsdesk.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.galib.newsdesk.Notifier
import com.galib.newsdesk.Prefs
import com.galib.newsdesk.Store
import kotlinx.coroutines.delay

@Composable
fun App(openKey: MutableState<String?>, openTab: MutableState<Int?>) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val items by Store.items.collectAsStateWithLifecycle()
    val s by Prefs.state.collectAsStateWithLifecycle()
    val unread = remember(items, s.hiddenKinds) { items.count { it.unread && !it.hidden && it.kind !in s.hiddenKinds } }

    LaunchedEffect(openTab.value, openKey.value) {
        openTab.value?.let { tab = it; openTab.value = null }
        if (openKey.value != null) tab = 0
    }
    // while the screen is open: read whatever feeds are due, every 15 s
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                Notifier.alert(ctx, Store.refreshDue())
                delay(15_000)
            }
        }
    }

    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 }, label = { Text("News") },
                    icon = {
                        BadgedBox(badge = { if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) } }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                        }
                    },
                )
                NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, label = { Text("Calendar") },
                    icon = { Icon(Icons.Filled.DateRange, contentDescription = null) })
                NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, label = { Text("Sources") },
                    icon = { Icon(Icons.Filled.Info, contentDescription = null) })
                NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, label = { Text("Settings") },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) })
            }
        },
    ) { pad ->
        val bottom = pad.calculateBottomPadding()
        when (tab) {
            0 -> HeadlinesScreen(bottom, openKey)
            1 -> CalendarScreen(bottom)
            2 -> SourcesScreen(bottom)
            else -> SettingsScreen(bottom)
        }
    }
}
