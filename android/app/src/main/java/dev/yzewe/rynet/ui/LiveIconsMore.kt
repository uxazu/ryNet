package dev.yzewe.rynet.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Pop = spring<Float>(dampingRatio = 0.5f, stiffness = 420f)

private fun DrawScope.box(tint: Color, l: Float, t: Float, r: Float, b: Float, corner: Float = 0.6f) =
    drawRoundRect(tint, Offset(l, t), Size(r - l, b - t), CornerRadius(corner), style = Stroke(2f))

private fun CoroutineScope.pour(p: Parts, on: Boolean) = launch {
    p.fill.animateTo(if (on) 1f else 0f, tween(if (on) 380 else 260, easing = FastOutSlowInEasing))
}

private val AutoStars = listOf(Offset(17.5f, 5f), Offset(8.5f, 12f), Offset(18.5f, 18f))

internal val AutoLive = Live(
    toggle = { on, p ->
        launch { p.fill.animateTo(if (on) 1f else 0f, if (on) tween(340, 60, Decel) else FillSpring) }
        for ((i, star) in listOf(p.c, p.d).withIndex()) {
            launch {
                star.animateTo(if (on) 1f else 0.4f, tween(90, i * 50, Accel))
                delay(if (on) 60L + i * 90L else 0L)
                star.animateTo(0f, Pop)
            }
        }
        if (on) {
            launch { p.b.dip(-0.14f, ms = 90, damping = 0.45f, stiffness = 420f) }
            p.a.snapTo(0f)
            p.a.animateTo(90f, spring(dampingRatio = 0.68f, stiffness = 170f))
            p.a.snapTo(0f)
        } else {
            p.b.dip(-0.1f, ms = 90, damping = 0.5f, stiffness = 480f)
        }
    },
    draw = { p, tint ->
        val solid = GlyphFill.parts(Glyph.Auto)
        val line = lineOf(Glyph.Auto)
        if (solid.size < 3 || line.size < 4) return@Live
        val k = 1f + p.b.value - 0.08f * p.press.value
        rotate(p.a.value, AutoStars[1]) {
            scale(k, k, AutoStars[1]) {
                val f = p.fill.value.coerceIn(0f, 1f)
                if (f < 0.999f) drawPath(joined("auto star") { lineOf(Glyph.Auto).subList(1, 3) }, tint)
                if (f > 0.001f) scale(f, f, AutoStars[1]) { drawPath(solid[1], tint) }
            }
        }
        for ((i, away) in floatArrayOf(p.c.value, p.d.value).withIndex()) {
            val s = 1f - away
            if (s > 0.01f) scale(s, s, AutoStars[i * 2]) { drawPath(solid[i * 2], tint) }
        }
    }
)

internal val RemoteLive = Live(
    toggle = { on, p ->
        pour(p, on)
        val arcs = if (on) listOf(p.b, p.d) else listOf(p.d, p.b)
        for ((i, arc) in arcs.withIndex()) {
            launch {
                if (on) arc.animateTo(1f, tween(80, easing = Accel)) else delay(i * 60L)
                if (on) delay(80L + i * 110L) else arc.animateTo(0.5f, tween(100, easing = Decel))
                arc.animateTo(0f, Pop)
            }
        }
        p.a.dip(if (on) 0.1f else 0.06f, ms = 90, damping = 0.45f, stiffness = 480f)
    },
    draw = { p, tint ->
        val line = lineOf(Glyph.Remote)
        val solid = GlyphFill.parts(Glyph.Remote)
        if (line.size < 4 || solid.size < 4) return@Live
        val top = 22f - 10f * p.fill.value.coerceIn(0f, 1f)
        val k = 1f - p.a.value - 0.08f * p.press.value
        scale(1f, k, Offset(12f, 22f)) {
            if (top > 12f) clipRect(0f, 11f, 24f, top) { drawPath(joined("remote body") { lineOf(Glyph.Remote).subList(0, 2) }, tint) }
            if (top < 22f) clipRect(0f, top, 24f, 23f) { drawPath(joined("remote solid") { GlyphFill.parts(Glyph.Remote).subList(0, 2) }, tint) }
        }
        for ((i, away) in floatArrayOf(p.b.value, p.d.value).withIndex()) {
            val s = 1f - 0.3f * away
            scale(s, s, Offset(12f, 12f)) { drawPath(line[2 + i], tint, alpha = (1f - away).coerceIn(0f, 1f)) }
        }
    }
)

internal val SmartphoneLive = Live(
    toggle = { on, p ->
        pour(p, on)
        launch { p.b.dip(if (on) -0.07f else -0.04f, ms = 90, damping = 0.45f, stiffness = 460f) }
        p.a.dip(if (on) -9f else 5f, ms = 100, damping = 0.38f, stiffness = 360f)
    },
    draw = { p, tint ->
        val solid = GlyphFill.of(Glyph.Smartphone) ?: return@Live
        val top = 22f - 20f * p.fill.value.coerceIn(0f, 1f)
        val k = 1f + p.b.value - 0.08f * p.press.value
        rotate(p.a.value, Offset(12f, 20f)) {
            scale(k, k, Offset(12f, 12f)) {
                if (top > 2f) clipRect(0f, 0f, 24f, top) { drawPath(whole(Glyph.Smartphone), tint) }
                if (top < 22f) clipRect(0f, top, 24f, 24f) { drawPath(solid, tint) }
            }
        }
    }
)

private val ListRows = listOf(Triple(0, 1, 5f), Triple(4, 2, 12f), Triple(5, 3, 19f))

internal val ListLive = Live(
    toggle = { on, p ->
        for ((i, row) in listOf(p.a, p.b, p.c).withIndex()) {
            launch {
                delay(i * if (on) 70L else 45L)
                row.animateTo(if (on) 0.8f else 0.3f, tween(90, easing = Decel))
                row.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 380f))
            }
        }
    },
    draw = { p, tint ->
        val parts = lineOf(Glyph.List)
        if (parts.size < 6) return@Live
        val away = floatArrayOf(p.a.value, p.b.value, p.c.value)
        for ((i, row) in ListRows.withIndex()) {
            val (bar, dot, y) = row
            val wide = (1f - away[i] - 0.08f * p.press.value).coerceAtLeast(0f)
            if (wide > 0.01f) scale(wide, 1f, Offset(8f, y)) { drawPath(parts[bar], tint) }
            val s = 1f - 0.5f * away[i]
            scale(s, s, Offset(4.5f, y)) { drawPath(parts[dot], tint) }
        }
    }
)

internal val TagLive = Live(
    toggle = { on, p ->
        launch { p.fill.animateTo(if (on) 1f else 0f, FillSpring) }
        p.a.kick(if (on) 260f else -140f, damping = 0.26f, stiffness = 240f)
    },
    draw = { p, tint ->
        val k = 1f - 0.08f * p.press.value
        val body = GlyphFill.parts(Glyph.Tag).firstOrNull() ?: return@Live
        val hole = Offset(15.14f, 9.17f)
        rotate(p.a.value, hole) {
            scale(k, k, Offset(12f, 12f)) {
                layer {
                    clipPath(body) { drawPath(body, tint, style = Stroke(4f + 18f * p.fill.value.coerceIn(0f, 1f), join = StrokeJoin.Round)) }
                    drawCircle(tint, 2f, hole, blendMode = BlendMode.Xor)
                }
            }
        }
    }
)

internal val LanLive = Live(
    toggle = { on, p ->
        if (on) {
            for ((i, leaf) in listOf(p.b, p.d).withIndex()) {
                launch {
                    delay(i * 80L)
                    leaf.animateTo(1f, tween(100, easing = Accel))
                    leaf.animateTo(0f, Pop)
                }
            }
        } else {
            for ((i, leaf) in listOf(p.d, p.b).withIndex()) {
                launch {
                    delay(i * 60L)
                    leaf.dip(0.3f, ms = 90, damping = 0.5f, stiffness = 480f)
                }
            }
        }
    },
    draw = { p, tint ->
        val top = 1f - 0.08f * p.press.value
        if (p.b.value == 0f && p.d.value == 0f && top == 1f) {
            drawPath(whole(Glyph.Lan), tint)
            return@Live
        }
        scale(top, top, Offset(7f, 5f)) { box(tint, 4f, 3f, 10f, 7f) }
        drawRect(tint, Offset(6f, 8f), Size(2f, 12f))
        for ((y, away) in listOf(11f to p.b.value, 19f to p.d.value)) {
            val s = 1f - away
            val x = 13f - 5f * away.coerceAtLeast(0f)
            drawRect(tint, Offset(6f, y - 1f), Size(x - 6f, 2f))
            if (s > 0.01f) translate(x - 13f, 0f) { scale(s, s, Offset(13f, y)) { box(tint, 14f, y - 2f, 20f, y + 2f) } }
        }
    }
)

internal val MemoryLive = Live(
    toggle = { on, p ->
        launch { p.fill.animateTo(if (on) 1f else 0f, spring(dampingRatio = if (on) 0.6f else 1f, stiffness = 320f)) }
        p.a.dip(if (on) -0.1f else -0.06f, ms = 90, damping = 0.45f, stiffness = 480f)
    },
    tap = { p ->
        launch { p.a.dip(-0.06f, ms = 90, damping = 0.45f, stiffness = 480f) }
        p.b.dip(-0.4f, ms = 110, damping = 0.4f, stiffness = 360f)
    },
    draw = { p, tint ->
        val c = Offset(12f, 12f)
        val f = p.fill.value
        val k = 1f + p.a.value - 0.08f * p.press.value
        scale(k, k, c) {
            layer {
                drawPath(joined("memory chip") { lineOf(Glyph.Memory).subList(0, 2) }, tint)
                val half = (4f + 2.2f * f).coerceAtMost(6.2f) * (1f + p.b.value)
                drawRect(tint, Offset(12f - half, 12f - half), Size(2f * half, 2f * half))
                if (f > 0.01f) drawRect(Black, Offset(9f - 2f * f, 9f - 2f * f), Size(4f * f, 4f * f), blendMode = BlendMode.DstOut)
            }
        }
    }
)

internal val BatteryLive = Live(
    toggle = { on, p ->
        pour(p, on)
        launch {
            delay(if (on) 200L else 0L)
            p.b.dip(if (on) 0.35f else -0.2f, ms = 90, damping = 0.45f, stiffness = 460f)
        }
        p.a.dip(0.06f, ms = 90, damping = 0.5f, stiffness = 480f)
    },
    draw = { p, tint ->
        val line = lineOf(Glyph.Battery)
        val solid = GlyphFill.parts(Glyph.Battery)
        if (line.size < 3 || solid.isEmpty()) return@Live
        val k = 1f - p.a.value - 0.08f * p.press.value
        val edge = 2f + 18f * p.fill.value.coerceIn(0f, 1f)
        scale(k, k, Offset(12f, 12f)) {
            if (edge < 20f) clipRect(edge, 0f, 21f, 24f) { drawPath(joined("battery shell") { lineOf(Glyph.Battery).subList(0, 2) }, tint) }
            if (edge > 2f) clipRect(0f, 0f, edge, 24f) { drawPath(solid[0], tint) }
            val s = 1f + p.b.value
            scale(1f, s, Offset(22f, 12f)) { drawPath(line[2], tint) }
        }
    }
)

private object RouteShape {
    private val way by lazy {
        Path().apply {
            moveTo(19f, 7f)
            lineTo(19f, 15.5f)
            arcTo(Rect(12f, 12f, 19f, 19f), 0f, 180f, false)
            lineTo(12f, 8.5f)
            arcTo(Rect(5f, 5f, 12f, 12f), 0f, -180f, false)
            lineTo(5f, 15f)
        }
    }
    private val measure by lazy { PathMeasure().apply { setPath(way, false) } }
    val head by lazy { path("M1 15H9L5 20Z") }

    fun upTo(t: Float) = Path().also { measure.getSegment(0f, measure.length * t, it, true) }
}

internal val RouteLive = Live(
    toggle = { on, p ->
        launch { p.fill.animateTo(if (on) 1f else 0f, FillSpring) }
        if (on) {
            launch { p.b.dip(-0.2f, ms = 80, damping = 0.45f, stiffness = 460f) }
            p.a.snapTo(0f)
            p.a.animateTo(1f, tween(420, 60, Decel))
            p.a.snapTo(0f)
            p.c.animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 520f), initialVelocity = 26f)
        } else {
            p.c.dip(-1.4f, ms = 90, damping = 0.5f, stiffness = 480f)
        }
    },
    draw = { p, tint ->
        val t = p.a.value
        val pin = Offset(19f, 6f)
        val f = p.fill.value.coerceIn(0f, 1f)
        if (t <= 0f && p.c.value == 0f && p.b.value == 0f && p.press.value == 0f) {
            drawPath(whole(Glyph.Route), tint)
            if (f > 0f) drawCircle(tint, 1.2f * f, pin)
            return@Live
        }
        val whole = RouteShape.upTo(1f)
        drawPath(whole, tint, alpha = if (t > 0f) 0.3f else 1f, style = Stroke(2f))
        if (t > 0f) drawPath(RouteShape.upTo(t), tint, style = Stroke(2f))
        val shift = p.c.value + 0.8f * p.press.value
        if (shift > 0f) drawRect(tint, Offset(4f, 14.9f), Size(2f, shift + 0.2f))
        translate(0f, shift) { drawPath(RouteShape.head, tint, alpha = if (t > 0f) (0.3f + 0.7f * ((t - 0.85f) / 0.15f).coerceIn(0f, 1f)) else 1f) }
        val s = 1f + p.b.value
        drawCircle(tint, 2f * s, pin, style = Stroke(2f * s))
        if (f > 0f) drawCircle(tint, 1.2f * f * s, pin)
    }
)

internal val ShieldLive = Live(
    toggle = { on, p ->
        launch { p.fill.animateTo(if (on) 1f else 0f, FillSpring) }
        p.a.dip(if (on) -0.12f else -0.07f, ms = 100, damping = 0.42f, stiffness = 420f)
    },
    draw = { p, tint ->
        val solid = GlyphFill.of(Glyph.Shield) ?: return@Live
        val k = 1f + p.a.value - 0.08f * p.press.value
        scale(k, k, Offset(12f, 12f)) { ink(solid, tint, p.fill.value.coerceIn(0f, 1f), w = 2f, r = 8f) }
    }
)

internal val DownloadLive = Live(
    toggle = { _, p -> launchArrow(p) },
    tap = { p -> launchArrow(p) },
    draw = { p, tint ->
        val parts = lineOf(Glyph.Download)
        if (parts.size < 2) return@Live
        translate(0f, -p.b.value) { drawPath(parts[0], tint) }
        clipRect(0f, 0f, 24f, 18.6f) {
            translate(0f, -p.a.value + 1.2f * p.press.value) {
                scale(1f - 0.5f * p.e.value, 1f + p.e.value, Offset(12f, 4f)) { drawPath(parts[1], tint) }
            }
        }
    }
)

internal val CopyLive = Live(
    toggle = { _, p -> peel(p) },
    tap = { p -> peel(p) },
    draw = { p, tint ->
        sheets(tint, p.a.value + 0.35f * p.press.value)
    }
)

private fun DrawScope.sheets(tint: Color, near: Float, alpha: Float = 1f) {
    if (near == 0f) return drawPath(whole(Glyph.Copy), tint)
    val d = 1.6f * near
    val ink = tint.copy(alpha = tint.alpha * alpha)
    layer {
        translate(-d, d) { box(ink, 8f, 3f, 20f, 17f) }
        drawRect(Black, Offset(3f + d, 6f - d), Size(14f, 16f), blendMode = BlendMode.DstOut)
        translate(d, -d) { box(ink, 4f, 7f, 16f, 21f) }
    }
}

private suspend fun peel(p: Parts) {
    p.a.animateTo(1f, tween(110, easing = Accel))
    p.a.animateTo(0f, spring(dampingRatio = 0.36f, stiffness = 380f))
}

private object TickShape {
    private val line by lazy { path("M4.35 10.93L10 16.58L19.9 6.68") }
    private val measure by lazy { PathMeasure().apply { setPath(line, false) } }

    fun upTo(t: Float) = Path().also { measure.getSegment(0f, measure.length * t, it, true) }
}

@Composable
internal fun CopyMark(done: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val tint by animateColorAsState(if (done) c.primary else c.onSurfaceVariant, Springs.effects(), label = "copyTint")
    val turn by animateFloatAsState(if (done) 1f else 0f, spring(dampingRatio = 0.9f, stiffness = 260f), label = "copyTurn")
    Canvas(modifier.size(24.dp)) {
        val k = size.minDimension / 24f
        scale(k, k, Offset.Zero) {
            val fold = (turn / 0.45f).coerceIn(0f, 1f)
            val s = 1f - 0.55f * fold
            if (fold < 1f) scale(s, s, Offset(12f, 12f)) { sheets(tint, fold, 1f - fold * fold) }
            val drawn = ((turn - 0.3f) / 0.7f).coerceIn(0f, 1f)
            if (drawn > 0f) drawPath(TickShape.upTo(drawn), tint, style = Stroke(2f))
        }
    }
}
