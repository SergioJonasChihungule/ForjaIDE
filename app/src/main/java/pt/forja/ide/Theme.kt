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
    primary = Color(0xFF7BD3E8),
    onPrimary = Color(0xFF003640),
    primaryContainer = Color(0xFF004E5C),
    onPrimaryContainer = Color(0xFFA6EEFF),
    secondary = Color(0xFFADCCD4),
    onSecondary = Color(0xFF19343B),
    secondaryContainer = Color(0xFF2F4B52),
    onSecondaryContainer = Color(0xFFC8E8F0),
    tertiary = Color(0xFFBBC5EF),
    onTertiary = Color(0xFF282E4F),
    tertiaryContainer = Color(0xFF3E4568),
    onTertiaryContainer = Color(0xFFDAE2FF),
    error = Color(0xFFFFB4AA),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000B),
    onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF101415),
    onBackground = Color(0xFFDEE3E5),
    surface = Color(0xFF101415),
    onSurface = Color(0xFFDEE3E5),
    inverseSurface = Color(0xFFDEE3E5),
    inverseOnSurface = Color(0xFF2D3132),
    surfaceContainerLowest = Color(0xFF0B0F10),
    surfaceContainerLow = Color(0xFF181C1D),
    surfaceContainer = Color(0xFF1C2021),
    surfaceContainerHigh = Color(0xFF272B2C),
    surfaceContainerHighest = Color(0xFF313536),
    surfaceVariant = Color(0xFF3E494B),
    onSurfaceVariant = Color(0xFFBCC9CC),
    outline = Color(0xFF879396),
    outlineVariant = Color(0xFF3E494B),
    inversePrimary = Color(0xFF00687A)
)
private val Light = lightColorScheme(
    primary = Color(0xFF00687A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFA6EEFF),
    onPrimaryContainer = Color(0xFF001F26),
    secondary = Color(0xFF47636A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC8E8F0),
    onSecondaryContainer = Color(0xFF031F25),
    tertiary = Color(0xFF555D81),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDAE2FF),
    onTertiaryContainer = Color(0xFF141938),
    error = Color(0xFFB91C1E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF420001),
    background = Color(0xFFF5FAFC),
    onBackground = Color(0xFF181C1D),
    surface = Color(0xFFF5FAFC),
    onSurface = Color(0xFF181C1D),
    inverseSurface = Color(0xFF2D3132),
    inverseOnSurface = Color(0xFFECF2F3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF4F6),
    surfaceContainer = Color(0xFFE9EFF0),
    surfaceContainerHigh = Color(0xFFE4E9EA),
    surfaceContainerHighest = Color(0xFFDEE3E5),
    surfaceVariant = Color(0xFFD8E5E8),
    onSurfaceVariant = Color(0xFF3E494B),
    outline = Color(0xFF6D797C),
    outlineVariant = Color(0xFFBCC9CC),
    inversePrimary = Color(0xFF7BD3E8)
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
