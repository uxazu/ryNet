@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package dev.yzewe.rynet.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.yzewe.rynet.data.SectionDivider
import dev.yzewe.rynet.data.Settings
import kotlinx.coroutines.delay

object PageType {
    val title = TextStyle(fontSize = 36.sp, lineHeight = 44.sp, fontWeight = FontWeight.SemiBold)
    val bar = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold)
    val rowTitle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val rowSummary = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal)
    val header = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
}

data class SectionStyle(val outer: Dp = 20.dp, val inner: Dp = 4.dp, val gap: Dp = 2.dp) {
    companion object {
        fun of(s: Settings) = SectionStyle(s.sectionRadius.dp, innerOf(s), gapOf(s))

        @Composable
        fun animated(s: Settings): SectionStyle {
            val spec = spring<Dp>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
            val outer by animateDpAsState(s.sectionRadius.dp, spec, label = "sectionOuter")
            val inner by animateDpAsState(innerOf(s), spec, label = "sectionInner")
            val gap by animateDpAsState(gapOf(s), spec, label = "sectionGap")
            return SectionStyle(outer.coerceAtLeast(0.dp), inner.coerceAtLeast(0.dp), gap.coerceAtLeast(0.dp))
        }

        private fun innerOf(s: Settings) = if (s.sectionDivider == SectionDivider.Gap) minOf(4.dp, s.sectionRadius.dp) else 0.dp
        private fun gapOf(s: Settings) = if (s.sectionDivider == SectionDivider.Gap) 2.dp else 0.dp
    }
}

val LocalSectionStyle = compositionLocalOf { SectionStyle() }

object Segments {
    val Gap: Dp @Composable get() = LocalSectionStyle.current.gap

    val Outer: Dp @Composable get() = LocalSectionStyle.current.outer

    val Inner: Dp @Composable get() = LocalSectionStyle.current.inner

    val Card: Shape @Composable get() = RoundedCornerShape(Outer)

    @Composable
    private fun edge(end: Boolean): Dp = if (end) Outer else Inner

    @Composable
    fun shape(index: Int, count: Int): Shape {
        val top = edge(index == 0)
        val bottom = edge(index == count - 1)
        return RoundedCornerShape(top, top, bottom, bottom)
    }

    @Composable
    fun row(index: Int, count: Int): Shape {
        val start = edge(index == 0)
        val end = edge(index == count - 1)
        return RoundedCornerShape(start, end, end, start)
    }

    @Composable
    fun animated(index: Int, count: Int): Shape {
        val top by animateDpAsState(edge(index == 0), Springs.spatial(), label = "segTop")
        val bottom by animateDpAsState(edge(index == count - 1), Springs.spatial(), label = "segBottom")
        return RoundedCornerShape(top.coerceAtLeast(0.dp), top.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp), bottom.coerceAtLeast(0.dp))
    }
}

@Composable
fun SegmentDivider() {
    Spacer(Modifier.height(Segments.Gap))
}

@Composable
fun CircleIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    size: Dp = 40.dp,
    container: Color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.card,
    tint: Color = if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
    raised: Boolean = false,
    mark: (@Composable () -> Unit)? = null
) {
    FilledIconButton(
        onClick = hapticOnClick(onClick = onClick),
        modifier = modifier.minimumInteractiveComponentSize().then(if (raised) Modifier.raised(CircleShape) else Modifier).size(size),
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = container, contentColor = tint)
    ) {
        mark?.invoke() ?: Swap(icon) { Icon(it, contentDescription, modifier = Modifier.size(minOf(24.dp, size * 0.6f))) }
    }
}

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = true,
    enabled: Boolean = true,
    height: Dp = ButtonDefaults.MediumContainerHeight,
    container: Color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer,
    haptic: Haptic = Haptic.Tap,
    padding: Dp? = null,
    leading: (@Composable () -> Unit)? = null
) {
    val src = remember { MutableInteractionSource() }
    val side = padding ?: ButtonDefaults.contentPaddingFor(height).calculateStartPadding(LocalLayoutDirection.current)
    Button(
        onClick = hapticOnClick(haptic, onClick),
        modifier = modifier.remoteFocus(src, CircleShape).heightIn(min = height),
        enabled = enabled,
        interactionSource = src,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = side, vertical = 8.dp)
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(height)))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun NoticeBlock(icon: ImageVector, text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clip(Segments.Card)
            .background(if (error) c.errorContainer else c.secondaryContainer)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, null, tint = if (error) c.onErrorContainer else c.onSecondaryContainer, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, color = if (error) c.onErrorContainer else c.onSecondaryContainer, style = MaterialTheme.typography.bodyMediumEmphasized)
    }
}

@Composable
fun Chip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    container: Color = MaterialTheme.colorScheme.secondaryContainer,
    content: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    Row(
        modifier.heightIn(min = 32.dp).clip(MaterialTheme.shapes.small).background(container).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, tint = content, modifier = Modifier.size(16.dp))
        Text(text, color = content, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun navBottom(): Dp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

private val RaisedShade = Color.Black.copy(alpha = 0.6f)

internal fun Modifier.raised(shape: Shape, elevation: Dp = 6.dp): Modifier = shadow(elevation, shape, ambientColor = RaisedShade, spotColor = RaisedShade)

internal fun Modifier.raised(shape: Shape, block: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit): Modifier = graphicsLayer {
    block()
    this.shape = shape
    ambientShadowColor = RaisedShade
    spotShadowColor = RaisedShade
    shadowElevation = 6.dp.toPx() * alpha * minOf(scaleX, 1f)
}

@Composable
internal fun BusyIcon(busy: Boolean, icon: ImageVector, busySize: Dp = 20.dp) {
    val land = Modifier.arrive(busy)
    if (busy) LoadingIndicator(land.size(busySize), color = MaterialTheme.colorScheme.primary) else Icon(icon, null, modifier = land.size(20.dp))
}

@Composable
internal fun androidx.compose.foundation.layout.BoxScope.Scrim(visible: Boolean, onDismiss: (() -> Unit)? = null) {
    val a by androidx.compose.animation.core.animateFloatAsState(if (visible) 0.32f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "scrim")
    if (a > 0.001f) {
        Box(
            Modifier.matchParentSize().background(Color.Black.copy(alpha = a)).then(
                if (visible && onDismiss != null) {
                    Modifier.pointerInput(Unit) { detectTapGestures { onDismiss() } }
                } else {
                    Modifier
                }
            )
        )
    }
}

@Composable
internal fun AddFab(text: String, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = hapticOnClick(Haptic.Tap, onClick),
        icon = { Icon(Glyph.Add, text) },
        text = { Text(text) },
        modifier = Modifier.raised(RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp)
    )
}

@Composable
internal fun RowTile(on: Boolean, size: Dp = 40.dp, content: @Composable (Color) -> Unit) {
    val c = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (on) c.secondaryContainer else c.surfaceContainerHighest, Springs.effects(), label = "tileBg")
    val fg by animateColorAsState(if (on) c.onSecondaryContainer else c.onSurfaceVariant, Springs.effects(), label = "tileFg")
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(bg), contentAlignment = Alignment.Center) { content(fg) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LateLoading() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(150)
        shown = true
    }
    Box(Modifier.fillMaxWidth().padding(top = 160.dp).height(48.dp), contentAlignment = Alignment.Center) {
        if (shown) LoadingIndicator(Modifier.size(48.dp))
    }
}

@Composable
internal fun EmptyPage(icon: ImageVector, title: String, text: String? = null, button: String? = null, buttonIcon: ImageVector = Glyph.Add, top: Dp = 96.dp, onClick: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    var met by rememberSaveable { mutableStateOf(false) }
    val rise = remember { Animatable(if (met) 1f else 0f) }
    LaunchedEffect(Unit) {
        met = true
        rise.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 170f))
    }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = top), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(112.dp)
                    .graphicsLayer {
                        rotationZ = (rise.value - 1f) * 80f
                        scaleX = 0.5f + 0.5f * rise.value
                        scaleY = scaleX
                        alpha = (rise.value * 3f).coerceIn(0f, 1f)
                    }
                    .clip(MaterialShapes.Cookie9Sided.toShape())
                    .background(c.secondaryContainer)
            )
            Icon(
                icon,
                null,
                tint = c.onSecondaryContainer,
                modifier = Modifier.size(52.dp).graphicsLayer {
                    val late = ((rise.value - 0.25f) / 0.75f).coerceAtLeast(0f)
                    scaleX = 0.4f + 0.6f * late
                    scaleY = scaleX
                    alpha = late.coerceIn(0f, 1f)
                }
            )
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = c.onSurface, textAlign = TextAlign.Center)
        if (text != null) {
            Spacer(Modifier.height(8.dp))
            Text(text, style = PageType.rowSummary, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (button != null) {
            Spacer(Modifier.height(24.dp))
            PillButton(button, onClick, leading = { Icon(buttonIcon, null, Modifier.size(20.dp)) })
        }
    }
}
