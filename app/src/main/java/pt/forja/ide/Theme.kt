package pt.forja.ide

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import pt.forja.core.Style

private val Dark = darkColorScheme(
    primary = Color(0xFF8ED1B5), onPrimary = Color(0xFF07382A), primaryContainer = Color(0xFF24483C), onPrimaryContainer = Color(0xFFC5F0DD),
    secondary = Color(0xFFE0B98C), onSecondary = Color(0xFF402A10), secondaryContainer = Color(0xFF2B3B37), onSecondaryContainer = Color(0xFFDCE5E1),
    background = Color(0xFF17201E), onBackground = Color(0xFFDCE5E1), surface = Color(0xFF17201E), onSurface = Color(0xFFDCE5E1),
    surfaceVariant = Color(0xFF263330), onSurfaceVariant = Color(0xFFA3B3AD), surfaceContainerLowest = Color(0xFF121917),
    surfaceContainerLow = Color(0xFF1B2523), surfaceContainer = Color(0xFF1E2927), surfaceContainerHigh = Color(0xFF263330),
    surfaceContainerHighest = Color(0xFF2E3D39), outline = Color(0xFF6E807A), outlineVariant = Color(0xFF31403C),
    error = Color(0xFFFF9C8C), onError = Color(0xFF5C1309)
)
private val Light = lightColorScheme(
    primary = Color(0xFF23694F), onPrimary = Color.White, primaryContainer = Color(0xFFC2E8D7), onPrimaryContainer = Color(0xFF062B1E),
    secondary = Color(0xFF80562A), onSecondary = Color.White, secondaryContainer = Color(0xFFDFE9E5), onSecondaryContainer = Color(0xFF1A2623),
    background = Color(0xFFF7FAF8), onBackground = Color(0xFF1A2623), surface = Color(0xFFF7FAF8), onSurface = Color(0xFF1A2623),
    surfaceVariant = Color(0xFFE2EAE7), onSurfaceVariant = Color(0xFF4C5C57), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5F3), surfaceContainer = Color(0xFFEBF1EE), surfaceContainerHigh = Color(0xFFE2EAE7),
    surfaceContainerHighest = Color(0xFFD9E3DF), outline = Color(0xFF75867F), outlineVariant = Color(0xFFCBD6D2),
    error = Color(0xFFB3271B), onError = Color.White
)

class CodeColors(private val m: Map<Style, Color>) { operator fun get(s: Style) = m.getValue(s) }

private val DarkCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFFE0B98C), Style.STRING to Color(0xFFA9D18E), Style.NUMBER to Color(0xFF82C4E0), Style.COMMENT to Color(0xFF7C8F88),
    Style.ANNOTATION to Color(0xFFD6CB74), Style.FUNCTION to Color(0xFF9DC4F0), Style.TYPE to Color(0xFFD9DFEE), Style.COMPOSABLE to Color(0xFF8ED1B5),
    Style.PROPERTY to Color(0xFFD5B4DC), Style.TAG to Color(0xFFE0B98C), Style.ATTR to Color(0xFF9DC4F0), Style.PUNCT to Color(0xFFA3B3AD)
))
private val LightCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFF8A4B08), Style.STRING to Color(0xFF3B6B1E), Style.NUMBER to Color(0xFF0B648A), Style.COMMENT to Color(0xFF6B7B75),
    Style.ANNOTATION to Color(0xFF766A00), Style.FUNCTION to Color(0xFF1F5AA0), Style.TYPE to Color(0xFF2A3550), Style.COMPOSABLE to Color(0xFF23694F),
    Style.PROPERTY to Color(0xFF7A3D86), Style.TAG to Color(0xFF8A4B08), Style.ATTR to Color(0xFF1F5AA0), Style.PUNCT to Color(0xFF4C5C57)
))

val LocalCode = staticCompositionLocalOf { DarkCode }

@Composable
fun ForjaTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    CompositionLocalProvider(LocalCode provides if (dark) DarkCode else LightCode) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
