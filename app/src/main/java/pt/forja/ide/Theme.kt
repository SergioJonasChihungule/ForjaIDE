package pt.forja.ide

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import pt.forja.core.Severity
import pt.forja.core.Style

private val Dark = darkColorScheme(
    primary = Color(0xFFB9BEFF), onPrimary = Color(0xFF1C2266), primaryContainer = Color(0xFF363D80), onPrimaryContainer = Color(0xFFE0E2FF),
    secondary = Color(0xFFE0B98C), onSecondary = Color(0xFF402A10), secondaryContainer = Color(0xFF32364F), onSecondaryContainer = Color(0xFFE2E4F0),
    background = Color(0xFF171924), onBackground = Color(0xFFE2E4F0), surface = Color(0xFF171924), onSurface = Color(0xFFE2E4F0),
    surfaceVariant = Color(0xFF272A3D), onSurfaceVariant = Color(0xFFACB0C6), surfaceContainerLowest = Color(0xFF11131C),
    surfaceContainerLow = Color(0xFF1B1E2B), surfaceContainer = Color(0xFF1F2231), surfaceContainerHigh = Color(0xFF272A3D),
    surfaceContainerHighest = Color(0xFF30344A), outline = Color(0xFF777C96), outlineVariant = Color(0xFF343850),
    error = Color(0xFFFF9C8C), onError = Color(0xFF5C1309)
)
private val Light = lightColorScheme(
    primary = Color(0xFF474FB8), onPrimary = Color.White, primaryContainer = Color(0xFFE0E2FF), onPrimaryContainer = Color(0xFF0D1357),
    secondary = Color(0xFF80562A), onSecondary = Color.White, secondaryContainer = Color(0xFFE3E5F3), onSecondaryContainer = Color(0xFF1B1D2B),
    background = Color(0xFFFAFAFE), onBackground = Color(0xFF1B1D2B), surface = Color(0xFFFAFAFE), onSurface = Color(0xFF1B1D2B),
    surfaceVariant = Color(0xFFE6E8F4), onSurfaceVariant = Color(0xFF50546B), surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F5FB), surfaceContainer = Color(0xFFEEEFF8), surfaceContainerHigh = Color(0xFFE6E8F4),
    surfaceContainerHighest = Color(0xFFDEE0EF), outline = Color(0xFF777B92), outlineVariant = Color(0xFFCCCFE0),
    error = Color(0xFFB3271B), onError = Color.White
)

/** Cores do código e dos problemas. O amarelo dos avisos não é o `secondary`, que é igual ao das palavras-chave. */
class CodeColors(private val m: Map<Style, Color>, private val error: Color, private val warning: Color) {
    operator fun get(s: Style) = m.getValue(s)
    operator fun get(s: Severity) = when (s) { Severity.ERROR -> error; Severity.WARNING -> warning }
}

private val DarkCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFFE0B98C), Style.STRING to Color(0xFFA9D18E), Style.NUMBER to Color(0xFF82C4E0), Style.COMMENT to Color(0xFF888DA8),
    Style.ANNOTATION to Color(0xFFD6CB74), Style.FUNCTION to Color(0xFF9DC4F0), Style.TYPE to Color(0xFFD9DFEE), Style.COMPOSABLE to Color(0xFF8ED1B5),
    Style.PROPERTY to Color(0xFFD5B4DC), Style.TAG to Color(0xFFE0B98C), Style.ATTR to Color(0xFF9DC4F0), Style.PUNCT to Color(0xFFACB0C6)
), error = Color(0xFFFF5F57), warning = Color(0xFFF5C542))
private val LightCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFF8A4B08), Style.STRING to Color(0xFF3B6B1E), Style.NUMBER to Color(0xFF0B648A), Style.COMMENT to Color(0xFF646980),
    Style.ANNOTATION to Color(0xFF766A00), Style.FUNCTION to Color(0xFF1F5AA0), Style.TYPE to Color(0xFF2A3550), Style.COMPOSABLE to Color(0xFF23694F),
    Style.PROPERTY to Color(0xFF7A3D86), Style.TAG to Color(0xFF8A4B08), Style.ATTR to Color(0xFF1F5AA0), Style.PUNCT to Color(0xFF50546B)
), error = Color(0xFFD11F1F), warning = Color(0xFF8F6200))

val LocalCode = staticCompositionLocalOf { DarkCode }

@Composable
fun ForjaTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    CompositionLocalProvider(LocalCode provides if (dark) DarkCode else LightCode) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
