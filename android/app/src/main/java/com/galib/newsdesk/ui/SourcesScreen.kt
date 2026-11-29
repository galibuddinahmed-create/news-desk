package com.galib.newsdesk.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galib.newsdesk.Config
import com.galib.newsdesk.FeedStatus
import com.galib.newsdesk.Fmt
import com.galib.newsdesk.Notifier
import com.galib.newsdesk.Prefs
import com.galib.newsdesk.Store
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(bottom: Dp) {
    val statuses by Store.status.collectAsStateWithLifecycle()
    val meta by Store.meta.collectAsStateWithLifecycle()
    val items by Store.items.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().padding(bottom = bottom)) {
        TopAppBar(
            title = {
                Column {
                    Text("Sources", style = MaterialTheme.typography.titleLarge)
                    Text(statusLine(statuses, items.size), style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            actions = {
                IconButton(onClick = { scope.launch { Notifier.alert(ctx, Store.refreshDue(force = true)) } }) {
                    Icon(Icons.Filled.Refresh, "Check all now")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        LazyColumn(Modifier.fillMaxSize()) {
            if (meta.problems.isNotEmpty()) {
                item {
                    Text(meta.problems.joinToString("\n"), color = Palette.Important, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp))
                }
            }
            items(statuses, key = { it.name }) { f -> SourceRow(f) }
            item {
                Text(
                    "Personal use only: these are the publishers' free feeds, not for passing on. NewsDesk asks politely: " +
                        "it sends If-None-Match / If-Modified-Since so an unchanged feed costs nothing, and backs off after an error. " +
                        "Reuters and Bloomberg headlines come through Google News, minutes behind the wire. " +
                        "The lists are the Windows app's feeds.txt and tags.txt.",
                    style = MaterialTheme.typography.bodySmall, color = Palette.Muted, modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun SourceRow(f: FeedStatus) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(f.name, style = MaterialTheme.typography.titleSmall)
            Text("${Config.kindLabel(f.kind)} · every ${Fmt.every(f.every)}", style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
            val (text, color) = when {
                !f.enabled -> "Off" to Palette.Muted
                f.fails > 0 -> "${f.status} (try ${f.fails}, next ${Fmt.hm(f.nextDue)})" to Palette.Important
                f.lastCheck == 0L -> "Waiting" to Palette.Muted
                else -> {
                    val newest = if (f.newest > 0) " · newest ${Fmt.time(f.newest)}" else ""
                    "${f.status} · ${f.count} items$newest · checked ${Fmt.hm(f.lastCheck)}" to Palette.Ok
                }
            }
            Text(text, style = MaterialTheme.typography.labelSmall, color = color)
        }
        Switch(
            checked = f.enabled,
            onCheckedChange = { on ->
                Prefs.update { it.copy(disabledFeeds = if (on) it.disabledFeeds - f.name else it.disabledFeeds + f.name) }
                Store.publishStatus()
            },
        )
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}
