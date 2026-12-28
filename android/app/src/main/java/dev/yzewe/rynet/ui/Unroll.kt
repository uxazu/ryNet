package dev.yzewe.rynet.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun Unroll(visible: Boolean, fresh: Boolean = false, content: @Composable () -> Unit) {
    val seen = remember { MutableTransitionState(visible && !fresh) }
    seen.targetState = visible
    if (!seen.currentState && !seen.targetState) return
    val part by rememberTransition(seen, "unroll").animateFloat(
        { if (targetState) spring(0.92f, 520f) else spring(Spring.DampingRatioNoBouncy, 620f) },
        label = "part"
    ) { if (it) 1f else 0f }
    Layout(content, Modifier.clipToBounds()) { measurables, constraints ->
        val rows = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val full = rows.sumOf { it.height }
        layout(rows.maxOfOrNull { it.width } ?: 0, (full * part.coerceIn(0f, 1f)).roundToInt()) {
            var y = 0
            for (row in rows) {
                val far = y.toFloat() / full.coerceAtLeast(1)
                if (part == 1f) {
                    row.place(0, y)
                } else {
                    row.placeWithLayer(0, y) {
                        val q = ((part - far * 0.7f) / 0.3f).coerceIn(0f, 1f)
                        alpha = q
                        translationY = (q - 1f) * (1f - q) * 20.dp.toPx()
                    }
                }
                y += row.height
            }
        }
    }
}

@Composable
internal fun <T> Rolling(state: T, modifier: Modifier = Modifier, align: Alignment = Alignment.CenterStart, content: @Composable (T) -> Unit) {
    AnimatedContent(
        state,
        modifier,
        transitionSpec = {
            (fadeIn(tween(200, 40)) + slideInVertically(Springs.spatial()) { it / 2 }) togetherWith
                (fadeOut(tween(110)) + slideOutVertically(tween(170)) { -it / 2 }) using SizeTransform(clip = false)
        },
        contentAlignment = align,
        label = "rolling"
    ) { content(it) }
}

@Composable
internal fun Modifier.arrive(key: Any?, lift: Shape? = null): Modifier {
    val last = remember { arrayOf(key) }
    val pop = remember(key) { Animatable(if (last[0] == key) 1f else 0f) }
    LaunchedEffect(pop) {
        last[0] = key
        pop.animateTo(1f, spring(dampingRatio = 0.58f, stiffness = 420f))
    }
    val layer: GraphicsLayerScope.() -> Unit = {
        val v = pop.value
        alpha = (v * 1.6f).coerceIn(0f, 1f)
        scaleX = 0.4f + 0.6f * v
        scaleY = scaleX
    }
    return if (lift != null) raised(lift, layer) else graphicsLayer(layer)
}

@Composable
internal fun Modifier.nudge(rank: Int): Modifier {
    val last = remember { intArrayOf(rank) }
    val push = remember { Animatable(0f) }
    LaunchedEffect(rank) {
        if (rank == last[0]) return@LaunchedEffect
        push.snapTo(if (rank > last[0]) 1f else -1f)
        last[0] = rank
        push.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 500f))
    }
    return graphicsLayer { translationY = push.value * 7.dp.toPx() }
}

@Composable
internal fun <T> Swap(state: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val pop = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    AnimatedContent(
        state,
        modifier,
        transitionSpec = { (fadeIn(tween(160, 60)) + scaleIn(pop, 0.4f)) togetherWith (fadeOut(tween(90)) + scaleOut(tween(120), 0.4f)) using SizeTransform(clip = false) },
        contentAlignment = Alignment.Center,
        label = "swap"
    ) { content(it) }
}
