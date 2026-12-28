@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.yzewe.rynet.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.AutoSelect
import dev.yzewe.rynet.data.AutoState
import dev.yzewe.rynet.data.Candidate
import dev.yzewe.rynet.data.NetMode
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Sub
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.data.WhitelistMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AutoWhySheet(state: AutoState?, current: dev.yzewe.rynet.data.Selection?, onPick: (dev.yzewe.rynet.data.Selection) -> Unit, onCheck: () -> Unit, onSettings: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val st = state ?: AutoState()
    val list = rememberLazyListState()
    AppSheet(
        title = stringResource(R.string.auto_why_title),
        onDismiss = onDismiss,
        topDivider = list.canScrollBackward,
        bottomDivider = list.canScrollForward,
        animateHeight = true,
        footer = {
            Row(Modifier.sheetFooter(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircleIconButton(Glyph.Auto, stringResource(R.string.auto_settings), onSettings, size = 56.dp, container = c.inner)
                PillButton(
                    if (st.running) stringResource(R.string.auto_checking) else stringResource(R.string.auto_check_now),
                    onCheck,
                    Modifier.weight(1f),
                    enabled = !st.running,
                    accent = false,
                    container = c.inner,
                    contentColor = c.onSurface,
                    leading = { BusyIcon(st.running, Glyph.Refresh) }
                )
            }
        }
    ) {
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(Segments.Gap)) {
            item(key = "net") { NetCard(st) }
            if (st.candidates.isNotEmpty()) {
                item(key = "title") {
                    Header(stringResource(R.string.auto_candidates) + if (st.total > 0) stringResource(R.string.auto_candidates_count, st.candidates.count { it.pool }, st.total) else "")
                }
                itemsIndexed(st.candidates, key = { _, it -> it.sub + "\u001f" + it.profile }) { i, x ->
                    CandidateRow(x, best = x.selection == (st.chosen ?: current), shape = Segments.shape(i, st.candidates.size)) { onPick(x.selection) }
                }
            }
        }
    }
}

@Composable
private fun NetCard(st: AutoState) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(Segments.Card).background(c.card).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.auto_network) + st.network.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                style = MaterialTheme.typography.titleSmall,
                color = c.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (st.at > 0) {
                val (label, bg, fg) = when (st.mode) {
                    NetMode.Whitelist -> Triple(stringResource(R.string.auto_whitelists), c.tertiaryContainer, c.onTertiaryContainer)
                    NetMode.Offline -> Triple(stringResource(R.string.auto_no_access), c.errorContainer, c.onErrorContainer)
                    NetMode.Free -> Triple(stringResource(R.string.auto_open_internet), c.secondaryContainer, c.onSecondaryContainer)
                }
                Chip(label, container = bg, content = fg)
            }
        }
        if (st.probes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.auto_directly), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            st.probes.forEach { p ->
                Row(Modifier.fillMaxWidth().height(36.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (p.ok) Glyph.Check else Glyph.Close, null, tint = if (p.ok) c.primary else c.error, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(p.host, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (p.ok) stringResource(R.string.auto_ms, p.ms) else stringResource(R.string.auto_unreachable),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (p.ok) c.onSurfaceVariant else c.error
                    )
                }
            }
        } else if (st.at == 0L) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.auto_not_checked), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun CandidateRow(x: Candidate, best: Boolean, shape: androidx.compose.ui.graphics.Shape, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val off = !x.ok || !x.pool
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(shape).background(if (best) c.secondaryContainer else c.card).clickable(onClick = onClick)
            .alpha(if (off) 0.6f else 1f).padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlagIcon(x.flag, Modifier.size(width = 36.dp, height = 27.dp), MaterialTheme.shapes.small)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(x.name.ifBlank { x.profile }, style = MaterialTheme.typography.bodyLarge, color = if (best) c.onSecondaryContainer else c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(
                    x.subTitle,
                    if (x.learned) stringResource(R.string.auto_restricted) else ""
                ).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = c.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        val badge = when {
            !x.ok -> stringResource(R.string.auto_not_responding) to true
            else -> null
        }
        badge?.let { (t, bad) ->
            Spacer(Modifier.width(8.dp))
            Chip(t, container = if (bad) c.errorContainer else c.inner, content = if (bad) c.onErrorContainer else c.onSurfaceVariant)
        }
        if (x.ok) {
            Spacer(Modifier.width(10.dp))
            PingText(x.ms, MaterialTheme.typography.titleMediumEmphasized)
        }
    }
}

private val AUTO_INTERVALS = listOf(5, 15, 30, 0)
private val AUTO_MARGINS = listOf(30, 50, 100)

@Composable
internal fun AutoGroup(settings: Settings, onChange: (Settings) -> Unit) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    var skipSheet by remember { mutableStateOf(false) }
    var wlSheet by remember { mutableStateOf(false) }
    var hosts by remember { mutableStateOf<Boolean?>(null) }
    val subs by produceState(emptyList<Sub>()) { value = withContext(Dispatchers.IO) { Subs.list(ctx) } }
    val transports by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            val have = AutoSelect.servers(ctx).flatMap { AutoSelect.pickable(it.second) }.map(AutoSelect::transport).toSet()
            AutoSelect.TRANSPORTS.filter { it in have }
        }
    }
    val existing by produceState<Map<String, Set<String>>?>(null) { value = withContext(Dispatchers.IO) { AutoSelect.servers(ctx).associate { (sub, list) -> sub.id to AutoSelect.pickable(list).map { it.remarks }.toSet() } } }
    val skipped = settings.autoSkip.entries.sumOf { (sub, list) -> existing?.let { e -> list.count { it in e[sub].orEmpty() } } ?: list.size }
    val on = settings.autoFeature
    Group(
        listOf(
            Item(Glyph.Auto, stringResource(R.string.auto_smart), stringResource(R.string.auto_smart_summary), on) {
                onChange(settings.copy(autoFeature = !on, autoSelect = !on))
            }
        )
    )
    Reveal(on && !settings.autoSelect) {
        Column {
            Spacer(Modifier.height(8.dp))
            Group(
                listOf(
                    Item(Glyph.Refresh, stringResource(R.string.auto_return), stringResource(R.string.auto_return_text), action = true) { onChange(settings.copy(autoSelect = true)) }
                )
            )
        }
    }
    Reveal(on) {
        Header(stringResource(R.string.auto_where))
        if (subs.size > 1) {
            Pills {
                subs.forEach { sub ->
                    val use = sub.id !in settings.autoSkipSubs
                    ToggleChip(subTitle(sub), use, small = true) {
                        onChange(settings.copy(autoSkipSubs = if (use) settings.autoSkipSubs + sub.id else settings.autoSkipSubs - sub.id))
                    }
                }
            }
        }
        Group(
            listOf(
                Item(Glyph.Block, stringResource(R.string.auto_excluded), skipSummary(settings, skipped) ?: stringResource(R.string.auto_excluded_summary)) { skipSheet = true },
                Item(Glyph.Pin, stringResource(R.string.auto_pins), stringResource(R.string.auto_pins_summary), settings.autoPins) {
                    onChange(settings.copy(autoPins = !settings.autoPins))
                }
            )
        )
        ChoiceBlock(
            stringResource(R.string.auto_wl_title),
            WhitelistMode.entries,
            settings.autoWhitelist,
            { res.getString(it.title) },
            {
                when (it) {
                    WhitelistMode.Auto -> res.getString(R.string.auto_wl_auto_summary)
                    WhitelistMode.Always -> res.getString(R.string.auto_wl_always_summary)
                    WhitelistMode.Never -> res.getString(R.string.auto_wl_never_summary)
                }
            }
        ) { onChange(settings.copy(autoWhitelist = it)) }
        Group(
            listOf(
                Item(
                    Glyph.Flag,
                    stringResource(R.string.auto_wl_fallback),
                    listOfNotNull(stringResource(R.string.auto_wl_fallback_summary), wlSummary(settings)).joinToString("\n")
                ) { wlSheet = true }
            )
        )
        ChoiceBlock(
            stringResource(R.string.auto_interval),
            AUTO_INTERVALS,
            settings.autoInterval.takeIf { it in AUTO_INTERVALS } ?: 15,
            { if (it == 0) res.getString(R.string.auto_interval_failure) else res.getString(R.string.auto_interval_min, it) }
        ) { onChange(settings.copy(autoInterval = it)) }
        ChoiceBlock(
            stringResource(R.string.auto_margin),
            AUTO_MARGINS,
            settings.autoMargin.takeIf { it in AUTO_MARGINS } ?: 50,
            { res.getString(R.string.auto_ms, it) }
        ) { onChange(settings.copy(autoMargin = it)) }
        Group(
            listOf(
                Item(Glyph.Speed, stringResource(R.string.auto_speed), stringResource(R.string.auto_speed_summary), settings.autoSpeed) { onChange(settings.copy(autoSpeed = !settings.autoSpeed)) },
                Item(Glyph.Tower, stringResource(R.string.auto_save_data), stringResource(R.string.auto_save_data_summary), settings.autoSaveData) { onChange(settings.copy(autoSaveData = !settings.autoSaveData)) },
                Item(Glyph.Bell, stringResource(R.string.auto_notify), stringResource(R.string.auto_notify_summary), settings.autoNotify) { onChange(settings.copy(autoNotify = !settings.autoNotify)) }
            )
        )
        Reveal(settings.autoWhitelist == WhitelistMode.Auto) {
            Header(stringResource(R.string.auto_sites))
            Group(
                listOf(
                    Item(Glyph.Home, stringResource(R.string.auto_reachable), AutoSelect.hosts(settings.autoHome).joinToString(", ")) { hosts = true },
                    Item(Glyph.Globe, stringResource(R.string.auto_foreign), AutoSelect.hosts(settings.autoFree).joinToString(", ")) { hosts = false }
                )
            )
        }
        val choice = transports + settings.autoTransports.filter { it !in transports }
        if (choice.size > 1 || settings.autoTransports.isNotEmpty()) {
            Header(stringResource(R.string.auto_transport))
            Pills {
                choice.forEach { t ->
                    val picked = t in settings.autoTransports
                    ToggleChip(t, picked, small = true) {
                        onChange(settings.copy(autoTransports = if (picked) settings.autoTransports - t else settings.autoTransports + t))
                    }
                }
            }
        }
    }
    if (skipSheet) AutoSkipSheet(settings, onChange) { skipSheet = false }
    if (wlSheet) AutoWlSheet(settings, onChange) { wlSheet = false }
    hosts?.let { home ->
        HostsDialog(
            if (home) stringResource(R.string.auto_reachable) else stringResource(R.string.auto_foreign),
            if (home) settings.autoHome else settings.autoFree,
            if (home) Settings.AUTO_HOME else Settings.AUTO_FREE,
            onDismiss = { hosts = null }
        ) { text ->
            onChange(if (home) settings.copy(autoHome = text) else settings.copy(autoFree = text))
            hosts = null
        }
    }
}

@Composable
private fun Pills(gap: Dp = 12.dp, content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = gap),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { content() }
}

@Composable
internal fun ToggleChip(text: String, on: Boolean, enabled: Boolean = true, small: Boolean = false, end: (@Composable (Color) -> Unit)? = null, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        if (on) {
            c.secondaryContainer
        } else if (small) {
            c.card
        } else {
            c.inner
        },
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "chip"
    )
    val alpha by animateFloatAsState(if (enabled) 1f else 0.38f, Springs.effects(), label = "chipAlpha")
    val src = remember { MutableInteractionSource() }
    Row(
        Modifier.reflow().heightIn(min = if (small) 32.dp else 40.dp).alpha(alpha).pressSquish(src, Springs.PRESS_SMALL).remoteFocus(src, if (small) RoundedCornerShape(12.dp) else MaterialTheme.shapes.medium, inward = true).clip(if (small) RoundedCornerShape(12.dp) else MaterialTheme.shapes.medium).background(bg)
            .clickable(src, PressIndication, enabled = enabled, onClick = hapticOnClick(onClick = onClick)).padding(horizontal = if (small) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(
            on && end == null,
            enter = expandHorizontally(Springs.spatial()) + scaleIn(Springs.bouncy(), 0.4f) + fadeIn(Springs.effects()),
            exit = shrinkHorizontally(Springs.spatial()) + scaleOut(targetScale = 0.4f) + fadeOut(Springs.effects())
        ) { Icon(Glyph.Check, null, tint = c.onSecondaryContainer, modifier = Modifier.padding(end = 6.dp).size(18.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (on) c.onSecondaryContainer else c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        end?.invoke(if (on) c.onSecondaryContainer else c.onSurfaceVariant)
    }
}

@Composable
private fun MoreChip(count: Int, open: Boolean, on: Boolean, onClick: () -> Unit) {
    val turn by animateFloatAsState(if (open) 180f else 0f, Springs.spatial(), label = "moreTurn")
    ToggleChip(stringResource(R.string.rules_more_count, count), on, small = true, end = { tint ->
        Icon(Glyph.ExpandMore, stringResource(if (open) R.string.servers_collapse else R.string.servers_expand), tint = tint, modifier = Modifier.padding(start = 4.dp).size(18.dp).graphicsLayer { rotationZ = turn })
    }, onClick = onClick)
}

private const val COUNTRIES_NEAR = 2

internal fun splitCountries(servers: List<String>, picked: List<String>): Pair<List<String>, List<String>> {
    val count = servers.groupingBy { it }.eachCount()
    val all = (count.keys + picked).sortedWith(compareBy({ it !in picked }, { -(count[it] ?: 0) }, ::country))
    val near = maxOf(COUNTRIES_NEAR, picked.size).let { if (all.size == it + 1) all.size else it }
    return all.take(near) to all.drop(near).sortedBy(::country)
}

@Composable
private fun LoadingBox() {
    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
}

@Composable
private fun SubCheck(title: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(Segments.Card).clickable(onClick = onClick).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = PageType.header, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
private fun ServerCheck(p: Profile, on: ToggleableState, shape: androidx.compose.ui.graphics.Shape, restricted: Boolean = false, enabled: Boolean = true, inside: Boolean = false, open: Boolean? = null, onOpen: () -> Unit = {}, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).background(c.card).clickable(enabled = enabled, onClick = onClick).padding(start = if (inside) 28.dp else 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FlagIcon(p.flag, Modifier.size(width = 36.dp, height = 27.dp), MaterialTheme.shapes.small)
        Spacer(Modifier.width(12.dp))
        Text(p.name, style = MaterialTheme.typography.bodyLarge, color = c.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (restricted) Chip(stringResource(R.string.auto_restricted), container = c.tertiaryContainer, content = c.onTertiaryContainer)
        if (open != null) {
            val turn by animateFloatAsState(if (open) 180f else 0f, Springs.spatial(), label = "membersTurn")
            Text("${p.members.size}", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            IconButton(onClick = onOpen) { Icon(Glyph.ExpandMore, stringResource(if (open) R.string.auto_members_hide else R.string.auto_members_show), tint = c.onSurfaceVariant, modifier = Modifier.rotate(turn)) }
        }
        TriStateCheckbox(on, null, Modifier.padding(horizontal = 12.dp), enabled = enabled)
    }
}

private fun LazyListScope.serverChecks(sub: Sub, servers: List<Profile>, open: MutableList<String>, on: (Profile) -> Boolean, locked: (Profile) -> Boolean = { false }, restricted: (Profile) -> Boolean = { false }, onSet: (List<String>, Boolean) -> Unit) {
    val rows = servers.flatMap { p -> if (sub.id + p.membersKey in open) listOf(p) + p.members else listOf(p) }
    itemsIndexed(rows, key = { _, p -> sub.id + Profile.MEMBER_SEP + p.remarks }) { i, p ->
        val all = AutoSelect.pickable(listOf(p))
        val free = all.filterNot(locked)
        val marked = all.count { locked(it) || on(it) }
        val key = sub.id + p.membersKey
        ServerCheck(
            p,
            if (marked == 0) ToggleableState.Off else if (marked == all.size) ToggleableState.On else ToggleableState.Indeterminate,
            Segments.shape(i, rows.size),
            restricted = p.members.isEmpty() && restricted(p),
            enabled = free.isNotEmpty(),
            inside = servers.none { it === p },
            open = if (p.members.isEmpty()) null else key in open,
            onOpen = { if (!open.remove(key)) open.add(key) }
        ) { onSet(free.map { it.remarks }, free.any { !on(it) }) }
    }
}

@Composable
private fun AutoSkipSheet(settings: Settings, onChange: (Settings) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val groups by produceState<List<Pair<Sub, List<Profile>>>?>(null) { value = withContext(Dispatchers.IO) { AutoSelect.servers(ctx) } }
    val passed by produceState(emptySet<String>()) { value = withContext(Dispatchers.IO) { AutoSelect.passed(ctx) } }
    var current by remember { mutableStateOf(settings) }
    val open = remember { mutableStateListOf<String>() }
    var unfolded by rememberSaveable { mutableStateOf(false) }
    fun set(s: Settings) {
        current = s
        onChange(s)
    }
    LaunchedEffect(groups) {
        groups?.let { g ->
            val spread = AutoSelect.withMembers(current, g)
            val names = g.associate { (sub, list) -> sub.id to list.flatMap { p -> listOf(p.remarks) + p.members.map { it.remarks } }.toSet() }
            val pruned = spread.copy(autoSkip = spread.autoSkip.mapNotNull { (sub, list) -> names[sub]?.let { n -> list.filter { it in n }.takeIf { it.isNotEmpty() }?.let { sub to it } } }.toMap())
            if (pruned != current) set(pruned)
        }
    }
    val list = rememberLazyListState()
    AppSheet(
        title = stringResource(R.string.auto_excluded),
        onDismiss = onDismiss,
        topDivider = list.canScrollBackward,
        fillMaxHeight = groups != null,
        animateHeight = true
    ) {
        val g = groups
        if (g == null) {
            LoadingBox()
            return@AppSheet
        }
        val (near, far) = remember(g) { splitCountries(g.flatMap { AutoSelect.pickable(it.second) }.mapNotNull { it.country }, settings.autoSkipCountries) }
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Segments.Gap)) {
            if (near.isNotEmpty()) {
                item(key = "countries") {
                    val chips: @Composable (List<String>) -> Unit = { codes ->
                        codes.forEach { code ->
                            val on = code in current.autoSkipCountries
                            ToggleChip(country(code), on, small = true) { set(current.copy(autoSkipCountries = if (on) current.autoSkipCountries - code else current.autoSkipCountries + code)) }
                        }
                    }
                    Column(Modifier.padding(bottom = 6.dp)) {
                        Header(stringResource(R.string.auto_skip_countries))
                        Pills(6.dp) {
                            chips(near)
                            if (far.isNotEmpty()) MoreChip(far.size, unfolded, far.any { it in current.autoSkipCountries }) { unfolded = !unfolded }
                        }
                        Reveal(unfolded) { Pills(6.dp) { chips(far) } }
                    }
                }
            }
            item(key = "names") {
                Column(Modifier.padding(bottom = 12.dp)) {
                    Header(stringResource(R.string.auto_skip_names))
                    OutlinedTextField(
                        current.autoSkipNames,
                        { set(current.copy(autoSkipNames = it)) },
                        placeholder = { Text(stringResource(R.string.auto_skip_names_hint)) },
                        singleLine = true,
                        shape = Segments.Card,
                        modifier = Modifier.fillMaxWidth().remoteField(Segments.Card)
                    )
                }
            }
            g.forEach { (sub, servers) ->
                val each = AutoSelect.pickable(servers)
                val all = each.all { it.remarks in current.autoSkipped(sub.id) }
                item(key = "h" + sub.id) {
                    SubCheck(subTitle(sub), all) { set(current.autoSkipAll(sub.id, each.map { it.remarks }, !all)) }
                }
                serverChecks(sub, servers, open, { it.remarks in current.autoSkipped(sub.id) }, { current.autoSkips(it) }, { AutoSelect.sig(it) in passed }) { names, on -> set(current.autoSkipMany(sub.id, names, on)) }
            }
        }
    }
}

@Composable
private fun skipSummary(s: Settings, servers: Int): String? = (
    s.autoSkipCountries.map(::country) + s.autoSkipWords +
        listOfNotNull(servers.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.auto_servers, it, it) })
    ).joinToString(", ").ifEmpty { null }

@Composable
private fun wlSummary(s: Settings): String? {
    val subs = s.autoWlSubs.size
    val servers = s.autoWl.values.sumOf { it.size }
    return listOfNotNull(
        subs.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.auto_subscriptions, it, it) },
        servers.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.auto_servers, it, it) }
    ).joinToString(", ").ifEmpty { null }
}

@Composable
private fun AutoWlSheet(settings: Settings, onChange: (Settings) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = MaterialTheme.colorScheme
    val groups by produceState<List<Pair<Sub, List<Profile>>>?>(null) { value = withContext(Dispatchers.IO) { AutoSelect.servers(ctx) } }
    var current by remember { mutableStateOf(settings) }
    val list = rememberLazyListState()
    val open = remember { mutableStateListOf<String>() }
    fun set(s: Settings) {
        current = s
        onChange(s)
    }
    LaunchedEffect(groups) { groups?.let { g -> AutoSelect.withMembers(current, g).takeIf { it != current }?.let(::set) } }
    AppSheet(
        title = stringResource(R.string.auto_wl_fallback),
        onDismiss = onDismiss,
        topDivider = list.canScrollBackward,
        fillMaxHeight = true
    ) {
        val g = groups
        if (g == null) {
            LoadingBox()
            return@AppSheet
        }
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(Segments.Gap)) {
            item(key = "about") {
                Text(
                    stringResource(R.string.auto_wl_about),
                    style = PageType.rowSummary,
                    color = c.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
                )
            }
            g.forEach { (sub, servers) ->
                val whole = sub.id in current.autoWlSubs
                item(key = "h" + sub.id) {
                    SubCheck(subTitle(sub), whole) { set(current.autoWlSub(sub.id, !whole)) }
                }
                serverChecks(sub, servers, open, { current.isAutoWl(sub.id, it.remarks) }) { names, on ->
                    val rest = AutoSelect.pickable(servers).map { it.remarks }
                    set((if (whole) current.autoWlSub(sub.id, false).autoWlMany(sub.id, rest, true) else current).autoWlMany(sub.id, names, on))
                }
            }
        }
    }
}

@Composable
internal fun HostsDialog(title: String, current: String, default: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(AutoSelect.hosts(current).joinToString("\n")) }
    val valid = AutoSelect.hosts(text).let { h -> h.isNotEmpty() && h.all { Regex("""^(https?://)?[\w.-]+\.[a-z]{2,}(/\S*)?$""", RegexOption.IGNORE_CASE).matches(it) } }
    val wrong = wrongAfterPause(text, valid)
    AppSheet(
        title,
        onDismiss,
        imePadding = true,
        footer = {
            SheetButtons {
                PillButton(stringResource(R.string.auto_hosts_default), { text = AutoSelect.hosts(default).joinToString("\n") }, Modifier.weight(1f), accent = false, padding = 12.dp)
                PillButton(stringResource(R.string.auto_save), { onSave(AutoSelect.hosts(text).joinToString(", ")) }, Modifier.weight(1f), enabled = valid, padding = 12.dp)
            }
        }
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 8.dp)) {
            MonoField(text, { text = it }, hint = stringResource(R.string.auto_rule_hosts), error = wrong, keyboard = KeyboardType.Uri, lines = 3..Int.MAX_VALUE)
        }
    }
}
