package com.galib.newsdesk.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galib.newsdesk.Alarms
import com.galib.newsdesk.CalEvent
import com.galib.newsdesk.Fmt
import com.galib.newsdesk.Prefs
import com.galib.newsdesk.Settings
import com.galib.newsdesk.Store

private const val CURRENT_MS = 15 * 60_000L     // an event stays "current" for 15 minutes after its time

private fun calShown(e: CalEvent, s: Settings, now: Long): Boolean {
    val impactOn = when (e.impact) {
        "High" -> s.calHigh
        "Medium" -> s.calMedium
        else -> s.calLow
    }
    if (!impactOn) return false
    if (s.calCcy.isNotEmpty() && e.currency != s.calCcy) return false
    if (!s.calPast && e.time < now - CURRENT_MS) return false
    return true
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun CalendarScreen(bottom: Dp) {
    val cal by Store.calendar.collectAsStateWithLifecycle()
    val statuses by Store.status.collectAsStateWithLifecycle()
    val s by Prefs.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val now by rememberNow(15_000)
    val minute = now / 60_000
    val shown = remember(cal, s, minute) { cal.filter { calShown(it, s, now) } }
    val next = remember(shown, minute) { shown.firstOrNull { it.time >= now - 60_000 } }
    val nextHigh = remember(cal, s.calCcy, minute) {
        cal.firstOrNull { it.impact == "High" && it.time >= now - 60_000 && (s.calCcy.isEmpty() || it.currency == s.calCcy) }
    }
    val byDay = remember(shown) { shown.groupBy { Fmt.local(it.time).toLocalDate() } }
    val currencies = remember(cal) { cal.map { it.currency }.filter { it.isNotEmpty() }.distinct().sorted() }
    val calFeed = statuses.firstOrNull { it.kind == "Calendar" }

    Column(Modifier.fillMaxSize().padding(bottom = bottom)) {
        TopAppBar(
            title = {
                Column {
                    Text("Calendar", style = MaterialTheme.typography.titleLarge)
                    val sub = when {
                        cal.isEmpty() && calFeed != null && calFeed.fails > 0 -> "ForexFactory: ${calFeed.status}, next try ${Fmt.hm(calFeed.nextDue)}"
                        cal.isEmpty() -> "Reading ForexFactory's week..."
                        nextHigh == null -> "No more high-impact events this week"
                        else -> "Next high: ${nextHigh.currency} ${nextHigh.title}, ${Fmt.ago(nextHigh.time, now)}"
                    }
                    Text(sub, style = MaterialTheme.typography.labelSmall, color = Palette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            actions = {
                IconButton(onClick = {
                    Prefs.update { it.copy(calWarn = !it.calWarn) }
                    Alarms.schedule(ctx, cal)
                }) {
                    Icon(Icons.Filled.Notifications, "Warn 5 minutes before high impact", tint = if (s.calWarn) Palette.Accent else Palette.Muted)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        CalFilters(s, currencies, ctx)
        LazyColumn(Modifier.fillMaxSize()) {
            for ((day, events) in byDay) {
                stickyHeader(key = "d$day") {
                    Text(
                        Fmt.day(day),
                        style = MaterialTheme.typography.labelLarge, color = Palette.Accent,
                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                items(events, key = { it.key }) { e -> CalRow(e, now, e === next) }
            }
            if (shown.isEmpty() && cal.isNotEmpty()) {
                item { Text("No events match the filters.", modifier = Modifier.padding(24.dp), color = Palette.Muted) }
            }
        }
    }
}

@Composable
private fun CalFilters(s: Settings, currencies: List<String>, ctx: android.content.Context) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(selected = s.calHigh, onClick = { Prefs.update { it.copy(calHigh = !it.calHigh) } }, label = { Text("High") })
        FilterChip(selected = s.calMedium, onClick = { Prefs.update { it.copy(calMedium = !it.calMedium) } }, label = { Text("Medium") })
        FilterChip(selected = s.calLow, onClick = { Prefs.update { it.copy(calLow = !it.calLow) } }, label = { Text("Low, holidays") })
        Box {
            FilterChip(
                selected = s.calCcy.isNotEmpty(), onClick = { open = true },
                label = { Text(s.calCcy.ifEmpty { "All currencies" }) },
                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
            )
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("All currencies") }, onClick = {
                    Prefs.update { it.copy(calCcy = "") }
                    Alarms.schedule(ctx, Store.calendar.value)
                    open = false
                })
                for (c in currencies) {
                    DropdownMenuItem(text = { Text(c) }, onClick = {
                        Prefs.update { it.copy(calCcy = c) }
                        Alarms.schedule(ctx, Store.calendar.value)
                        open = false
                    })
                }
            }
        }
        FilterChip(selected = s.calPast, onClick = { Prefs.update { it.copy(calPast = !it.calPast) } }, label = { Text("Past") })
    }
}

@Composable
private fun CalRow(e: CalEvent, now: Long, isNext: Boolean) {
    val past = e.time < now - CURRENT_MS
    val color = when {
        past -> Palette.Muted
        e.impact == "High" -> Palette.High
        e.impact == "Medium" -> Palette.Medium
        e.impact == "Low" -> Palette.Low
        else -> Palette.Muted
    }
    val text = if (past) Palette.Muted else MaterialTheme.colorScheme.onSurface
    val weight = if (isNext) FontWeight.Bold else FontWeight.Normal
    Row(
        Modifier.fillMaxWidth()
            .background(if (isNext) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(76.dp)) {
            Text(Fmt.hm(e.time), style = MaterialTheme.typography.titleSmall, color = text, fontWeight = weight)
            Text(Fmt.ago(e.time, now), style = MaterialTheme.typography.labelSmall, color = if (isNext) Palette.Accent else Palette.Muted)
        }
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${e.currency}  ${e.title}", style = MaterialTheme.typography.bodyMedium, color = text, fontWeight = weight)
            val fp = listOfNotNull(
                e.forecast.ifEmpty { null }?.let { "forecast $it" },
                e.previous.ifEmpty { null }?.let { "previous $it" },
            ).joinToString(" · ")
            if (fp.isNotEmpty()) Text(fp, style = MaterialTheme.typography.labelSmall, color = Palette.Muted)
        }
        Text(e.impact, style = MaterialTheme.typography.labelSmall, color = color)
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
}
