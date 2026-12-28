package dev.yzewe.rynet.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrain
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object Waiting

private const val GONE_BY = 0.4f

private const val COME_FROM = 0.3f

internal fun <T> glide(): SpringSpec<T> = spring(Spring.DampingRatioNoBouncy, 320f)

internal fun Modifier.slot(width: Dp, shift: Dp, part: State<Float>): Modifier = layout { measurable, _ ->
    val p = measurable.measure(Constraints())
    layout((width.toPx() * part.value.coerceIn(0f, 1f)).roundToInt(), p.height) {
        p.placeWithLayer(shift.roundToPx(), 0) {
            alpha = coming(part.value)
            scaleX = lerp(0.6f, 1f, part.value)
            scaleY = scaleX
        }
    }
}

internal suspend fun LazyListState.glideTo(index: Int, whole: Int) {
    fun item(i: Int) = layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
    val start = item(index)?.offset ?: return animateScrollToItem(index)
    scroll {
        animate(0f, 1f, animationSpec = glide()) { part, _ ->
            val at = item(index)?.offset ?: return@animate
            val room = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
            val goal = item(whole)?.let { min(0, room - (it.offset + it.size - at)) } ?: 0
            scrollBy(at - lerp(start.toFloat(), goal.toFloat(), part))
        }
    }
}

private fun leaving(part: Float) = 1f - (part / GONE_BY).coerceIn(0f, 1f)

private fun coming(part: Float) = ((part - COME_FROM) / (1f - COME_FROM)).coerceIn(0f, 1f)

private fun between(a: IntSize, b: IntSize, part: Float) = IntSize(lerp(a.width, b.width, part), lerp(a.height, b.height, part))

private class Melting<T>(var now: T) {
    var old by mutableStateOf<List<T>>(emptyList())
    var seen = 1f
    var born = 0f
    var left = 1f
    var from = IntSize.Zero
    var size = IntSize.Zero

    fun coming() = lerp(born, 1f, coming(seen))

    fun turn(next: T) {
        if (next == now) return
        left = coming()
        born = 0f
        from = size
        old = listOf(now)
        now = next
        seen = 0f
    }
}

@Composable
internal fun <T> Melt(state: T, modifier: Modifier = Modifier, align: Alignment = Alignment.CenterStart, content: @Composable (T) -> Unit) {
    val mem = remember { Melting(state) }
    val part = remember(state) { Animatable(if (mem.now == state) 1f else 0f) }
    mem.turn(state)
    LaunchedEffect(part) {
        part.animateTo(1f, glide())
        mem.old = emptyList()
    }
    Layout(
        { (mem.old + state).forEach { key(it) { Box { content(it) } } } },
        modifier
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val all = measurables.map { it.measure(loose) }
        val top = all.last()
        val at = part.value
        mem.seen = at
        val full = IntSize(top.width, top.height)
        val size = if (all.size == 1) full else between(mem.from, full, at)
        mem.size = size
        val room = constraints.constrain(size)
        layout(room.width, room.height) {
            all.forEach { p ->
                val spot = align.align(IntSize(p.width, p.height), room, layoutDirection)
                when {
                    all.size == 1 -> p.place(spot)
                    p === top -> p.placeWithLayer(spot) { alpha = coming(part.value) }
                    else -> p.placeWithLayer(spot) { alpha = mem.left * leaving(part.value) }
                }
            }
        }
    }
}

private class Word(val text: String, val on: TextLayoutResult, val box: Rect)

private class Flight(val word: Word, val from: Offset, val to: Offset, val shown: Float, val stays: Boolean) {
    fun at(part: Float): Offset {
        val rest = 1f - part
        val far = if (to.x < from.x) part * part else 1f - rest * rest * rest
        return Offset(lerp(from.x, to.x, far), lerp(from.y, to.y, far))
    }

    fun alpha(part: Float) = if (stays) lerp(shown, 1f, coming(part)) else shown * leaving(part)
}

private class Glide {
    var layout: TextLayoutResult? = null
    var asked: List<Any>? = null
    var flights = emptyList<Flight>()
    var from = IntSize.Zero
    var size = IntSize.Zero
    var seen = 1f
    var room = Float.MAX_VALUE

    fun turn(next: TextLayoutResult) {
        val now = layout
        if (now == null || now.layoutInput.text == next.layoutInput.text) {
            flights = emptyList()
            layout = next
            return
        }
        val before = flights.takeIf { seen < 1f && it.isNotEmpty() } ?: words(now).map { Flight(it, it.box.topLeft, it.box.topLeft, 1f, true) }
        val live = before.filter { it.stays }
        val words = words(next)
        val pairs = same(live, words)
        val moved = pairs.entries.associate { (w, f) -> f to w.box.left - f.at(seen).x }
        val gone = before.mapIndexedNotNull { i, f ->
            if (f in moved || f.alpha(seen) <= 0.02f) return@mapIndexedNotNull null
            val at = f.at(seen)
            val ahead = before.subList(0, i).lastOrNull { it in moved && abs(it.at(seen).y - at.y) < 1f }
            Flight(f.word, at, at + Offset(moved[ahead] ?: 0f, 0f), f.alpha(seen), false)
        }
        val kept = words.mapIndexed { i, w ->
            val old = pairs[w]
            val ahead = words.subList(0, i).lastOrNull { it in pairs && abs(it.box.top - w.box.top) < 1f }
            Flight(w, old?.at(seen) ?: (w.box.topLeft - Offset(moved[pairs[ahead]] ?: 0f, 0f)), w.box.topLeft, old?.alpha(seen) ?: 0f, true)
        }
        flights = gone + kept
        from = size
        layout = next
        seen = 0f
    }
}

private fun words(l: TextLayoutResult): List<Word> {
    val s = l.layoutInput.text.text
    val out = ArrayList<Word>()
    var i = 0
    while (i < s.length) {
        if (s[i].isWhitespace()) {
            i++
            continue
        }
        var end = i
        while (end < s.length && !s[end].isWhitespace()) end++
        val line = l.getLineForOffset(i)
        if (i >= l.getLineEnd(line, visibleEnd = true) && l.isLineEllipsized(line)) break
        val stop = min(end, l.getLineEnd(line, visibleEnd = true))
        val a = l.getHorizontalPosition(i, true)
        val b = if (stop < end) l.getLineRight(line) else l.getHorizontalPosition(stop, true)
        out += Word(s.substring(i, end), l, Rect(min(a, b), l.getLineTop(line), max(a, b), l.getLineBottom(line)))
        i = end
    }
    return out
}

private fun same(old: List<Flight>, new: List<Word>): Map<Word, Flight> {
    val best = Array(old.size + 1) { IntArray(new.size + 1) }
    fun fits(i: Int, j: Int) = old[i].word.text == new[j].text && abs(old[i].to.y - new[j].box.top) < 1f
    for (i in old.indices.reversed()) for (j in new.indices.reversed()) {
        best[i][j] = if (fits(i, j)) best[i + 1][j + 1] + new[j].text.length else max(best[i + 1][j], best[i][j + 1])
    }
    val shorter = min(old.sumOf { it.word.text.length }, new.sumOf { it.text.length })
    if (best[0][0] * 5 < shorter * 2) return emptyMap()
    val out = HashMap<Word, Flight>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            fits(i, j) -> out[new[j++]] = old[i++]
            best[i + 1][j] >= best[i][j + 1] -> i++
            else -> j++
        }
    }
    return out
}

@Composable
internal fun GlideText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, overflow: TextOverflow = TextOverflow.Ellipsis) {
    val measurer = rememberTextMeasurer(2)
    val mem = remember { Glide() }
    val part = remember(text) { Animatable(if (mem.layout.let { it == null || it.layoutInput.text.text == text }) 1f else 0f) }
    LaunchedEffect(part) { part.animateTo(1f, glide()) }
    Layout(
        {},
        modifier
            .semantics { this.text = AnnotatedString(text) }
            .drawBehind {
                val at = part.value
                val whole = mem.layout ?: return@drawBehind
                if (at >= 1f || mem.flights.isEmpty()) {
                    drawText(whole, color)
                    return@drawBehind
                }
                val spill = 1.dp.toPx()
                mem.flights.forEach { f ->
                    val alpha = f.alpha(at)
                    if (alpha <= 0f) return@forEach
                    val b = f.word.box
                    val p = f.at(at)
                    clipRect(p.x - spill, p.y, min(p.x + b.width + spill, mem.room), p.y + b.height) {
                        drawText(f.word.on, color, p - b.topLeft, alpha)
                    }
                }
            }
    ) { _, constraints ->
        val asked = listOf(text, style, overflow, maxLines, constraints.maxWidth, density, fontScale)
        if (asked != mem.asked) {
            mem.asked = asked
            mem.room = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.MAX_VALUE
            mem.turn(measurer.measure(text, style, overflow, maxLines = maxLines, constraints = Constraints(maxWidth = constraints.maxWidth), layoutDirection = layoutDirection))
        }
        val next = mem.layout ?: return@Layout layout(0, 0) {}
        val at = part.value
        mem.seen = at
        mem.size = if (at >= 1f || mem.flights.isEmpty()) next.size else between(mem.from, next.size, at)
        val room = constraints.constrain(mem.size)
        layout(room.width, room.height) {}
    }
}
