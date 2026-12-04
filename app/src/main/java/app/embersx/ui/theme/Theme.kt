package app.embersx.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Paleta azul (inspirada no azul do PS2): fundo marinho, destaques em azul claro.
// O fundo da janela antes do Compose desenhar fica em res/values/colors.xml (app_background).
private val AppColors = darkColorScheme(
    primary = Color(0xFF7FB0FF),
    onPrimary = Color(0xFF002A66),
    primaryContainer = Color(0xFF1C4A9A),
    onPrimaryContainer = Color(0xFFDCE7FF),
    secondary = Color(0xFF7FD6FF),
    onSecondary = Color(0xFF00344A),
    secondaryContainer = Color(0xFF1B3F66),
    onSecondaryContainer = Color(0xFFCFE8FF),
    tertiary = Color(0xFFB9A8FF),
    background = Color(0xFF0A1222),
    onBackground = Color(0xFFE6ECF7),
    surface = Color(0xFF0D1629),
    onSurface = Color(0xFFE6ECF7),
    surfaceVariant = Color(0xFF1E2B44),
    onSurfaceVariant = Color(0xFFB9C4D8),
    surfaceContainerLowest = Color(0xFF080F1C),
    surfaceContainerLow = Color(0xFF101A2F),
    surfaceContainer = Color(0xFF132036),
    surfaceContainerHigh = Color(0xFF1A2842),
    surfaceContainerHighest = Color(0xFF22324F),
    outline = Color(0xFF475877),
    outlineVariant = Color(0xFF2C3A55),
    error = Color(0xFFFF6B6B),
)

@Composable
fun EmberTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AppColors, content = content)
}
