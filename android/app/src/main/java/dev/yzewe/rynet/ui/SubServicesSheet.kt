package dev.yzewe.rynet.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.Service
import dev.yzewe.rynet.data.ServiceCheck
import dev.yzewe.rynet.data.ServiceCheck.Access
import dev.yzewe.rynet.data.Sub
import dev.yzewe.rynet.data.Subs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val AT_ONCE = 4

@Composable
internal fun SubServicesSheet(sub: Sub, servers: List<Profile>, services: List<Service>, current: String?, onPick: (Profile) -> Unit, onServices: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val list = rememberLazyListState()
    val found = remember(sub.id) { mutableStateMapOf<String, Map<String, Access>>().apply { servers.forEach { p -> ServiceCheck.cached(p).takeIf { it.isNotEmpty() }?.let { put(p.remarks, it) } } } }
    var waiting by remember(sub.id) { mutableStateOf(emptySet<String>()) }
    var total by remember(sub.id) { mutableIntStateOf(0) }
    var round by remember(sub.id) { mutableIntStateOf(0) }
    var open by remember(sub.id) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(sub.id, services, round) {
        val todo = if (round > 0) servers else servers.filter { p -> found[p.remarks].let { f -> f == null || services.any { it.probe !in f } || ServiceCheck.opened(services, f) == null } }
        total = todo.size
        waiting = todo.map { it.remarks }.toSet()
        if (todo.isEmpty()) return@LaunchedEffect
        try {
            val file = withContext(Dispatchers.IO) { Subs.source(ctx, sub.id) } ?: return@LaunchedEffect
            val gate = Semaphore(AT_ONCE)
            coroutineScope {
                todo.forEach { p ->
                    launch {
                        gate.withPermit {
                            found[p.remarks] = withContext(Dispatchers.IO) { ServiceCheck.run(ctx, sub.id, file, p, services) }
                            waiting -= p.remarks
                        }
                    }
                }
            }
        } finally {
            waiting = emptySet()
        }
    }
    val rows = servers.map { p -> p to found[p.remarks]?.let { ServiceCheck.opened(services, it) ?: -1 } }
        .sortedByDescending { (p, n) -> if (n == null || n < 0 && p.remarks in waiting) -1 else if (n < 0) -2 else n }
    val busy = waiting.isNotEmpty()
    AppSheet(
        title = stringResource(R.string.servers_services),
        onDismiss = onDismiss,
        topDivider = list.canScrollBackward,
        bottomDivider = list.canScrollForward,
        footer = {
            Row(Modifier.sheetFooter(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircleIconButton(Glyph.Edit, stringResource(R.string.servers_services_edit), onServices, size = 56.dp, container = c.inner)
                PillButton(
                    if (busy) stringResource(R.string.servers_services_progress, total - waiting.size, total) else stringResource(R.string.servers_services_again),
                    { round++ },
                    Modifier.weight(1f),
                    enabled = !busy,
                    accent = false,
                    container = c.inner,
                    contentColor = c.onSurface,
                    leading = { BusyIcon(busy, Glyph.Refresh) }
                )
            }
        }
    ) {
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(Segments.Gap)) {
            itemsIndexed(rows, key = { _, (p, _) -> p.remarks }) { i, (p, n) ->
                ServerServices(
                    p, services, found[p.remarks].orEmpty(), n, p.remarks in waiting, p.remarks == current, p.remarks in open, Segments.shape(i, rows.size),
                    Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = Springs.spatial()),
                    onOpen = { open = if (p.remarks in open) open - p.remarks else open + p.remarks }
                ) { onPick(p) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServerServices(p: Profile, services: List<Service>, found: Map<String, Access>, opened: Int?, busy: Boolean, current: Boolean, open: Boolean, shape: Shape, modifier: Modifier, onOpen: () -> Unit, onPick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val turn by animateFloatAsState(if (open) 180f else 0f, Springs.spatial(), label = "arrow")
    val shown = remember(services, found) { ServiceCheck.shown(services, found) }
    val text = if (current) c.onSecondaryContainer else c.onSurface
    val quiet = if (current) c.onSecondaryContainer else c.onSurfaceVariant
    val ready = opened != null && opened >= 0
    Column(modifier.fillMaxWidth().clip(shape).background(if (current) c.secondaryContainer else c.card)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(onClick = onPick).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            FlagIcon(p.flag, Modifier.size(width = 36.dp, height = 27.dp), MaterialTheme.shapes.small)
            Spacer(Modifier.width(12.dp))
            Text(p.name, style = MaterialTheme.typography.bodyLarge, color = text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            when {
                busy -> LoadingIndicator(Modifier.size(24.dp), color = if (current) text else c.primary)

                opened == null -> {}

                opened < 0 -> Text(stringResource(R.string.auto_not_responding), style = MaterialTheme.typography.labelLarge, color = quiet)

                else -> Text(
                    stringResource(R.string.servers_services_count, opened, services.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (opened == services.size && !current) c.primary else quiet
                )
            }
            IconButton(onClick = onOpen, enabled = ready, colors = IconButtonDefaults.iconButtonColors(contentColor = text)) {
                Icon(Glyph.ExpandMore, stringResource(if (open) R.string.servers_services_hide else R.string.servers_services_show), modifier = Modifier.rotate(turn))
            }
        }
        Unroll(open && ready) {
            ServiceGrid(services, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) { s, cell -> AccessChip(s, cell, shown[s.probe], busy = false) }
        }
    }
}
