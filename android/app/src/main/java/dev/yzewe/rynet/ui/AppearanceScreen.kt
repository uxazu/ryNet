@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package dev.yzewe.rynet.ui

import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.AppIcon
import dev.yzewe.rynet.data.HomeBg
import dev.yzewe.rynet.data.HomeButton
import dev.yzewe.rynet.data.SectionDivider
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.ThemeMode
import kotlin.math.abs

private val RADII = listOf(0, 4, 8, 12, 16, 20, 24, 28)

@Composable
fun AppearanceScreen(settings: Settings, onChange: (Settings) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var icon by rememberKept("icon")
    val res = LocalResources.current
    PageScaffold(stringResource(R.string.settings_app_appearance), onBack = onBack) {
        item {
            Column {
                ChoiceBlock(stringResource(R.string.settings_theme), ThemeMode.entries, settings.theme, { res.getString(it.title) }) { onChange(settings.copy(theme = it)) }
                Group(
                    items = listOfNotNull(
                        Item(
                            Glyph.Wallpaper,
                            stringResource(R.string.settings_dynamic_colors),
                            stringResource(R.string.settings_dynamic_colors_summary),
                            settings.wallpaperColors
                        ) { onChange(settings.copy(wallpaperColors = !settings.wallpaperColors)) }.takeIf { HasWallpaperColors }
                    ),
                    after = {
                        if (HasWallpaperColors) {
                            Fold(!settings.wallpaperColors) { GroupCard { SeedSwatches(settings, onChange) } }
                        } else {
                            GroupCard { SeedSwatches(settings, onChange) }
                        }
                        SegmentDivider()
                        IconRow(icon != null) { icon = AppIcon.current(ctx).name }
                    }
                )
            }
        }
        item {
            Column {
                SamplePicker(stringResource(R.string.settings_home_bg), HomeBg.entries, settings.homeBg, { it.title }, 0.72f, { onChange(settings.copy(homeBg = it)) }) { bg, _ -> HomeBgSample(bg, Modifier.fillMaxSize(), SAMPLE_CORNER) }
                if (!isWide()) {
                    SamplePicker(stringResource(R.string.settings_home_button), HomeButton.entries, settings.homeButton, { it.title }, 1.2f, { onChange(settings.copy(homeButton = it)) }) { b, mark -> ButtonSample(b, settings.homeBg, mark) }
                }
                StepBlock(
                    stringResource(R.string.settings_card_corners),
                    RADII,
                    RADII.minBy { abs(it - settings.sectionRadius) },
                    { "$it" },
                    tick = { "$it" },
                    live = true
                ) { onChange(settings.copy(sectionRadius = it)) }
                ChoiceBlock(
                    stringResource(R.string.settings_group_spacing),
                    SectionDivider.entries,
                    settings.sectionDivider,
                    { res.getString(it.title) }
                ) { onChange(settings.copy(sectionDivider = it)) }
            }
        }
    }
    icon?.let { IconSheet(AppIcon.valueOf(it), { i -> icon = i.name }, onDismiss = { icon = null }) }
}

private val SAMPLE_CORNER = 15.dp

@Composable
private fun <T> SamplePicker(title: String, options: List<T>, selected: T, label: (T) -> Int, aspect: Float, onPick: (T) -> Unit, sample: @Composable (T, Float) -> Unit) {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    BlockTitle(title)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { o ->
            val on = o == selected
            val ring by animateColorAsState(if (on) c.primary else c.outlineVariant.copy(alpha = 0.6f), label = "bgRing")
            val mark by animateFloatAsState(if (on) 1f else 0f, Springs.bouncy(), label = "bgMark")
            val src = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).selectable(on, src, null, role = Role.RadioButton) {
                    view.haptic(Haptic.Segment)
                    onPick(o)
                },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val shape = RoundedCornerShape(20.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .border((1.5f + 1.5f * mark).dp, ring, shape)
                        .padding(5.dp)
                        .graphicsLayer {
                            scaleX = 1.03f - 0.05f * mark
                            scaleY = 1.02f - 0.035f * mark
                        }
                        .clip(RoundedCornerShape(SAMPLE_CORNER))
                        .indication(src, androidx.compose.material3.ripple()),
                    contentAlignment = Alignment.Center
                ) { sample(o, mark) }
                Text(stringResource(label(o)), style = MaterialTheme.typography.labelLarge, color = if (on) c.primary else c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun ButtonSample(button: HomeButton, bg: HomeBg, mark: Float) {
    val c = MaterialTheme.colorScheme
    HomeBgSample(bg, Modifier.fillMaxSize(), SAMPLE_CORNER, 29.dp)
    Box(
        Modifier
            .graphicsLayer {
                scaleX = 1f + 0.08f * mark
                scaleY = scaleX
            }
            .raised(CircleShape)
            .size(48.dp)
            .background(c.card, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val tint = lerp(c.onSurfaceVariant, c.onSurface, mark.coerceIn(0f, 1f))
        when (button) {
            HomeButton.Routes -> FilledIcon(Glyph.Route, null, tint, Modifier.size(24.dp))
            HomeButton.Speed -> FilledIcon(Glyph.Speed, null, tint, Modifier.size(24.dp))
            HomeButton.Pause -> PauseMark(false, tint)
        }
    }
}

@Composable
private fun IconRow(sheetOpen: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val src = remember { MutableInteractionSource() }
    val icon = remember(sheetOpen) { AppIcon.current(ctx) }
    SettingsRow(
        shape = RoundedCornerShape(Segments.Inner),
        onClick = {
            view.haptic(Haptic.Tap)
            onClick()
        },
        leading = { RowIcon(Glyph.Apps) },
        title = stringResource(R.string.settings_icon),
        summary = stringResource(icon.title),
        interactionSource = src
    ) {
        AnimatedContent(
            targetState = icon,
            transitionSpec = { (fadeIn(Springs.effects()) + scaleIn(Springs.bouncy(), 0.6f)) togetherWith (fadeOut(Springs.effects()) + scaleOut(targetScale = 0.6f)) using SizeTransform(clip = false) },
            label = "appIcon"
        ) { AppIconImage(it, 36.dp) }
    }
}
