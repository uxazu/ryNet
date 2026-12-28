package dev.yzewe.rynet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

class SlideItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val flag: String? = null,
    val trailing: String? = null,
    val selected: Boolean = false,
    val icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    val danger: Boolean = false,
    val checked: Boolean? = null
) {
    internal fun flipped() = SlideItem(id, title, subtitle, flag, trailing, selected, icon, danger, checked?.not())
}

internal class SlideMenu(val items: List<SlideItem>, val anchor: Rect, val onPick: (SlideItem) -> Unit, val corner: Dp = 28.dp, val ring: Boolean = true, val squeeze: Squeeze? = null)

typealias Squeeze = Animatable<Float, AnimationVector1D>

fun Modifier.squeezed(by: Squeeze): Modifier = graphicsLayer {
    scaleX = 1f - SQUEEZE * by.value
    scaleY = scaleX
}

private const val SQUEEZE = 0.035f

@Stable
class SlideMenuState {
    private var menu by mutableStateOf<SlideMenu?>(null)
    private var last: SlideMenu? = null
    internal var hovered by mutableStateOf<Int?>(null)
    internal val bounds = mutableStateMapOf<Int, Rect>()
    val isOpen get() = menu != null

    internal fun open(items: List<SlideItem>, anchor: Rect, onPick: (SlideItem) -> Unit, corner: Dp = 28.dp, ring: Boolean = true, squeeze: Squeeze? = null) {
        bounds.clear()
        hovered = null
        menu = SlideMenu(items, anchor, onPick, corner, ring, squeeze).also { last = it }
    }

    internal fun hit(p: Offset): Int? = bounds.entries.firstOrNull { it.value.contains(p) }?.key

    internal fun step(dir: Int) {
        val m = menu ?: return
        val order = bounds.entries.sortedBy { it.value.top }.map { it.key }
        if (order.isEmpty()) return
        val cur = order.indexOf(hovered)
        hovered = when {
            cur >= 0 -> order[(cur + dir).coerceIn(0, order.lastIndex)]
            bounds.getValue(order.first()).top < m.anchor.top -> order.last()
            else -> order.first()
        }
    }

    internal fun pick(i: Int) {
        val m = menu ?: return
        val item = m.items.getOrNull(i)
        if (item?.checked != null) {
            val next = item.flipped()
            hovered = null
            menu = SlideMenu(m.items.toMutableList().also { it[i] = next }, m.anchor, m.onPick, m.corner, m.ring, m.squeeze).also { last = it }
            m.onPick(next)
            return
        }
        close()
        item?.let(m.onPick)
    }

    fun close() {
        menu = null
        hovered = null
    }

    internal val shown get() = menu
    internal val lastShown get() = last
}

fun Modifier.holdToSlide(
    state: SlideMenuState,
    enabled: Boolean = true,
    indicate: Boolean = true,
    items: () -> List<SlideItem>,
    onPick: (SlideItem) -> Unit,
    onTap: () -> Unit = {},
    tapOpens: Boolean = false,
    corner: Dp = 28.dp,
    ring: Boolean = true,
    squeeze: Squeeze? = null
): Modifier = composed {
    val items by androidx.compose.runtime.rememberUpdatedState(items)
    val onPick by androidx.compose.runtime.rememberUpdatedState(onPick)
    val onTap by androidx.compose.runtime.rememberUpdatedState(onTap)
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    var held by remember { mutableStateOf(false) }
    this
        .onGloballyPositioned { if (squeeze == null || squeeze.value == 0f) anchor = it.boundsInRoot() }
        .then(if (indicate) Modifier.indication(interaction, ripple()) else Modifier)
        .onKeyEvent { e ->
            val down = e.type == KeyEventType.KeyDown
            if (state.isOpen) {
                when (e.key) {
                    Key.DirectionUp -> if (down) state.step(-1)
                    Key.DirectionDown -> if (down) state.step(1)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (!down) {
                        if (held) held = false else state.hovered?.let { state.pick(it) } ?: state.close()
                    }
                    Key.Back, Key.Escape -> if (!down) state.close()
                    Key.DirectionLeft, Key.DirectionRight -> Unit
                    else -> return@onKeyEvent false
                }
                return@onKeyEvent true
            }
            if (e.key != Key.DirectionCenter && e.key != Key.Enter && e.key != Key.NumPadEnter) return@onKeyEvent false
            if (down) {
                if (e.nativeKeyEvent.repeatCount == 1 && enabled) {
                    held = true
                    view.haptic(Haptic.LongPress)
                    state.open(items(), anchor, onPick, corner, ring, squeeze)
                }
            } else if (!held) {
                if (tapOpens && enabled) state.open(items(), anchor, onPick, corner, ring, squeeze) else onTap()
            }
            true
        }
        .focusable(interactionSource = interaction)
        .semantics(mergeDescendants = true) {
            role = Role.Button
            onClick {
                if (tapOpens && enabled) state.open(items(), anchor, onPick, corner, ring, squeeze) else onTap()
                true
            }
            if (enabled) {
                onLongClick {
                    state.open(items(), anchor, onPick, corner, ring, squeeze)
                    true
                }
            }
        }
        .pointerInput(enabled) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val press = PressInteraction.Press(down.position)
                scope.launch { interaction.emit(press) }
                if (enabled) squeeze?.let { scope.launch { it.animateTo(1f, tween(viewConfiguration.longPressTimeoutMillis.toInt(), easing = FastOutSlowInEasing)) } }
                val long = if (enabled) awaitLongPressOrCancellation(down.id) else null
                squeeze?.let { scope.launch { it.animateTo(0f, Springs.spatial()) } }
                if (long == null) {
                    val tapped = tapped(down.id)
                    if (!enabled) {
                        while (currentEvent.changes.any { it.pressed }) awaitPointerEvent()
                        scope.launch { interaction.emit(PressInteraction.Release(press)) }
                        if (tapped(down.id)) onTap()
                        return@awaitEachGesture
                    }
                    scope.launch { interaction.emit(if (tapped) PressInteraction.Release(press) else PressInteraction.Cancel(press)) }
                    if (tapped && tapOpens) {
                        view.haptic(Haptic.Tap)
                        state.open(items(), anchor, onPick, corner, ring, squeeze)
                    } else if (tapped) {
                        onTap()
                    }
                    return@awaitEachGesture
                }
                scope.launch { interaction.emit(PressInteraction.Release(press)) }
                view.haptic(Haptic.LongPress)
                state.open(items(), anchor, onPick, corner, ring, squeeze)
                val origin = long.position
                var moved = false
                long.consume()
                follow(down.id) { to ->
                    if ((to - origin).getDistance() > viewConfiguration.touchSlop) moved = true
                    val at = state.hit(to + anchor.topLeft)
                    if (at != state.hovered) {
                        state.hovered = at
                        if (at != null) view.haptic(Haptic.Segment)
                    }
                }
                val at = state.hovered
                when {
                    at != null -> {
                        view.haptic(state.shown?.items?.getOrNull(at)?.checked?.let { if (it) Haptic.ToggleOff else Haptic.ToggleOn } ?: Haptic.Confirm)
                        state.pick(at)
                    }

                    moved -> state.close()
                }
            }
        }
}

@Composable
fun BoxScope.SlideMenuHost(state: SlideMenuState) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var hostH by remember { mutableStateOf(0f) }
    val density = LocalDensity.current
    val c = MaterialTheme.colorScheme
    val scrim by animateFloatAsState(if (state.isOpen) 0.32f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "scrim")
    val m = state.shown ?: state.lastShown
    BackHandler(state.isOpen) { state.close() }
    Box(
        Modifier.matchParentSize().onGloballyPositioned {
            origin = it.positionInRoot()
            hostH = it.size.height.toFloat()
        }
            .then(if (state.isOpen) Modifier.clickable(interactionSource = null, indication = null) { state.close() } else Modifier)
            .drawBehind {
                if (scrim <= 0f) return@drawBehind
                if (m == null) return@drawBehind drawRect(c.scrim.copy(alpha = scrim))
                val ring = if (m.ring) 2.dp.toPx() else 0f
                val hole = Path().apply {
                    val sink = SQUEEZE * (m.squeeze?.value ?: 0f) / 2
                    val at = m.anchor.translate(-origin)
                    val card = Rect(at.left + at.width * sink, at.top + at.height * sink, at.right - at.width * sink, at.bottom - at.height * sink)
                    addRoundRect(RoundRect(card.inflate(ring / 2), CornerRadius(m.corner.toPx() + ring / 2)))
                }
                clipPath(hole, ClipOp.Difference) { drawRect(c.scrim.copy(alpha = scrim)) }
                if (m.ring) drawPath(hole, c.primary.copy(alpha = scrim / 0.32f), style = Stroke(ring))
            }
    )
    val seen = remember { MutableTransitionState(false) }
    seen.targetState = state.isOpen
    if (m == null || !seen.currentState && !seen.targetState) return
    val rise = rememberTransition(seen, "rise").animateFloat({ if (targetState) spring(0.86f, 260f) else spring(Spring.DampingRatioNoBouncy, 620f) }, label = "rise") { if (it) 1f else 0f }
    val above = m.anchor.center.y - origin.y > hostH / 2
    val gap = with(density) { 8.dp.toPx() }
    val round = Segments.Outer + 6.dp
    Column(
        Modifier
            .layoutAt(above, m.anchor, origin, gap)
            .width(with(density) { m.anchor.width.toDp() }.coerceAtLeast(260.dp))
            .graphicsLayer {
                val p = rise.value
                alpha = (p * 4f).coerceIn(0f, 1f)
                translationY = (1f - p) * if (above) gap else -gap
                shape = Unrolled(p.coerceIn(0f, 1f), above, round)
                clip = true
            }
            .background(c.card)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val order = if (above) m.items.indices.reversed() else m.items.indices
        order.forEachIndexed { k, i -> SlideRow(state, i, m.items[i], Segments.shape(k, m.items.size), Modifier.risen(rise, i.toFloat() / m.items.size, above)) }
    }
}

private fun Modifier.risen(rise: State<Float>, far: Float, above: Boolean): Modifier = graphicsLayer {
    val q = ((rise.value - far * 0.7f) / 0.3f).coerceIn(0f, 1f)
    val left = (1f - q) * (1f - q)
    alpha = q
    translationY = left * 28.dp.toPx() * if (above) 1f else -1f
}

private data class Unrolled(val part: Float, val above: Boolean, val round: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { round.toPx() }
        val h = (size.height * part).coerceIn(minOf(r * 2, size.height), size.height)
        val top = if (above) size.height - h else 0f
        return Outline.Rounded(RoundRect(0f, top, size.width, top + h, CornerRadius(r)))
    }
}

private fun Modifier.layoutAt(above: Boolean, anchor: Rect, origin: Offset, gap: Float): Modifier = this.then(
    Modifier.layout { measurable, constraints ->
        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = (anchor.left - origin.x).roundToInt().coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0))
            val y = if (above) (anchor.top - origin.y - gap - p.height).roundToInt() else (anchor.bottom - origin.y + gap).roundToInt()
            p.place(x, y.coerceIn(0, (constraints.maxHeight - p.height).coerceAtLeast(0)))
        }
    }
)

@Composable
private fun SlideRow(state: SlideMenuState, i: Int, item: SlideItem, shape: Shape, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val hot = state.hovered == i
    val bg by animateColorAsState(
        if (hot) {
            c.secondaryContainer
        } else if (item.selected) {
            c.inner
        } else {
            c.surfaceContainer
        },
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "row"
    )
    fun tone(rest: Color) = if (item.danger) {
        c.error
    } else if (hot) {
        c.onSecondaryContainer
    } else {
        rest
    }
    val grow by animateFloatAsState(if (hot) 0.98f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "grow")
    Row(
        modifier.fillMaxWidth().scale(grow).heightIn(min = 56.dp).clip(shape).background(bg)
            .onGloballyPositioned { state.bounds[i] = it.boundsInRoot() }
            .clickable {
                item.checked?.let { view.haptic(if (it) Haptic.ToggleOff else Haptic.ToggleOn) }
                state.pick(i)
            }
            .then(if (item.checked != null) Modifier.semantics { role = Role.Switch } else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        if (item.flag != null) {
            FlagIcon(item.flag, Modifier.size(width = 40.dp, height = 30.dp), MaterialTheme.shapes.small)
            Spacer(Modifier.width(12.dp))
        }
        if (item.icon != null) {
            Icon(
                item.icon,
                null,
                tint = tone(c.onSurfaceVariant),
                modifier = Modifier.size(width = 40.dp, height = 24.dp)
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleSmall,
                color = tone(c.onSurface),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            item.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        item.trailing?.let {
            Spacer(Modifier.width(8.dp))
            Text(it, style = MaterialTheme.typography.labelLarge, color = c.primary)
        }
        if (item.selected) {
            Spacer(Modifier.width(8.dp))
            Icon(Glyph.Check, null, tint = c.primary, modifier = Modifier.size(20.dp))
        }
        item.checked?.let {
            Spacer(Modifier.width(12.dp))
            Switch(checked = it, onCheckedChange = null)
        }
    }
}
