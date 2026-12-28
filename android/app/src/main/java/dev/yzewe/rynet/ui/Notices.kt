package dev.yzewe.rynet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import dev.yzewe.rynet.data.Settings
import kotlin.math.abs

class Notices(private val dismissed: List<String>, private val onDismiss: (String) -> Unit) {
    fun hidden(scope: String, text: String) = Settings.noticeKey(scope, text) in dismissed

    fun dismiss(scope: String, text: String) = onDismiss(Settings.noticeKey(scope, text))
}

val LocalNotices = compositionLocalOf<Notices?> { null }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeAway(scope: String, text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val notices = LocalNotices.current
    if (notices == null) {
        content()
        return
    }
    val state = rememberSwipeToDismissBoxState()
    val view = LocalView.current
    SwipeToDismissBox(
        state,
        backgroundContent = {},
        modifier = modifier,
        onDismiss = {
            view.haptic(Haptic.Confirm)
            notices.dismiss(scope, text)
        }
    ) {
        Box(Modifier.graphicsLayer { alpha = 1f - (abs(runCatching { state.requireOffset() }.getOrDefault(0f)) / size.width).coerceIn(0f, 1f) }) { content() }
    }
}
