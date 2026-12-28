package dev.yzewe.rynet.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.CoverSource
import dev.yzewe.rynet.data.Flow
import dev.yzewe.rynet.data.Part
import dev.yzewe.rynet.data.Piece
import dev.yzewe.rynet.data.Route
import dev.yzewe.rynet.data.Routes
import dev.yzewe.rynet.data.RuleAction
import dev.yzewe.rynet.data.RuleCover
import dev.yzewe.rynet.data.Selection
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Status
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.data.Traffic
import dev.yzewe.rynet.data.VpnState
import dev.yzewe.rynet.data.What
import dev.yzewe.rynet.vpn.RynetService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val POLL_MS = 1500L
private const val APPS_MAX = 5
private const val INTO_MAX = 12
private const val CLIMB_MS = 380L

private fun browsers(ctx: Context): Set<String> {
    val open = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
    return ctx.packageManager.queryIntentActivities(open, PackageManager.MATCH_ALL).mapTo(HashSet()) { it.activityInfo.packageName }
}

private class Verdict(val look: Named, val action: RuleAction, val servers: List<Selection>, val route: Route?, val rest: Boolean)

@Composable
fun TrafficScreen(settings: Settings, onChange: (Settings) -> Unit, onBack: () -> Unit, preview: List<Flow>? = null) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val apps = rememberApps()
    val labels = remember(apps) { apps.associate { it.pkg to it.label } + (ctx.packageName to ctx.getString(R.string.app_name)) }
    val sel = remember { Subs.active(ctx) }
    val now = remember(settings, sel) { settings.on(sel) }
    val servers = remember(now) { Routes.servers(now.routes).entries.associate { (list, tag) -> tag to list } }
    var flows by remember { mutableStateOf(preview) }
    var on by remember { mutableStateOf(preview != null) }
    var climber by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (preview == null) {
        LaunchedEffect(lifecycle, now) {
            val web = withContext(Dispatchers.IO) { runCatching { browsers(ctx) }.getOrDefault(emptySet()) }
            flows?.takeIf { it.isNotEmpty() }?.let { list ->
                flows = list.map { it.copy(old = true) }
                delay(POLL_MS)
            }
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val status = VpnState.load(ctx).status
                    on = status.active
                    if (status == Status.On) {
                        val was = flows.orEmpty()
                        val found = withContext(Dispatchers.IO) { runCatching { Traffic.group(Traffic.parse(RynetService.traffic(ctx)), web) }.getOrDefault(emptyList()) }
                        val next = Traffic.order(was, found, list.isScrollInProgress)
                        climber = Traffic.climber(was, next)
                        flows = next
                    } else if (!on || flows == null) {
                        flows = emptyList()
                    }
                    delay(POLL_MS)
                }
            }
        }
    }
    LaunchedEffect(climber) {
        delay(CLIMB_MS)
        climber = null
    }
    val past = flows.orEmpty().filter { it.old }.mapNotNull { it.piece }
    val moved by produceState(emptyMap<Piece, Verdict>(), past, now) { value = withContext(Dispatchers.IO) { verdicts(ctx, now, sel, past) { res.look(it, labels) } } }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf<Verdict?>(null) }
    val checked by produceState(emptyList<Verdict>(), query, now, apps) { value = withContext(Dispatchers.IO) { check(ctx, now, sel, query, apps) { res.look(it, labels) } } }
    PageScaffold(stringResource(R.string.traffic_title), onBack = onBack, list = list) {
        item(key = "find") { SearchField(query, { query = it }, Modifier.padding(bottom = 12.dp).fillMaxWidth(), stringResource(R.string.traffic_find), MaterialTheme.colorScheme.card) }
        if (query.isNotBlank()) {
            itemsIndexed(checked, key = { _, v -> v.look.pieces[0].value }) { i, v ->
                val by = if (v.route != null) res.title(v.route, res.looks(v.route.what, labels)) else null
                TrafficLine(v.look, if (by != null) stringResource(R.string.traffic_by, by) else if (v.rest) stringResource(R.string.traffic_by_rest) else stringResource(R.string.traffic_by_sub), v, i, checked.size) { picked = v }
            }
            if (checked.isEmpty()) item(key = "nothing") { EmptyPage(Glyph.Search, stringResource(R.string.routes_found_nothing), stringResource(R.string.traffic_find_text), top = 48.dp) }
            return@PageScaffold
        }
        val rows = flows
        if (rows == null) {
            item(key = "loading") { LateLoading() }
            return@PageScaffold
        }
        if (rows.isEmpty()) {
            item(key = "empty") { EmptyPage(Glyph.Pulse, stringResource(if (on) R.string.traffic_empty else R.string.traffic_off_title), stringResource(if (on) R.string.traffic_empty_text else R.string.traffic_off_text), top = 48.dp) }
        }
        itemsIndexed(rows, key = { _, f -> f.key }) { i, f ->
            val piece = f.piece
            val look = piece?.let { res.look(it, labels) } ?: Named(f.host, emptyList())
            fun way(to: String) = if (to in servers) RuleAction.Server else RuleAction.of(to) ?: RuleAction.Proxy
            val part = f.also.map(::way).minus(way(f.to)).firstOrNull()?.let { a ->
                if (a == RuleAction.Block) stringResource(R.string.traffic_part_block) else stringResource(R.string.traffic_part, stringResource(a.title).replaceFirstChar { it.lowercase() })
            }
            val note = listOfNotNull(bytes(res, f.bytes).takeIf { f.bytes >= 1024 }, f.app.takeIf { it.isNotEmpty() && f.host.isNotEmpty() }?.let { labels[it] ?: it }, part).joinToString(" · ").ifEmpty { null }
            val v = moved[piece]?.takeIf { f.old } ?: Verdict(look, way(f.to), servers[f.to].orEmpty(), null, false)
            val climbs = f.key == climber
            TrafficLine(look, note, v, i, rows.size, Modifier.animateItem(fadeInSpec = Springs.effects(), placementSpec = Springs.spatial(), fadeOutSpec = Springs.effects()).zIndex(if (climbs) 1f else 0f), climbs) { if (piece != null) picked = v }
        }
        if ((now.directApps().isNotEmpty() || now.vpnOnlyApps().isNotEmpty()) && rows.isNotEmpty()) {
            item(key = "direct") { Text(stringResource(R.string.traffic_direct_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 12.dp)) }
        }
    }
    picked?.let { v -> SendSheet(v, settings, labels, { picked = null }, onChange) }
}

private fun check(ctx: Context, s: Settings, sel: Selection?, query: String, apps: List<App>, look: (Piece) -> Named): List<Verdict> {
    val q = query.trim()
    if (q.isEmpty()) return emptyList()
    val site = Routes.guess(q.substringAfter("://").substringBefore('/'))?.takeIf { it.part == Part.Site || it.part == Part.Net && !it.value.startsWith(Routes.GEOIP) }
    val pieces = listOfNotNull(site) + apps.filter { it.label.contains(q, true) }.sortedBy { it.system }.take(APPS_MAX).map { Piece(Part.App, it.pkg) }
    return verdicts(ctx, s, sel, pieces, look).values.toList()
}

private fun verdicts(ctx: Context, s: Settings, sel: Selection?, pieces: List<Piece>, look: (Piece) -> Named): Map<Piece, Verdict> {
    if (pieces.isEmpty()) return emptyMap()
    val subscription = RuleCover.subscription(ctx, sel)
    val sources = RuleCover.of(s.routes) + RuleCover.of(s.routing, subscription)
    val found: Map<Piece, CoverSource> = runCatching { RuleCover.find(ctx, s.geoSources, pieces, sources) }.getOrDefault(emptyMap())
    val only = s.vpnOnlyApps()
    return pieces.associateWith { p ->
        val by = found[p]
        when {
            p.part == Part.App && only.isNotEmpty() && p.value !in only -> Verdict(look(p), RuleAction.Direct, emptyList(), null, true)
            by == null -> Verdict(look(p), RuleCover.rest(s.routing, subscription), emptyList(), null, true)
            else -> Verdict(look(p), by.entry.action, by.route?.servers.orEmpty(), by.route, false)
        }
    }
}

@Composable
private fun TrafficLine(look: Named, note: String?, v: Verdict, index: Int, count: Int, modifier: Modifier = Modifier, held: Boolean = false, onClick: () -> Unit) {
    Line(index, count, { Mark(look, 40.dp) }, look.name, note, modifier, held = held, onClick = onClick) { DestPill(rememberDest(v.action, v.servers), Modifier.widthIn(max = 168.dp)) }
}

@Composable
private fun SendSheet(v: Verdict, settings: Settings, labels: Map<String, String>, onDismiss: () -> Unit, onChange: (Settings) -> Unit) {
    val res = LocalResources.current
    val old = remember { settings.routes.firstOrNull { it.what == What.of(v.look.pieces) && it.except.size == 0 && it.rows.isEmpty() && it.scope.isEmpty() } }
    var chosen by remember { mutableStateOf<Pair<RuleAction, List<Selection>>?>(null) }
    WhereSheet(v.action, v.servers, title = v.look.name, onDismiss = {
        chosen?.let { (action, servers) ->
            val route = (old ?: Route(Routes.newId(), icon = if (v.look.app != null) 4 else 1, what = What.of(v.look.pieces))).copy(action = action, servers = servers, enabled = true)
            onChange(settings.copy(routes = listOf(route) + settings.routes.filter { it.id != route.id }))
        }
        onDismiss()
    }, top = { close ->
        val into = settings.routes.filter { it.aims && v.look.pieces !in it.what }.take(INTO_MAX)
        if (into.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.traffic_add_to), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    into.forEach { r ->
                        PlusChip(remember(r, labels) { res.title(r, res.looks(r.what, labels)) }, setIcon(r.icon)) {
                            onChange(settings.copy(routes = settings.routes.map { if (it.id == r.id) it.copy(what = it.what + v.look.pieces) else it }))
                            close()
                        }
                    }
                }
            }
        }
    }) { action, servers -> chosen = action to servers }
}
