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
    primary = Color(0xFFB7C4FF),
    onPrimary = Color(0xFF262B5F),
    primaryContainer = Color(0xFF3B4378),
    onPrimaryContainer = Color(0xFFDBE1FF),
    secondary = Color(0xFFC0C6DE),
    onSecondary = Color(0xFF2B2F43),
    secondaryContainer = Color(0xFF41465A),
    onSecondaryContainer = Color(0xFFDCE2FB),
    tertiary = Color(0xFFE3BBD8),
    onTertiary = Color(0xFF45263E),
    tertiaryContainer = Color(0xFF5D3C56),
    onTertiaryContainer = Color(0xFFFFD7F5),
    error = Color(0xFFFFB4AA),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000B),
    onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF131316),
    onBackground = Color(0xFFE1E2E7),
    surface = Color(0xFF131316),
    onSurface = Color(0xFFE1E2E7),
    inverseSurface = Color(0xFFE1E2E7),
    inverseOnSurface = Color(0xFF2F3034),
    surfaceContainerLowest = Color(0xFF0D0E11),
    surfaceContainerLow = Color(0xFF1B1B1E),
    surfaceContainer = Color(0xFF1F1F23),
    surfaceContainerHigh = Color(0xFF292A2D),
    surfaceContainerHighest = Color(0xFF343538),
    surfaceVariant = Color(0xFF44464F),
    onSurfaceVariant = Color(0xFFC4C6D1),
    outline = Color(0xFF8E909A),
    outlineVariant = Color(0xFF44464F),
    inversePrimary = Color(0xFF515B92)
)
private val Light = lightColorScheme(
    primary = Color(0xFF515B92),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBE1FF),
    onPrimaryContainer = Color(0xFF131546),
    secondary = Color(0xFF595D73),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE2FB),
    onSecondaryContainer = Color(0xFF171A2C),
    tertiary = Color(0xFF76546E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFD7F5),
    onTertiaryContainer = Color(0xFF2E1128),
    error = Color(0xFFB91C1E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF420001),
    background = Color(0xFFF8F9FE),
    onBackground = Color(0xFF1B1B1E),
    surface = Color(0xFFF8F9FE),
    onSurface = Color(0xFF1B1B1E),
    inverseSurface = Color(0xFF2F3034),
    inverseOnSurface = Color(0xFFEFF0F5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F3F8),
    surfaceContainer = Color(0xFFEDEEF2),
    surfaceContainerHigh = Color(0xFFE7E8EC),
    surfaceContainerHighest = Color(0xFFE1E2E7),
    surfaceVariant = Color(0xFFDFE2ED),
    onSurfaceVariant = Color(0xFF44464F),
    outline = Color(0xFF747780),
    outlineVariant = Color(0xFFC4C6D1),
    inversePrimary = Color(0xFFB7C4FF)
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
