package net.golistgo.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val GoListGoColorScheme = lightColorScheme(
    primary = JsBlue,
    onPrimary = JsOnPrimary,
    secondary = JsCyan,
    background = JsBackground,
    onBackground = JsText,
    surface = JsSurface,
    onSurface = JsText,
    surfaceVariant = JsSurfaceVariant,
    onSurfaceVariant = JsMutedText,
    surfaceContainerLowest = JsSurface,
    surfaceContainerLow = JsSurface,
    surfaceContainer = JsSurface,
    surfaceContainerHigh = JsSurface,
    surfaceContainerHighest = JsSurface,
    outline = JsBorder
)

@Composable
fun GoListGoTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = GoListGoColorScheme,
        typography = Typography,
        content = content
    )
}