package dev.yzewe.rynet.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.yzewe.rynet.data.Settings
import dev.yzewe.rynet.data.ThemeMode
import dev.yzewe.rynet.data.UiDebug
import kotlinx.coroutines.awaitCancellation
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

private val LocalKept = staticCompositionLocalOf<SnapshotStateMap<String, String>?> { null }

private val KeptSaver = mapSaver<SnapshotStateMap<String, String>>({ it.toMap() }, { m -> mutableStateMapOf(*m.map { (k, v) -> k to v as String }.toTypedArray()) })

@Composable
internal fun rememberKept(key: String): MutableState<String?> {
    val kept = LocalKept.current ?: remember { mutableStateMapOf() }
    return remember(kept, key) {
        object : MutableState<String?> {
            override var value: String?
                get() = kept[key]
                set(v) {
                    if (v == null) kept.remove(key) else kept[key] = v
                }

            override fun component1() = value

            override fun component2(): (String?) -> Unit = { value = it }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ComponentActivity.AppFrame(settings: Settings, content: @Composable () -> Unit) {
    val wanted = ThemeLook(
        when (settings.theme) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            ThemeMode.Dark, ThemeMode.Amoled -> true
        },
        settings.theme == ThemeMode.Amoled,
        settings.wallpaperColors,
        settings.seedColor
    )
    var applied by remember { mutableStateOf(wanted) }
    var shot by remember { mutableStateOf<OldLook?>(null) }
    var darkBars by remember { mutableStateOf(wanted.dark) }
    val tap = remember { LastTap() }
    val spread = remember { Animatable(0f) }
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repeat(2) { withFrameNanos {} }
            seen = true
            try {
                awaitCancellation()
            } finally {
                seen = false
            }
        }
    }
    if (wanted != applied && !seen) {
        applied = wanted
        darkBars = wanted.dark
        shot = null
    }
    LaunchedEffect(wanted) {
        if (wanted != applied) {
            val from = tap.recent()
            if (wanted.dynamic != applied.dynamic) animate(0f, 1f, animationSpec = tween(SETTLE_MS)) { _, _ -> }
            val old = window.snapshot()
            if (old != null) {
                spread.snapTo(0f)
                shot = OldLook(old.asImageBitmap(), from)
            }
            applied = wanted
            if (shot != null) repeat(2) { withFrameNanos {} }
        }
        shot?.let { old ->
            val easing = if (spread.value == 0f) FastOutSlowInEasing else LinearOutSlowInEasing
            spread.animateTo(1f, tween((old.duration * (1f - spread.value)).roundToInt(), easing = easing)) {
                if (old.passedTop(value)) darkBars = applied.dark
            }
        }
        darkBars = applied.dark
        shot = null
    }
    val dark = applied.dark
    SystemBars { darkBars }
    val root = LocalView.current
    SideEffect {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            root.importantForContentCapture = android.view.View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
    }
    UiDebug.enabled = settings.uiDebug
    if (settings.uiDebug) ScreenReport()
    RynetTheme(dynamic = applied.dynamic, dark = dark, amoled = applied.amoled, seed = applied.seed) {
        val snackbars = remember { Snackbars() }
        val tv = remember { isTv(this) }
        val kept = rememberSaveable(saver = KeptSaver) { mutableStateMapOf() }
        CompositionLocalProvider(
            LocalKept provides kept,
            LocalSnackbars provides snackbars,
            LocalSectionStyle provides SectionStyle.animated(settings),
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
            LocalRippleConfiguration provides if (tv) TV_RIPPLE else RippleConfiguration(),
            LocalRippleThemeConfiguration provides if (tv) RippleDefaults.InsetFocusRingThemeConfiguration else RippleDefaults.ThemeConfiguration
        ) {
            val page = MaterialTheme.colorScheme.page
            SideEffect { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page.toArgb())) }
            Box(Modifier.fillMaxSize().background(page).remembering(tap)) {
                content()
                SnackbarHost(snackbars)
                shot?.let { old -> Canvas(Modifier.fillMaxSize()) { with(old) { draw(spread.value) } } }
            }
        }
    }
}

@Composable
private fun ComponentActivity.SystemBars(isDark: () -> Boolean) {
    val dark = isDark()
    SideEffect {
        val bar = if (dark) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(bar, bar)
    }
}

private data class ThemeLook(val dark: Boolean, val amoled: Boolean, val dynamic: Boolean, val seed: Int)

private class LastTap {
    var at = Offset.Unspecified
    var time = 0L

    fun recent(): Offset? = at.takeIf { it.isSpecified && SystemClock.uptimeMillis() - time < TAP_RECENT_MS }
}

private fun Modifier.remembering(tap: LastTap) = pointerInput(tap) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.changedToUpIgnoreConsumed() }?.let {
                tap.at = it.position
                tap.time = it.uptimeMillis
            }
        }
    }
}

private class OldLook(private val image: ImageBitmap, private val from: Offset?) {
    private val hole = Path()
    private val reach = from?.let { hypot(max(it.x, image.width - it.x), max(it.y, image.height - it.y)) } ?: 0f

    val duration = if (from != null) 480 else 380

    fun passedTop(spread: Float) = if (from != null) spread * reach >= from.y else spread >= 0.5f

    fun DrawScope.draw(spread: Float) {
        val area = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (from == null) return drawImage(image, dstSize = area, alpha = 1f - spread)
        hole.rewind()
        hole.addOval(Rect(from, spread * reach))
        clipPath(hole, ClipOp.Difference) { drawImage(image, dstSize = area) }
    }
}

private const val TAP_RECENT_MS = 700L
private const val SETTLE_MS = 240

private suspend fun android.view.Window.snapshot(): android.graphics.Bitmap? {
    if (android.os.Build.VERSION.SDK_INT < 26) return null
    val view = decorView
    if (view.width <= 0 || view.height <= 0) return null
    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
    return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        try {
            android.view.PixelCopy.request(this, bitmap, { result ->
                cont.resume(if (result == android.view.PixelCopy.SUCCESS) bitmap else null) { _, _, _ -> }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            cont.resume(null) { _, _, _ -> }
        }
    }
}

@Composable
private fun ComponentActivity.ScreenReport() {
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    val bars = WindowInsets.systemBars
    val cut = WindowInsets.displayCutout
    val ime = WindowInsets.ime
    val gestures = WindowInsets.systemGestures
    val info = with(density) {
        listOf(
            "bars" to "t=${bars.getTop(this).toDp()} b=${bars.getBottom(this).toDp()}",
            "cutout" to "t=${cut.getTop(this).toDp()} l=${cut.getLeft(this, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp()}",
            "ime" to ime.getBottom(this).toDp().toString(),
            "gestures" to "b=${gestures.getBottom(this).toDp()}"
        )
    }
    LaunchedEffect(cfg, info) {
        kotlinx.coroutines.delay(500)
        val m = resources.displayMetrics
        val win = if (android.os.Build.VERSION.SDK_INT >= 30) windowManager.currentWindowMetrics.bounds.let { "${it.width()}x${it.height()}" } else null
        UiDebug.log(
            this@ScreenReport, "screen",
            *UiDebug.device(),
            "activity" to this@ScreenReport.javaClass.simpleName,
            "screenDp" to "${cfg.screenWidthDp}x${cfg.screenHeightDp}",
            "windowPx" to win,
            "displayPx" to "${m.widthPixels}x${m.heightPixels}",
            "density" to m.density,
            "densityDpi" to m.densityDpi,
            "stableDpi" to android.util.DisplayMetrics.DENSITY_DEVICE_STABLE,
            "fontScale" to cfg.fontScale,
            "orientation" to cfg.orientation,
            *info.toTypedArray()
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private val TV_RIPPLE = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.24f, hoveredAlpha = 0.08f, pressedAlpha = 0.16f))
