package com.plantaoalerta.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object PlantaoColors {
    val PureBlack = Color(0xFF000000)
    val BackgroundDark = Color(0xFF0A0A0C)
    val SurfaceCard = Color(0xFF141418)
    val SurfaceElevated = Color(0xFF1D1D24)
    val BorderSubtle = Color(0xFF2B2B36)

    val PurpleAccent = Color(0xFF8B5CF6)
    val PurpleDeep = Color(0xFF6D28D9)
    val YellowBorder = Color(0xFFFACC15)
    val GreenBorder = Color(0xFF22C55E)
    val RedBorder = Color(0xFFEF4444)
    val LightBlueBorder = Color(0xFF38BDF8)
    val PurpleBorder = Color(0xFFA855F7)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB8BCC8)
    val TextMuted = Color(0xFF7B8090)
}

private val PlantaoDarkColorScheme = darkColorScheme(
    primary = PlantaoColors.PurpleAccent,
    onPrimary = Color.White,
    secondary = PlantaoColors.LightBlueBorder,
    onSecondary = Color.Black,
    tertiary = PlantaoColors.GreenBorder,
    background = PlantaoColors.BackgroundDark,
    onBackground = PlantaoColors.TextPrimary,
    surface = PlantaoColors.SurfaceCard,
    onSurface = PlantaoColors.TextPrimary,
    surfaceVariant = PlantaoColors.SurfaceElevated,
    onSurfaceVariant = PlantaoColors.TextSecondary,
    error = PlantaoColors.RedBorder,
    onError = Color.White,
    outline = PlantaoColors.BorderSubtle
)

@Composable
fun PlantaoAlertaTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PlantaoDarkColorScheme,
        content = content
    )
}
