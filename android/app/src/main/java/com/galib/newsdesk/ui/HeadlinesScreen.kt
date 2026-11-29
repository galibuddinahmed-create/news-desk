package com.galib.newsdesk.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galib.newsdesk.Config
import com.galib.newsdesk.FeedStatus
import com.galib.newsdesk.Fmt
import com.galib.newsdesk.Meta
import com.galib.newsdesk.NewsItem
import com.galib.newsdesk.Notifier
import com.galib.newsdesk.Prefs
import com.galib.newsdesk.Settings
import com.galib.newsdesk.Store
import kotlinx.coroutines.launch

private const val MAX_SHOWN = 1500

private fun passes(n: NewsItem, s: Settings, words: List<String>): Boolean {
    if (n.hidden || n.kind in s.hiddenKinds) return false
    if (s.importantOnly && !n.important) return false
    if (s.market.isNotEmpty() && s.market !in n.tags) return false
    for (w in words) {
        if (!n.title.contains(w, true) && !n.summary.contains(w, true) && !n.source.contains(w, true)) return false
    }
    return true
}

fun statusLine(st: List<FeedStatus>, count: Int): String {
    val on = st.filter { it.enabled }
    val last = on.maxOfOrNull { it.lastCheck } ?: 0L
    val ok = on.count { it.fails == 0 && it.lastCheck > 0 }
    val bad = on.count { it.fails > 0 }
    return (if (last == 0L) "Starting" else "Checked ${Fmt.hm(last)}") + " · $ok of ${on.size} OK" +
        (if (bad > 0) " · $bad failing" else "") + " · $count headlines"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeadlinesScreen(bottom: Dp, openKey: MutableState<String?>) {
    val items by Store.items.collectAsStateWithLifecycle()
    val statuses by Store.status.collectAsStateWithLifecycle()
    val meta by Store.meta.collectAsStateWithLifecycle()
    val s by Prefs.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var openedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pulling by remember { mutableStateOf(false) }
    val words = remember(query) { query.trim().split(' ').filter { it.isNotEmpty() } }
    val shown = remember(items, s.market, s.importantOnly, s.hiddenKinds, words) {
        items.asSequence().filter { passes(it, s, words) }.take(MAX_SHOWN).toList()
    }
    val listState = rememberLazyListState()
    val now by rememberNow(30_000)

    // a headline tapped in a notification
    LaunchedEffect(openKey.value, items) {
        val k = openKey.value ?: return@LaunchedEffect
        if (items.any { it.key == k }) {
            openedKey = k
            Store.markRead(k)
            openKey.value = null
        }
    }

    fun refresh() {
        scope.launch {
            pulling = true
            Notifier.alert(ctx, Store.refreshDue(force = true))
            pulling = false
        }
    }

    Column(Modifier.fillMaxSize().padding(bottom = bottom)) {
        TopAppBar(
            title = {
                Column {
                    Text("NewsDesk", style = MaterialTheme.typography.titleLarge)
                    Text(statusLine(statuses, items.size), style = MaterialTheme.typography.labelSmall, color = Palette.Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            actions = {
                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, "Search") }
                IconButton(onClick = { Store.markAllRead() }) { Icon(Icons.Filled.Done, "Mark all read") }
                IconButton(onClick = { refresh() }) { Icon(Icons.Filled.Refresh, "Check all now") }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        if (searching) {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                singleLine = true, placeholder = { Text("Search headlines") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        FilterRow(s, meta)
        PullToRefreshBox(isRefreshing = pulling, onRefresh = { refresh() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(shown, key = { it.key }) { n ->
                    HeadlineRow(n) {
                        openedKey = n.key
                        Store.markRead(n.key)
                    }
                }
                if (shown.isEmpty()) {
                    item {
                        Text(
                            if (items.isEmpty()) "Reading the feeds..." else "No headlines match the filters.",
                            modifier = Modifier.padding(24.dp), color = Palette.Muted,
                        )
                    }
                }
            }
            // new headlines arrived above while reading further down
            val above by remember { derivedStateOf { listState.firstVisibleItemIndex } }
            val newAbove = if (above > 0) shown.take(above).count { it.unread } else 0
            if (newAbove > 0) {
                Surface(
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                ) {
                    Text("↑ $newAbove new", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    openedKey?.let { k ->
        val n = items.firstOrNull { it.key == k }
        if (n == null) openedKey = null else DetailSheet(n, now) { openedKey = null }
    }
}

@Composable
private fun FilterRow(s: Settings, meta: Meta) {
    var marketOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(selected = s.importantOnly, onClick = { Prefs.update { it.copy(importantOnly = !it.importantOnly) } },
            label = { Text("Important") })
        Box {
            FilterChip(
                selected = s.market.isNotEmpty(), onClick = { marketOpen = true },
                label = { Text(s.market.ifEmpty { "All markets" }) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            )
            DropdownMenu(expanded = marketOpen, onDismissRequest = { marketOpen = false }) {
                DropdownMenuItem(text = { Text("All markets") }, onClick = { Prefs.update { it.copy(market = "") }; marketOpen = false })
                for (t in meta.tagOrder) {
                    DropdownMenuItem(text = { Text(t) }, onClick = { Prefs.update { it.copy(market = t) }; marketOpen = false })
                }
            }
        }
        for (k in meta.kinds) {
            FilterChip(
                selected = k !in s.hiddenKinds,
                onClick = { Prefs.update { it.copy(hiddenKinds = if (k in it.hiddenKinds) it.hiddenKinds - k else it.hiddenKinds + k) } },
                label = { Text(Config.kindLabel(k)) },
            )
        }
    }
}

@Composable
private fun HeadlineRow(n: NewsItem, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (n.unread) {
                Box(Modifier.size(7.dp).background(Palette.Accent, CircleShape))
                Spacer(Modifier.width(7.dp))
            }
            Text(Fmt.time(n.time), style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
            Text(
                "  ·  " + n.source, style = MaterialTheme.typography.labelMedium,
                color = if (n.kind == "CB") Palette.Bank else Palette.Muted,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.weight(1f))
            if (n.tags.isNotEmpty()) {
                Text(n.tags.take(4).joinToString(" "), style = MaterialTheme.typography.labelSmall, color = Palette.Accent, maxLines = 1)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            n.title,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 21.sp),
            fontWeight = if (n.unread) FontWeight.SemiBold else FontWeight.Normal,
            color = if (n.important) Palette.Important else MaterialTheme.colorScheme.onSurface,
        )
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailSheet(n: NewsItem, now: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text(n.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = if (n.important) Palette.Important else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(8.dp))
            val via = if (n.source != n.feed) " (via ${n.feed})" else ""
            Text("${n.source}$via · ${Config.kindLabel(n.kind)}", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
            Text("${Fmt.full(n.time)} your time (${Fmt.utcHm(n.time)} UTC) · ${Fmt.ago(n.time, now)}",
                style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
            val tags = (n.tags + if (n.important) listOf("important") else emptyList()).joinToString(", ")
            if (tags.isNotEmpty()) Text("Tags: $tags", style = MaterialTheme.typography.labelMedium, color = Palette.Accent)
            if (n.also.isNotEmpty()) Text("Also from: ${n.also.joinToString(", ")}", style = MaterialTheme.typography.labelMedium, color = Palette.Muted)
            Spacer(Modifier.height(14.dp))
            Text(
                n.summary.ifEmpty { "This feed gives the headline only. Open the article for the story." },
                style = MaterialTheme.typography.bodyLarge,
                color = if (n.summary.isEmpty()) Palette.Muted else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { openLink(ctx, n.link) }, enabled = n.link.startsWith("http")) { Text("Open article") }
                OutlinedButton(onClick = { share(ctx, n) }) { Text("Share") }
            }
        }
    }
}

private fun openLink(ctx: Context, link: String) {
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
    }
}

private fun share(ctx: Context, n: NewsItem) {
    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, n.title + "\n" + n.link)
    try {
        ctx.startActivity(Intent.createChooser(i, "Share headline").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
    }
}
