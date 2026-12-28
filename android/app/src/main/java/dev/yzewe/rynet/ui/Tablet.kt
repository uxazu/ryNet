@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package dev.yzewe.rynet.ui

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.yzewe.rynet.R
import dev.yzewe.rynet.data.AppIcon
import dev.yzewe.rynet.data.Selection
import dev.yzewe.rynet.data.Subs

val ExpandedWidth = 840.dp

val LocalPane = staticCompositionLocalOf { false }

val LocalPaneRoot = staticCompositionLocalOf { false }

@Composable
fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp.dp >= ExpandedWidth

@Composable
fun pageColor(): Color = if (LocalPane.current) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.page

enum class RailTab(val icon: ImageVector, @get:StringRes val title: Int) {
    Home(Glyph.Home, R.string.rail_home),
    Rules(Glyph.Route, R.string.routes_title),
    Speed(Glyph.Speed, R.string.home_speed),
    Log(Glyph.Bug, R.string.settings_diag),
    Settings(Glyph.Settings, R.string.settings_title)
}

private fun railOpen(ctx: Context, tab: RailTab, target: Selection?) {
    val home = Intent(ctx, HomeActivity::class.java)
    val next = when (tab) {
        RailTab.Home -> null
        RailTab.Rules -> SettingsActivity.routes(ctx)
        RailTab.Speed -> SpeedActivity.intent(ctx, target ?: Subs.selection(ctx) ?: return)
        RailTab.Log -> SettingsActivity.diag(ctx)
        RailTab.Settings -> SettingsActivity.intent(ctx)
    }
    val still = ActivityOptions.makeCustomAnimation(ctx, 0, 0).toBundle()
    val atHome = ctx is HomeActivity && !ctx.single
    when {
        next == null -> if (!atHome) ctx.startActivity(home, still)
        atHome -> ctx.startActivity(next, still)
        else -> ctx.startActivities(arrayOf(home, next), still)
    }
}

@Composable
fun WideFrame(tab: RailTab, backdrop: @Composable () -> Unit = {}, target: Selection? = null, inner: Boolean = false, content: @Composable RowScope.() -> Unit) {
    val ctx = LocalContext.current
    val tv = remember { isTv(ctx) }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.page)) {
        backdrop()
        Row(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .padding(horizontal = if (tv) 24.dp else 0.dp, vertical = if (tv) 12.dp else 0.dp)
        ) {
            Rail(tab, tv && !inner && tab != RailTab.Home) { if (it != tab || ctx !is HomeActivity && it == RailTab.Settings) railOpen(ctx, it, target) }
            Row(
                Modifier.weight(1f).fillMaxHeight().padding(top = 12.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

internal val LocalRail = staticCompositionLocalOf<FocusRequester?> { null }

internal val LocalAside = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
internal fun aside(): (String) -> Unit {
    val ctx = LocalContext.current
    return LocalAside.current ?: { ctx.startActivity(SettingsActivity.intent(ctx, it)) }
}

@Composable
fun Pane(modifier: Modifier = Modifier, root: Boolean = true, content: @Composable () -> Unit) {
    Box(modifier.fillMaxHeight().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.surfaceContainerLow).focusGroup()) {
        CompositionLocalProvider(LocalPane provides true, LocalPaneRoot provides root, content = content)
    }
}

@Composable
private fun Rail(tab: RailTab, focused: Boolean, onPick: (RailTab) -> Unit) {
    val current = LocalRail.current ?: remember { FocusRequester() }
    if (focused) LaunchedEffect(Unit) { runCatching { current.requestFocus() } }
    fun mark(t: RailTab) = if (t == tab) Modifier.focusRequester(current) else Modifier
    Column(
        Modifier.width(80.dp * railScale() + 8.dp).fillMaxHeight().padding(vertical = 12.dp).focusProperties { onEnter = { current.requestFocus() } }.focusGroup(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (LocalConfiguration.current.screenHeightDp >= 480) {
            RailMark()
            Spacer(Modifier.height(12.dp))
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RailTab.entries.dropLast(1).forEach { RailItem(it, it == tab, mark(it), onPick) }
        }
        RailItem(RailTab.Settings, tab == RailTab.Settings, mark(RailTab.Settings), onPick)
    }
}

@Composable
private fun railScale() = LocalDensity.current.fontScale.coerceIn(1f, 1.4f)

@Composable
private fun RailMark() {
    val ctx = LocalContext.current
    val icon = remember { AppIcon.current(ctx) }
    val tint = MaterialTheme.colorScheme.primary
    Box(Modifier.padding(top = 4.dp).size(40.dp), contentAlignment = Alignment.Center) {
        if (icon == AppIcon.Classic) LogoMark(tint, Modifier.fillMaxSize())
        else Icon(painterResource(icon.notif), null, tint = tint, modifier = Modifier.requiredSize((icon.markSize * 2).dp))
    }
}

@Composable
private fun RailItem(tab: RailTab, selected: Boolean, modifier: Modifier, onPick: (RailTab) -> Unit) {
    val c = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val view = LocalView.current
    val shape = RoundedCornerShape(18.dp)
    val bg by animateColorAsState(if (selected) c.secondaryContainer else c.secondaryContainer.copy(alpha = 0f), Springs.effects(), label = "railBg")
    Column(
        modifier
            .width(80.dp * railScale())
            .remoteFocus(src, shape, inward = true)
            .clip(shape)
            .clickable(src, indication = null, role = Role.Tab) {
                view.haptic(Haptic.Segment)
                onPick(tab)
            }
            .semantics { this.selected = selected }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(width = 56.dp, height = 32.dp).clip(CircleShape).background(bg).indication(src, PressIndication),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                FilledIcon(tab.icon, null, c.onSecondaryContainer, Modifier.size(24.dp))
            } else {
                Icon(tab.icon, null, tint = c.onSurfaceVariant, modifier = Modifier.size(24.dp))
            }
        }
        Text(
            stringResource(tab.title),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = if (selected) c.onSurface else c.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
internal fun PaneNavItem(icon: ImageVector, text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val src = remember { MutableInteractionSource() }
    val view = LocalView.current
    val bg by animateColorAsState(if (selected) c.secondaryContainer else c.secondaryContainer.copy(alpha = 0f), Springs.effects(), label = "paneBg")
    val spot by animateColorAsState(if (selected) c.primary else c.primaryContainer, Springs.effects(), label = "paneSpot")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .remoteFocus(src, CircleShape, inward = true)
            .clip(CircleShape)
            .background(bg)
            .clickable(src, ripple(), role = Role.Tab) {
                view.haptic(Haptic.Segment)
                onClick()
            }
            .semantics { this.selected = selected }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(spot), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = inkOn(spot, c.onPrimaryContainer, c.onPrimary), modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) c.onSecondaryContainer else c.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier,
    hint: String = stringResource(R.string.settings_search_hint),
    container: Color = MaterialTheme.colorScheme.inner
) {
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Row(
        modifier.height(56.dp).clip(CircleShape).background(container).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Glyph.Search, null, tint = c.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value,
                onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.onSurface),
                cursorBrush = SolidColor(c.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().remoteField()
            )
        }
        if (value.isNotEmpty()) {
            IconButton(onClick = { onChange("") }) {
                Icon(Glyph.Close, stringResource(R.string.settings_search_clear), tint = c.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}
