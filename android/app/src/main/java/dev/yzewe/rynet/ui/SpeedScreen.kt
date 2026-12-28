package dev.yzewe.rynet.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import dev.yzewe.rynet.Lang
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.Profile
import dev.yzewe.rynet.data.SpeedResult
import dev.yzewe.rynet.data.SpeedRun
import dev.yzewe.rynet.data.SpeedTest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SpeedScreen(profile: Profile?, onStart: () -> Unit, onCancel: () -> Unit, onBack: () -> Unit, onPick: () -> Unit = {}) {
    val ctx = LocalContext.current
    var run by remember { mutableStateOf(SpeedRun()) }
    var history by remember { mutableStateOf(SpeedTest.history(ctx)) }
    val old = remember { history.mapTo(HashSet()) { it.at } }
    val rows = remember { arrayOf(history) }
    if (history.isNotEmpty()) rows[0] = history
    DisposableEffect(Unit) {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                run = SpeedTest.read(i)
                if (run.phase == SpeedRun.Phase.Done) history = SpeedTest.history(ctx)
            }
        }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(SpeedTest.ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            ctx.unregisterReceiver(r)
            if (run.running) onCancel()
        }
    }
    val res = LocalResources.current
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) {
        DeleteDialog(
            stringResource(R.string.speed_clear_title),
            if (history.size == 1) stringResource(R.string.speed_clear_one) else pluralStringResource(R.plurals.speed_clear_tests, history.size, history.size),
            stringResource(R.string.speed_clear_confirm),
            onConfirm = {
                SpeedTest.clear(ctx)
                history = emptyList()
            },
            onDismiss = { confirmClear = false },
            dismissText = stringResource(R.string.servers_cancel)
        )
    }
    PageScaffold(
        stringResource(R.string.speed_title),
        onBack,
    ) {
        item(key = "speed") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Test(run, profile, onStart = {
                    run = SpeedRun(SpeedRun.Phase.Servers)
                    onStart()
                }, onCancel = onCancel)
                if (profile?.supported != true) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.speed_pick_text), style = PageType.rowSummary, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        PillButton(stringResource(R.string.speed_pick), onPick)
                    }
                }
                AnimatedVisibility(run.phase == SpeedRun.Phase.Error) {
                    ReasonCard(remember(run.error, res) { errorReason(res, run.error) })
                }
                Unroll(history.isNotEmpty()) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) { Header(stringResource(R.string.speed_history)) }
                            androidx.compose.material3.TextButton(onClick = { confirmClear = true }, enabled = !run.running) {
                                Text(stringResource(R.string.speed_clear), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(Segments.Gap)) {
                            rows[0].forEachIndexed { i, h ->
                                key(h.at) { Unroll(true, fresh = h.at !in old) { HistoryRow(h, Segments.animated(i, rows[0].size)) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Test(run: SpeedRun, profile: Profile?, onStart: () -> Unit, onCancel: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Gauge(run, profile?.supported == true, onStart, onCancel)
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            profile?.let {
                FlagIcon(it.flag, Modifier.size(width = 22.dp, height = 16.dp), outline = false)
                Spacer(Modifier.width(8.dp))
                Text(it.name, style = PageType.rowTitle, color = c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val place = run.server ?: run.result?.let { listOf(it.sponsor, it.target).filter { s -> s.isNotBlank() }.joinToString(" · ") }
        AnimatedContent(
            place ?: if (run.phase == SpeedRun.Phase.Servers) stringResource(R.string.speed_finding) else profile?.kind.orEmpty(),
            Modifier.padding(top = 4.dp),
            transitionSpec = { fadeIn(tween(180, 110)) togetherWith fadeOut(tween(110)) using SizeTransform(clip = false) },
            contentAlignment = Alignment.Center,
            label = "place"
        ) {
            Text(it, style = PageType.rowSummary, color = c.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(top = 20.dp, bottom = 4.dp)) {
            Metric(stringResource(R.string.speed_ping), Glyph.Pulse, run.ping?.let { "${it.toInt()}" }, stringResource(R.string.speed_ms), run.phase == SpeedRun.Phase.Ping)
            Metric(stringResource(R.string.speed_download), Glyph.Down, run.download?.let(::mbps), stringResource(R.string.speed_mbps), run.phase == SpeedRun.Phase.Download)
            Metric(stringResource(R.string.speed_upload), Glyph.Up, run.upload?.let(::mbps), stringResource(R.string.speed_mbps), run.phase == SpeedRun.Phase.Upload)
        }
    }
}

private val ARC = 10.dp
private val WAVE = 3.5.dp
private val STOP = 56.dp
private val START = 96.dp

private fun part(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Gauge(run: SpeedRun, ready: Boolean, onStart: () -> Unit, onCancel: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val running = run.running
    val kept = remember { arrayOf(run) }
    if (running) kept[0] = run
    val open = animateFloatAsState(if (running) 1f else 0f, spring(0.84f, 240f), label = "open")
    val level = animateFloatAsState(
        when (run.phase) {
            SpeedRun.Phase.Download, SpeedRun.Phase.Upload -> scale(run.value / 1e6)
            SpeedRun.Phase.Ping -> run.fraction.toFloat()
            else -> 0f
        },
        MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "level"
    )
    val color = animateColorAsState(if (kept[0].phase == SpeedRun.Phase.Upload) c.tertiary else c.primary, MaterialTheme.motionScheme.slowEffectsSpec(), label = "color")
    val visible by remember { derivedStateOf { open.value > 0.01f } }
    val budget = (LocalConfiguration.current.screenHeightDp * 0.32f).dp.coerceIn(200.dp, 248.dp)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val radius = minOf(budget - STOP - 16.dp, 152.dp, maxWidth / 2 - ARC)
        val height = radius + STOP + 16.dp
        val density = LocalDensity.current
        val whole = remember(height, maxWidth, density) {
            object : BringIntoViewResponder {
                override fun calculateRectForParent(localRect: Rect) = with(density) { Rect(0f, 0f, maxWidth.toPx(), height.toPx()) }
                override suspend fun bringChildIntoView(localRect: () -> Rect?) = Unit
            }
        }
        Box(Modifier.fillMaxWidth().height(height).bringIntoViewResponder(whole), contentAlignment = Alignment.TopCenter) {
            if (visible) {
                Arc(open, level, color, c.secondaryContainer, Modifier.fillMaxWidth().height(radius + ARC))
                Box(
                    Modifier.height(radius + ARC / 2).graphicsLayer {
                        val p = part(open.value, 0.62f, 1f)
                        alpha = p
                        translationY = (1f - p) * 20.dp.toPx()
                        scaleX = 0.9f + 0.1f * p
                        scaleY = scaleX
                    },
                    contentAlignment = Alignment.BottomCenter
                ) { Reading(kept[0]) }
            }
            Trigger(open, height, running, run.phase == SpeedRun.Phase.Done || run.phase == SpeedRun.Phase.Error, running || ready, if (running) onCancel else onStart)
        }
    }
}

@Composable
private fun Arc(open: State<Float>, level: State<Float>, color: State<Color>, track: Color, modifier: Modifier) {
    val turn = rememberInfiniteTransition(label = "wave").animateFloat(0f, 2 * PI.toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "wave")
    val path = remember { Path() }
    Canvas(modifier) {
        val p = part(open.value, 0.15f, 1f)
        if (p <= 0f) return@Canvas
        val w = ARC.toPx()
        val r = (size.height - w) * (0.7f + 0.3f * p)
        val mid = Offset(size.width / 2, size.height - w / 2)
        val alpha = (p * 1.6f).coerceAtMost(1f)
        val from = 270f - 90f * p
        val whole = 180f * p
        val done = whole * level.value.coerceIn(0f, 1f)
        val gap = Math.toDegrees((w * 1.6f / r).toDouble()).toFloat()
        val rest = if (done > 0.5f) from + done + gap else from
        val line = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (from + whole - rest > 0.5f) {
            drawArc(track, rest, from + whole - rest, false, Offset(mid.x - r, mid.y - r), Size(r * 2, r * 2), alpha, line)
        }
        if (done <= 0.5f) return@Canvas
        val length = Math.toRadians(done.toDouble()).toFloat() * r
        val steps = (length / 3.dp.toPx()).toInt().coerceAtLeast(2)
        val edge = 20.dp.toPx()
        val waves = 34.dp.toPx()
        path.rewind()
        for (i in 0..steps) {
            val at = length * i / steps
            val calm = minOf(at, length - at, edge) / edge
            val angle = Math.toRadians(from.toDouble()).toFloat() + at / r
            val d = r + WAVE.toPx() * calm * p * sin(at / waves * 2 * PI.toFloat() - turn.value)
            val x = mid.x + d * cos(angle)
            val y = mid.y + d * sin(angle)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color.value, alpha, line)
    }
}

@Composable
private fun Trigger(open: State<Float>, height: Dp, running: Boolean, again: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val label = remember { arrayOf(0) }
    if (!running || label[0] == 0) label[0] = if (again) R.string.speed_retry else R.string.speed_start
    val action = stringResource(if (running) R.string.speed_stop else label[0])
    val (rest, ink) = if (enabled) c.primary to c.onPrimary else c.onSurface.copy(alpha = 0.12f) to c.onSurface.copy(alpha = 0.38f)
    val calm = c.secondaryContainer
    Layout(
        content = {
            Text(
                stringResource(label[0]),
                Modifier.graphicsLayer {
                    val p = part(open.value, 0f, 0.45f)
                    alpha = 1f - p
                    scaleX = 1f - 0.5f * p
                    scaleY = scaleX
                }.clearAndSetSemantics { },
                style = MaterialTheme.typography.headlineSmallEmphasized,
                color = ink,
                maxLines = 1
            )
            Icon(
                Glyph.Close,
                null,
                Modifier.size(24.dp).graphicsLayer {
                    val p = part(open.value, 0.35f, 1f)
                    alpha = p
                    scaleX = 0.4f + 0.6f * p
                    scaleY = scaleX
                    rotationZ = -90f * (1f - p)
                },
                tint = c.onSecondaryContainer
            )
        },
        modifier = Modifier
            .layout { m, limits ->
                val b = m.measure(limits)
                val p = open.value
                val y = lerp(height.toPx() / 2, (height - STOP / 2).toPx(), p) - b.height / 2f
                layout(b.width, height.roundToPx()) { b.place(0, y.roundToInt()) }
            }
            .remoteFocus(src, CircleShape)
            .pressSquish(src)
            .clip(CircleShape)
            .drawBehind { drawRect(lerp(rest, calm, part(open.value, 0f, 0.7f))) }
            .clickable(src, ripple(color = if (running) c.onSecondaryContainer else ink), enabled = enabled, onClickLabel = null, role = Role.Button, onClick = hapticOnClick(Haptic.Tap, onClick))
            .semantics { contentDescription = action }
    ) { parts, limits ->
        val text = parts[0].measure(limits.copy(minWidth = 0, minHeight = 0))
        val icon = parts[1].measure(Constraints())
        val p = open.value
        val w = lerp((text.width + 96.dp.roundToPx()).toFloat(), STOP.toPx(), p).coerceAtLeast(STOP.toPx() * 0.9f).roundToInt()
        val h = lerp(START.toPx(), STOP.toPx(), p).roundToInt()
        layout(w, h) {
            text.place((w - text.width) / 2, (h - text.height) / 2)
            icon.place((w - icon.width) / 2, (h - icon.height) / 2)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Reading(run: SpeedRun) {
    val c = MaterialTheme.colorScheme
    val shown by key(run.phase) { animateFloatAsState(run.value.toFloat(), spring(stiffness = Spring.StiffnessMediumLow), label = "value") }
    AnimatedContent(run.phase == SpeedRun.Phase.Servers, transitionSpec = { fadeIn(tween(180, 110)) togetherWith fadeOut(tween(110)) using SizeTransform(clip = false) }, contentAlignment = Alignment.Center, label = "reading") { finding ->
        if (finding) {
            LoadingIndicator(Modifier.padding(bottom = 12.dp).size(72.dp), color = c.primary)
        } else {
            val ping = run.phase == SpeedRun.Phase.Ping
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    stringResource(if (ping) R.string.speed_ping else if (run.phase == SpeedRun.Phase.Upload) R.string.speed_upload else R.string.speed_download),
                    style = MaterialTheme.typography.labelLarge,
                    color = c.onSurfaceVariant
                )
                Text(
                    if (ping) shown.toInt().toString() else mbps(shown.toDouble()),
                    style = MaterialTheme.typography.displayMediumEmphasized.merge(TextStyle(fontFeatureSettings = "tnum")),
                    color = c.onSurface,
                    maxLines = 1
                )
                Text(stringResource(if (ping) R.string.speed_ms else R.string.speed_mbps), style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
            }
        }
    }
}

internal fun mbps(bps: Double): String {
    val m = bps / 1e6
    return if (m < 100) String.format(Lang.locale, "%.1f", m) else m.toInt().toString()
}

private fun scale(mbps: Double): Float = (ln(1 + mbps.coerceAtLeast(0.0)) / ln(1 + 1000.0)).toFloat().coerceIn(0f, 1f)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.Metric(title: String, icon: ImageVector, value: String?, unit: String, active: Boolean) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (active || value != null) c.primary else c.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(title, style = PageType.header, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(top = 4.dp).height(32.dp).arrive(value != null), verticalAlignment = Alignment.Bottom) {
            Text(value ?: "—", style = MaterialTheme.typography.titleLargeEmphasized.merge(TextStyle(fontFeatureSettings = "tnum")), color = if (value != null) c.onSurface else c.outline, maxLines = 1)
            if (value != null) Text(" $unit", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
        }
    }
}

@Composable
private fun HistoryRow(h: SpeedResult, shape: Shape) {
    val ctx = LocalContext.current
    Surface(shape = shape, color = MaterialTheme.colorScheme.card, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            FlagIcon(h.flag, Modifier.size(width = 36.dp, height = 27.dp), MaterialTheme.shapes.small)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(h.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    DateUtils.formatDateTime(ctx, h.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH) +
                        stringResource(R.string.speed_history_ping, h.ping.toInt()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.Down, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Text("${mbps(h.download)} ${stringResource(R.string.servers_mbps)}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Glyph.Up, null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                    Text("${mbps(h.upload)} ${stringResource(R.string.servers_mbps)}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}
