package app.ioumarker.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

val Brass = Color(0xFFD3A95B)
val SealRed = Color(0xFFB23A3F)
val WitnessGreen = Color(0xFF3E6B5C)

private val Light = lightColorScheme(
    primary = Color(0xFF8E2A30), onPrimary = Color.White,
    primaryContainer = Color(0xFFF3DAD9), onPrimaryContainer = Color(0xFF43090D),
    secondary = Color(0xFF7A5A1C), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF1E3C6), onSecondaryContainer = Color(0xFF2C1E02),
    background = Color(0xFFF7F6F4), onBackground = Color(0xFF1C1A1B),
    surface = Color(0xFFF7F6F4), onSurface = Color(0xFF1C1A1B),
    surfaceVariant = Color(0xFFE9E6E2), onSurfaceVariant = Color(0xFF575053),
    surfaceContainer = Color(0xFFEFEDEA), surfaceContainerHigh = Color(0xFFE9E6E2), surfaceContainerHighest = Color(0xFFE3E0DB),
    surfaceContainerLow = Color.White, outline = Color(0xFF8A8285), outlineVariant = Color(0xFFD5D0CC),
)
private val Dark = darkColorScheme(
    primary = Brass, onPrimary = Color(0xFF2C1E02),
    primaryContainer = Color(0xFF5A2226), onPrimaryContainer = Color(0xFFFFDAD9),
    secondary = Color(0xFFE59A9C), onSecondary = Color(0xFF43090D),
    secondaryContainer = Color(0xFF453617), onSecondaryContainer = Color(0xFFF1E3C6),
    background = Color(0xFF141213), onBackground = Color(0xFFEBE6E4),
    surface = Color(0xFF141213), onSurface = Color(0xFFEBE6E4),
    surfaceVariant = Color(0xFF343032), onSurfaceVariant = Color(0xFFBDB4B6),
    surfaceContainer = Color(0xFF1F1C1D), surfaceContainerHigh = Color(0xFF2A2628), surfaceContainerHighest = Color(0xFF343032),
    surfaceContainerLow = Color(0xFF1C191A), outline = Color(0xFF8A8285), outlineVariant = Color(0xFF3F3A3C),
)

private val Type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
