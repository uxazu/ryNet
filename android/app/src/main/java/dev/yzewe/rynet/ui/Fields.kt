package dev.yzewe.rynet.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.delay

@Composable
internal fun fieldColors(container: Color = Color.Unspecified, error: Color = Color.Unspecified) = TextFieldDefaults.colors(
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    errorIndicatorColor = error,
    focusedContainerColor = container,
    unfocusedContainerColor = container
)

@Composable
internal fun wrongAfterPause(value: String, valid: Boolean): Boolean {
    val fine = valid || value.isBlank()
    var wrong by remember { mutableStateOf(false) }
    LaunchedEffect(value, fine) {
        if (!fine && !wrong) delay(1000)
        wrong = !fine
    }
    return wrong && !fine
}

@Composable
internal fun MonoField(
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    hint: String? = null,
    error: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Unspecified,
    lines: IntRange = 1..1,
    colors: TextFieldColors = fieldColors()
) {
    TextField(
        value = value,
        onValueChange = onValue,
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = hint?.let { { Text(it) } },
        singleLine = lines.last == 1,
        minLines = lines.first,
        maxLines = lines.last,
        isError = error,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
        shape = Segments.Card,
        colors = colors,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier.fillMaxWidth().remoteField(Segments.Card)
    )
}
