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
    primary = Color(0xFFAFC6FF),
    onPrimary = Color(0xFF1E2D5F),
    primaryContainer = Color(0xFF324478),
    onPrimaryContainer = Color(0xFFD7E3FF),
    secondary = Color(0xFFBDC7DE),
    onSecondary = Color(0xFF293043),
    secondaryContainer = Color(0xFF3F475A),
    onSecondaryContainer = Color(0xFFD8E3FB),
    tertiary = Color(0xFFDFBCDD),
    onTertiary = Color(0xFF422742),
    tertiaryContainer = Color(0xFF5A3D59),
    onTertiaryContainer = Color(0xFFFCD7FA),
    error = Color(0xFFFFB4AA),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000B),
    onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF121316),
    onBackground = Color(0xFFE1E2E7),
    surface = Color(0xFF121316),
    onSurface = Color(0xFFE1E2E7),
    inverseSurface = Color(0xFFE1E2E7),
    inverseOnSurface = Color(0xFF2F3034),
    surfaceContainerLowest = Color(0xFF0D0E11),
    surfaceContainerLow = Color(0xFF1A1B1E),
    surfaceContainer = Color(0xFF1E2023),
    surfaceContainerHigh = Color(0xFF292A2D),
    surfaceContainerHighest = Color(0xFF333538),
    surfaceVariant = Color(0xFF43474F),
    onSurfaceVariant = Color(0xFFC2C6D1),
    outline = Color(0xFF8D919A),
    outlineVariant = Color(0xFF43474F),
    inversePrimary = Color(0xFF495D92)
)
private val Light = lightColorScheme(
    primary = Color(0xFF495D92),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E3FF),
    onPrimaryContainer = Color(0xFF0B1746),
    secondary = Color(0xFF565E73),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD8E3FB),
    onSecondaryContainer = Color(0xFF151B2C),
    tertiary = Color(0xFF735472),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFCD7FA),
    onTertiaryContainer = Color(0xFF2C122B),
    error = Color(0xFFB91C1E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF420001),
    background = Color(0xFFF7F9FE),
    onBackground = Color(0xFF1A1B1E),
    surface = Color(0xFFF7F9FE),
    onSurface = Color(0xFF1A1B1E),
    inverseSurface = Color(0xFF2F3034),
    inverseOnSurface = Color(0xFFEFF1F5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F4F8),
    surfaceContainer = Color(0xFFECEEF2),
    surfaceContainerHigh = Color(0xFFE6E8EC),
    surfaceContainerHighest = Color(0xFFE1E2E7),
    surfaceVariant = Color(0xFFDEE2ED),
    onSurfaceVariant = Color(0xFF43474F),
    outline = Color(0xFF737780),
    outlineVariant = Color(0xFFC2C6D1),
    inversePrimary = Color(0xFFAFC6FF)
)

/** Cores do código e dos problemas. O amarelo dos avisos não é o `secondary`, que é igual ao das palavras-chave. */
class CodeColors(private val m: Map<Style, Color>, private val error: Color, private val warning: Color, /** O botão de compilar. */ val play: Color) {
    operator fun get(s: Style) = m.getValue(s)
    operator fun get(s: Severity) = when (s) { Severity.ERROR -> error; Severity.WARNING -> warning }
}

private val DarkCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFFE0B98C), Style.STRING to Color(0xFFA9D18E), Style.NUMBER to Color(0xFF82C4E0), Style.COMMENT to Color(0xFF888DA8),
    Style.ANNOTATION to Color(0xFFD6CB74), Style.FUNCTION to Color(0xFF9DC4F0), Style.TYPE to Color(0xFFD9DFEE), Style.COMPOSABLE to Color(0xFF8ED1B5),
    Style.PROPERTY to Color(0xFFD5B4DC), Style.TAG to Color(0xFFE0B98C), Style.ATTR to Color(0xFF9DC4F0), Style.PUNCT to Color(0xFFACB0C6)
), error = Color(0xFFFF5F57), warning = Color(0xFFF5C542), play = Color(0xFF4CAF50))
private val LightCode = CodeColors(mapOf(
    Style.KEYWORD to Color(0xFF8A4B08), Style.STRING to Color(0xFF3B6B1E), Style.NUMBER to Color(0xFF0B648A), Style.COMMENT to Color(0xFF646980),
    Style.ANNOTATION to Color(0xFF766A00), Style.FUNCTION to Color(0xFF1F5AA0), Style.TYPE to Color(0xFF2A3550), Style.COMPOSABLE to Color(0xFF23694F),
    Style.PROPERTY to Color(0xFF7A3D86), Style.TAG to Color(0xFF8A4B08), Style.ATTR to Color(0xFF1F5AA0), Style.PUNCT to Color(0xFF50546B)
), error = Color(0xFFD11F1F), warning = Color(0xFF8F6200), play = Color(0xFF2E7D32))

val LocalCode = staticCompositionLocalOf { DarkCode }

@Composable
fun ForjaTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.DARK -> true; ThemeMode.LIGHT -> false }
    CompositionLocalProvider(LocalCode provides if (dark) DarkCode else LightCode) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
