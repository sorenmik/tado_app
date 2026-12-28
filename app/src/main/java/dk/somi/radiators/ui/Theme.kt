package dk.somi.radiators.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import java.util.Locale

private val Light = lightColorScheme(
    primary = Color(0xFFB4430F), onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDCCB), onPrimaryContainer = Color(0xFF3A1200),
    secondary = Color(0xFF4F5B62), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDCCB), onSecondaryContainer = Color(0xFF3A1200),
    background = Color(0xFFF4F6F7), onBackground = Color(0xFF1A1D1F),
    surface = Color(0xFFF4F6F7), onSurface = Color(0xFF1A1D1F),
    surfaceVariant = Color(0xFFE2E6E9), onSurfaceVariant = Color(0xFF50585E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEBEFF1), surfaceContainerHigh = Color(0xFFE6EAED),
    surfaceContainerHighest = Color(0xFFDFE4E7),
    outline = Color(0xFF7A838A), outlineVariant = Color(0xFFCBD2D6),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB08A), onPrimary = Color(0xFF4A1A00),
    primaryContainer = Color(0xFF6E2C0C), onPrimaryContainer = Color(0xFFFFDCCB),
    secondary = Color(0xFFB7C3CA), onSecondary = Color(0xFF222B30),
    secondaryContainer = Color(0xFF6E2C0C), onSecondaryContainer = Color(0xFFFFDCCB),
    background = Color(0xFF111416), onBackground = Color(0xFFE3E7E9),
    surface = Color(0xFF111416), onSurface = Color(0xFFE3E7E9),
    surfaceVariant = Color(0xFF2B3135), onSurfaceVariant = Color(0xFFAEB7BD),
    surfaceContainerLowest = Color(0xFF0C0F10), surfaceContainerLow = Color(0xFF1B1F22),
    surfaceContainer = Color(0xFF1B1F22), surfaceContainerHigh = Color(0xFF24292D),
    surfaceContainerHighest = Color(0xFF2E3438),
    outline = Color(0xFF879198), outlineVariant = Color(0xFF3B4247),
)

@Composable
fun RadiatorsTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

private val heatStops = listOf(
    12.0 to Color(0xFF5B8DB8), 17.0 to Color(0xFF6FA3A0), 19.5 to Color(0xFFE0A13C),
    21.5 to Color(0xFFE07A2E), 24.0 to Color(0xFFCC4125),
)

/** Blue when cool, red when hot; the same scale everywhere in the app. Null means off. */
fun heatColor(celsius: Double?): Color {
    if (celsius == null) return Color(0xFF8A949B)
    if (celsius <= heatStops.first().first) return heatStops.first().second
    val (low, high) = heatStops.zipWithNext().firstOrNull { celsius <= it.second.first } ?: return heatStops.last().second
    return lerp(low.second, high.second, ((celsius - low.first) / (high.first - low.first)).toFloat())
}

fun degrees(celsius: Double?) = if (celsius == null) "Off" else String.format(Locale.getDefault(), "%.1f°", celsius)
