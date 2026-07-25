package cc.qint.m4atrimmer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF006B5F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9EF2E2),
    onPrimaryContainer = Color(0xFF00201C),
    secondary = Color(0xFF4B635E),
    tertiary = Color(0xFF725B00),
    tertiaryContainer = Color(0xFFFFE081),
    background = Color(0xFFF7F9FA),
    surface = Color(0xFFF7F9FA),
    surfaceVariant = Color(0xFFDDE5E2),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF82D5C6),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF005047),
    onPrimaryContainer = Color(0xFF9EF2E2),
    secondary = Color(0xFFB2CCC5),
    tertiary = Color(0xFFE8C449),
    tertiaryContainer = Color(0xFF564500),
    background = Color(0xFF111514),
    surface = Color(0xFF111514),
    surfaceVariant = Color(0xFF3F4946),
    error = Color(0xFFFFB4AB),
)

@Composable
fun M4ATrimmerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
