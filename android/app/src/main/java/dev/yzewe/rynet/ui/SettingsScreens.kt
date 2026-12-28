@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.yzewe.rynet.ui

import dev.yzewe.rynet.data.Local
import dev.yzewe.rynet.data.Subs
import dev.yzewe.rynet.data.Sub
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.produceState
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.annotation.StringRes
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.composed
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.offset
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.yzewe.rynet.data.ServerInfo
import dev.yzewe.rynet.data.ServerSort
import dev.yzewe.rynet.data.ServerView
import dev.yzewe.rynet.data.LiveChip
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.Group
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.SubClient
import dev.yzewe.rynet.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class SettingsPage(val icon: ImageVector, val parent: SettingsPage? = null) {
    Network(Glyph.Shield),
    Servers(Glyph.Servers),
    Subscription(Glyph.Stack),
    Look(Glyph.Palette),
    App(Glyph.Settings),
    Auto(Glyph.Auto, Network),
    Dns(Glyph.Globe, Network),
    Ping(Glyph.Bolt, Servers);

    @get:StringRes
    val title: Int
        get() = when (this) {
            Network -> R.string.settings_page_network
            Servers -> R.string.settings_page_servers
            Ping -> R.string.settings_page_ping
            Auto -> R.string.settings_page_auto
            Subscription -> R.string.settings_page_subscription
            Look -> R.string.settings_app_appearance
            App -> R.string.settings_page_app
            Dns -> R.string.settings_page_dns
        }

    @get:StringRes
    val summary: Int
        get() = when (this) {
            Network -> R.string.settings_page_network_summary
            Servers -> R.string.settings_page_servers_summary
            Subscription -> R.string.settings_page_subscription_summary
            Look -> R.string.settings_app_appearance_summary
            App -> R.string.settings_page_app_summary
            Auto, Dns, Ping -> title
        }

    companion object {
        val roots = entries.filter { it.parent == null }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(
    version: String,
    onRoutes: () -> Unit,
    onPage: (SettingsPage) -> Unit,
    onAbout: () -> Unit,
    onBack: () -> Unit
) {
    PageScaffold(stringResource(R.string.settings_title), onBack, bottom = 16.dp, dots = true) {
        item {
            Column {
                val pages = SettingsPage.roots.map { page -> Item(page.icon, stringResource(page.title), stringResource(page.summary)) { onPage(page) } }
                Group(listOf(Item(Glyph.Route, stringResource(R.string.routes_title), stringResource(R.string.settings_routes_summary), onClick = onRoutes)) + pages, circles = true)
            }
        }
        item {
            Column {
                Spacer(Modifier.height(12.dp))
                Group(listOf(Item(Glyph.Info, stringResource(R.string.about_title), "ryNet $version", onClick = onAbout)), circles = true)
            }
        }
    }
}

@Composable
fun SettingsPanes(page: SettingsPage?, onPage: (SettingsPage) -> Unit, onAbout: () -> Unit, content: @Composable () -> Unit) {
    val c = MaterialTheme.colorScheme
    val current = remember { FocusRequester() }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(248.dp).fillMaxHeight().focusProperties { onEnter = { current.requestFocus() } }.focusGroup().verticalScroll(rememberScrollState()).padding(start = 12.dp, top = 8.dp, bottom = 12.dp)) {
            Box(Modifier.height(48.dp), contentAlignment = Alignment.CenterStart) {
                Text(stringResource(R.string.settings_title), style = PageType.bar, color = c.onSurface, modifier = Modifier.padding(start = 12.dp))
            }
            Spacer(Modifier.height(8.dp))
            SettingsPage.roots.forEach { PaneNavItem(it.icon, stringResource(it.title), it == page, if (it == page) Modifier.focusRequester(current) else Modifier) { onPage(it) } }
            PaneNavItem(Glyph.Info, stringResource(R.string.about_title), page == null, if (page == null) Modifier.focusRequester(current) else Modifier, onAbout)
        }
        Box(Modifier.weight(1f).focusGroup()) { androidx.compose.runtime.key(page) { content() } }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsPageScreen(
    page: SettingsPage,
    settings: Settings,
    defaultHwid: String,
    onChange: (Settings) -> Unit,
    onBack: () -> Unit
) {
    var hwidDialog by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var promotionAllowed by remember { mutableStateOf(true) }
    if (android.os.Build.VERSION.SDK_INT >= Settings.LIVE_UPDATE_SDK) {
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            promotionAllowed = runCatching { ctx.getSystemService(android.app.NotificationManager::class.java).canPostPromotedNotifications() }.getOrDefault(true)
            onPauseOrDispose {}
        }
    }
    PageScaffold(stringResource(page.title), onBack = onBack) {
        item {
            Column {
                when (page) {
                    SettingsPage.Servers -> ServersGroup(settings, onChange)

                    SettingsPage.Network -> {
                        AutoEntry(settings)
                        NetworkGroup(settings, onChange)
                        HealthGroup(settings, onChange)
                        PowerGroup(settings, onChange)
                        DnsEntry(settings)
                    }

                    SettingsPage.Dns -> DnsGroup(settings, onChange)

                    SettingsPage.Ping -> PingGroup(settings, onChange)

                    SettingsPage.Auto -> AutoGroup(settings, onChange)

                    SettingsPage.Look -> {}

                    SettingsPage.Subscription -> {
                        RefreshRow()
                        Header(stringResource(R.string.settings_sub_updates))
                        Group(
                            listOf(
                                Item(
                                    Glyph.Refresh,
                                    stringResource(R.string.settings_sub_auto_update),
                                    stringResource(R.string.settings_sub_auto_update_summary),
                                    settings.autoUpdate
                                ) { onChange(settings.copy(autoUpdate = !settings.autoUpdate)) },
                                Item(
                                    Glyph.Pulse,
                                    stringResource(R.string.settings_sub_renew),
                                    stringResource(R.string.settings_sub_renew_summary),
                                    settings.subRenew
                                ) { onChange(settings.copy(subRenew = !settings.subRenew)) },
                                Item(
                                    Glyph.Bell,
                                    stringResource(R.string.settings_sub_notices),
                                    stringResource(R.string.settings_sub_notices_summary),
                                    settings.refreshNotices
                                ) { onChange(settings.copy(refreshNotices = !settings.refreshNotices)) }
                            )
                        )
                        SubClientBlock(settings.subClient, settings.subHeaders) { client, headers -> onChange(settings.copy(subClient = client, subHeaders = headers)) }
                        Group(
                            items = listOf(
                                Item(
                                    Glyph.Send,
                                    stringResource(R.string.settings_sub_send_hwid),
                                    stringResource(R.string.settings_sub_send_hwid_summary),
                                    settings.sendHwid
                                ) { onChange(settings.copy(sendHwid = !settings.sendHwid)) }
                            ),
                            after = {
                                Fold(settings.sendHwid) {
                                    SettingRow(Item(Glyph.Smartphone, "HWID", settings.hwid.ifBlank { stringResource(R.string.settings_sub_hwid_default, defaultHwid) }) { hwidDialog = true })
                                }
                            }
                        )
                    }

                    SettingsPage.App -> {
                        Header(stringResource(R.string.settings_app_notification))
                        Group(
                            items = listOfNotNull(
                                Item(
                                    Glyph.Bell,
                                    stringResource(R.string.settings_app_notify_details),
                                    stringResource(R.string.settings_app_notify_details_summary),
                                    settings.notifyDetails
                                ) { onChange(settings.copy(notifyDetails = !settings.notifyDetails)) },
                                Item(
                                    Glyph.Timer,
                                    stringResource(R.string.settings_app_live_update),
                                    stringResource(R.string.settings_app_live_update_summary),
                                    settings.liveUpdate
                                ) { onChange(settings.copy(liveUpdate = !settings.liveUpdate)) }.takeIf { android.os.Build.VERSION.SDK_INT >= Settings.LIVE_UPDATE_SDK },
                                Item(
                                    Glyph.TimerOff,
                                    stringResource(R.string.settings_app_live_update_off),
                                    stringResource(R.string.settings_app_live_update_off_summary),
                                    action = true
                                ) {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                        )
                                    }
                                }.takeIf { android.os.Build.VERSION.SDK_INT >= Settings.LIVE_UPDATE_SDK && settings.liveUpdate && !promotionAllowed }
                            ),
                            after = {
                                if (android.os.Build.VERSION.SDK_INT >= Settings.LIVE_UPDATE_SDK) {
                                    Reveal(settings.liveUpdate) {
                                        SegmentDivider()
                                        LiveChipPreview(settings.liveChip) { onChange(settings.copy(liveChip = it)) }
                                    }
                                }
                            }
                        )
                        SystemGroup()
                        ToolsGroup(settings, onChange)
                        BackupSection(settings, onImported = onChange)
                        UpdateSection()
                    }
                }
            }
        }
    }
    if (hwidDialog) {
        HwidDialog(settings.hwid, defaultHwid, onDismiss = { hwidDialog = false }) {
            onChange(settings.copy(hwid = it))
            hwidDialog = false
        }
    }
}

@Composable
private fun RefreshRow() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbars = LocalSnackbars.current
    var busy by remember { mutableStateOf(false) }
    val subs by produceState(emptyList<Sub>()) { value = withContext(Dispatchers.IO) { Subs.list(ctx).filterNot(Local::isLocal) } }
    if (subs.isEmpty()) return
    Group(
        listOf(
            Item(Glyph.Refresh, stringResource(R.string.settings_sub_refresh_now), pluralStringResource(R.plurals.settings_backup_subs_count, subs.size, subs.size), action = true, busy = busy) {
                busy = true
                scope.launch {
                    val failed = withContext(Dispatchers.IO) { subs.filter { runCatching { Subs.fetch(ctx, it.info.url, it.id) }.isFailure } }
                    busy = false
                    if (failed.isEmpty()) {
                        snackbars.notice(ctx.getString(R.string.settings_sub_refresh_done))
                    } else {
                        snackbars.error(ctx.getString(R.string.settings_sub_refresh_failed, failed.joinToString(", ") { it.title }))
                    }
                }
            }
        )
    )
}

@Composable
private fun ServersGroup(settings: Settings, onChange: (Settings) -> Unit) {
    ServersPreview(settings)
    val res = LocalResources.current
    ChoiceBlock(stringResource(R.string.settings_servers_view), ServerView.entries, settings.view, { res.getString(it.title) }) { onChange(settings.copy(view = it)) }
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val beside = isWide()
    val shown = if (beside) dev.yzewe.rynet.data.ServerGrid.entries.first { it.columns == settings.grid.beside() } else settings.grid.takeIf { it.fixed(width) != null } ?: dev.yzewe.rynet.data.ServerGrid.entries.first { it.columns == adaptiveColumns(width) }
    ChoiceBlock(stringResource(R.string.settings_servers_columns), dev.yzewe.rynet.data.ServerGrid.entries.filter { it.columns != null && (it.columns < 3 || width >= 560 && !beside) }, shown, { res.getString(it.title) }) { onChange(settings.copy(grid = it)) }
    ChoiceBlock(stringResource(R.string.settings_servers_sort), ServerSort.entries, settings.sort, { res.getString(it.title) }) { onChange(settings.copy(sort = it)) }
    ChoiceBlock(stringResource(R.string.settings_servers_caption), ServerInfo.entries, settings.serverInfo, { res.getString(it.title) }) { onChange(settings.copy(serverInfo = it)) }
    val aside = aside()
    Header(stringResource(R.string.settings_checks))
    Group(
        listOf(
            Item(
                Glyph.Bolt,
                stringResource(R.string.settings_page_ping),
                listOfNotNull(
                    stringResource(settings.pingMode.title),
                    if (settings.pingOnStart) stringResource(R.string.settings_page_ping_on_start) else null,
                    if (settings.exitFlags) stringResource(R.string.settings_page_ping_flag) else null
                ).joinToString(" · ")
            ) { aside(SettingsActivity.page(SettingsPage.Ping)) },
            Item(
                Glyph.Apps,
                stringResource(R.string.settings_services),
                settings.services.let { s -> s.take(3).joinToString { it.title } + if (s.size > 3) " +${s.size - 3}" else "" }.ifEmpty { stringResource(R.string.services_none) }
            ) { aside(SettingsActivity.SERVICES) }
        )
    )
}

@Composable
private fun SubClientBlock(client: SubClient, headers: String, onChange: (SubClient, String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(headers) }
    val latest by rememberUpdatedState(onChange)
    LaunchedEffect(text) {
        if (text == headers) return@LaunchedEffect
        delay(400)
        latest(SubClient.Custom, text.trim())
    }
    val res = LocalResources.current
    ChoiceBlock(
        stringResource(R.string.settings_sub_client),
        SubClient.entries,
        client,
        { res.getString(it.title) },
        extra = { m ->
            Reveal(m == SubClient.Custom) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("User-Agent: Happ/4.3.0\nX-Client: ryNet", fontFamily = FontFamily.Monospace) },
                    minLines = 2,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(Segments.Outer),
                    colors = fieldColors(MaterialTheme.colorScheme.card),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).remoteField(RoundedCornerShape(Segments.Outer))
                )
            }
        }
    ) { latest(it, text.trim()) }
}

private fun previewServers(res: android.content.res.Resources) =
    listOf(
        Profile("fi", res.getString(R.string.settings_preview_country_fi), "\uD83C\uDDEB\uD83C\uDDEE", Group.Main, "REALITY", true, emptyList(), description = res.getString(R.string.settings_preview_helsinki)),
        Profile("nl", res.getString(R.string.settings_preview_country_nl), "\uD83C\uDDF3\uD83C\uDDF1", Group.Main, "XHTTP", true, emptyList(), description = res.getString(R.string.settings_preview_amsterdam)),
        Profile("de", res.getString(R.string.settings_preview_country_de), "\uD83C\uDDE9\uD83C\uDDEA", Group.Main, "gRPC", true, emptyList(), description = res.getString(R.string.settings_preview_frankfurt)),
        Profile("se", res.getString(R.string.settings_preview_country_se), "\uD83C\uDDF8\uD83C\uDDEA", Group.Main, "Hysteria 2", true, emptyList(), description = res.getString(R.string.settings_preview_stockholm))
    )

private val PreviewPings = mapOf("fi" to 91, "nl" to 48, "de" to 120, "se" to 63)

@Composable
private fun ServersPreview(settings: Settings) {
    val c = MaterialTheme.colorScheme
    val res = LocalResources.current
    val PreviewServers = remember(res) { previewServers(res) }
    fun order(list: List<Profile>) = when (settings.sort) {
        ServerSort.Ping -> list.sortedBy { PreviewPings[it.remarks] }
        ServerSort.Name -> list.sortedBy { it.name }
        else -> list
    }
    val groups = listOf(order(PreviewServers.take(2)), order(PreviewServers.drop(2)))
    val single = order(PreviewServers)
    val grouped = settings.view == ServerView.Groups
    val titles = listOf(stringResource(R.string.settings_preview_main), stringResource(R.string.settings_preview_reserve))
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 16.dp)
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
    ) {
        val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val cols = adaptiveColumns(width, if (isWide()) settings.grid.beside() else settings.grid.fixed(width))
        androidx.compose.ui.layout.Layout(
            content = {
                titles.forEachIndexed { i, t ->
                    val shown by androidx.compose.animation.core.animateFloatAsState(if (grouped) 1f else 0f, fade, label = "previewHeader")
                    Text(
                        "$t · ${groups[i].size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = c.primary,
                        modifier = Modifier.layoutId("h$i").graphicsLayer { alpha = shown }.padding(start = 4.dp, top = 4.dp, bottom = 8.dp)
                    )
                }
                for (p in PreviewServers) {
                    androidx.compose.runtime.key(p.remarks) {
                        Box(Modifier.layoutId(p.remarks).glide()) {
                            androidx.compose.animation.Crossfade(settings.serverInfo, animationSpec = fade, label = "previewInfo") { info ->
                                ServerTile(p, PreviewPings[p.remarks], null, p.remarks == "nl", cols == 1, info, Modifier, onClick = null)
                            }
                        }
                    }
                }
            }
        ) { measurables, cons ->
            val gap = 8.dp.roundToPx()
            val colW = (cons.maxWidth - gap * (cols - 1)) / cols
            val heads = measurables.filter { (it.layoutId as String).startsWith("h") }.map { it.measure(androidx.compose.ui.unit.Constraints(maxWidth = cons.maxWidth)) }
            val tiles = measurables.filter { !(it.layoutId as String).startsWith("h") }.associate { it.layoutId as String to it.measure(androidx.compose.ui.unit.Constraints.fixedWidth(colW)) }
            val tileH = tiles.values.maxOf { it.height }
            val headY = IntArray(heads.size)
            val at = HashMap<String, IntOffset>()
            var y = 0
            groups.forEachIndexed { g, list ->
                headY[g] = y
                y += heads[g].height
                list.chunked(cols).forEach { row ->
                    row.forEachIndexed { i, p -> if (grouped) at[p.remarks] = IntOffset(i * (colW + gap), y) }
                    y += tileH + gap
                }
            }
            val rows = (single.size + cols - 1) / cols
            val total = if (grouped) y - gap else rows * (tileH + gap) - gap
            if (!grouped) single.forEachIndexed { i, p -> at[p.remarks] = IntOffset((i % cols) * (colW + gap), (i / cols) * (tileH + gap)) }
            layout(cons.maxWidth, total) {
                heads.forEachIndexed { g, h -> h.placeRelative(0, headY[g]) }
                tiles.forEach { (id, t) -> t.placeRelative(at[id] ?: IntOffset.Zero) }
            }
        }
    }
}

private fun Modifier.glide(): Modifier = composed {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<IntOffset?>(null) }
    val anim = remember { mutableStateOf<androidx.compose.animation.core.Animatable<IntOffset, androidx.compose.animation.core.AnimationVector2D>?>(null) }
    onPlaced { target = it.positionInParent().round() }.offset {
        val t = target ?: return@offset IntOffset.Zero
        val a = anim.value ?: androidx.compose.animation.core.Animatable(t, IntOffset.VectorConverter).also { anim.value = it }
        if (a.targetValue != t) scope.launch { a.animateTo(t, spec) }
        a.value - t
    }
}

@Composable
private fun LiveChipPreview(chip: LiveChip, onSelect: (LiveChip) -> Unit) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val res = LocalResources.current
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "liveTurn")
    GroupCard {
        Box {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("09:06", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.onSurface)
                Spacer(Modifier.width(10.dp))
                Box {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(c.primary)
                            .clickable {
                                view.haptic(Haptic.Tap)
                                open = true
                            }
                            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
                            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(androidx.compose.ui.res.painterResource(remember { dev.yzewe.rynet.data.AppIcon.notif(ctx) }), null, tint = c.onPrimary, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        androidx.compose.animation.AnimatedContent(chip, label = "liveChip") { k ->
                            Text(k.example(res), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = c.onPrimary)
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(Glyph.ArrowDown, null, tint = c.onPrimary, modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turn })
                    }
                    PickMenu(open, LiveChip.entries, { it == chip }, { res.getString(it.title) }, { it.example(res) }, ::liveChipIcon, onDismiss = { open = false }) {
                        open = false
                        if (it != chip) onSelect(it)
                    }
                }
                Spacer(Modifier.weight(1f))
                Icon(Glyph.Wifi, null, tint = c.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Icon(Glyph.Battery, null, tint = c.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private fun liveChipIcon(k: LiveChip) = when (k) {
    LiveChip.Timer -> Glyph.Timer
    LiveChip.Flag -> Glyph.Flag
    LiveChip.Ping -> Glyph.Ping
    LiveChip.Traffic -> Glyph.Data
    LiveChip.Connections -> Glyph.Lan
}
