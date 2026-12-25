package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val StudioDarkColorScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = PureWhite,
    primaryContainer = StudioBlueContainer,
    onPrimaryContainer = StudioCyan,
    secondary = StudioCyan,
    onSecondary = MidnightNavy,
    secondaryContainer = StudioCyanContainer,
    onSecondaryContainer = StudioCyan,
    tertiary = RecordRed,
    onTertiary = PureWhite,
    tertiaryContainer = RecordRedDim,
    onTertiaryContainer = Color(0xFFFFB4BC),
    background = MidnightNavy,
    onBackground = PureWhite,
    surface = DeepBlue,
    onSurface = PureWhite,
    surfaceVariant = SlateBlue,
    onSurfaceVariant = SoftGray,
    surfaceContainerLowest = AbyssNavy,
    surfaceContainerLow = Color(0xFF0C1B30),
    surfaceContainer = DeepBlue,
    surfaceContainerHigh = SlateBlue,
    surfaceContainerHighest = ElevatedBlue,
    outline = HairlineDark,
    outlineVariant = Color(0xFF1A314D),
    error = RecordRed,
    onError = PureWhite
)

private val StudioLightColorScheme = lightColorScheme(
    primary = LightElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6FF),
    onPrimaryContainer = Color(0xFF0A2A5E),
    secondary = LightCyanAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEFF9),
    onSecondaryContainer = Color(0xFF063747),
    tertiary = Color(0xFFD92D42),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDADF),
    onTertiaryContainer = Color(0xFF5A0B17),
    background = LightCanvas,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = Color(0xFFF7FAFF),
    surfaceContainer = LightSurfaceVariant,
    surfaceContainerHigh = Color(0xFFDCE6F4),
    surfaceContainerHighest = Color(0xFFD0DDEF),
    outline = LightOutline,
    outlineVariant = Color(0xFFDDE6F2),
    error = Color(0xFFD92D42),
    onError = Color.White
)

val StudioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun StudioRecordTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StudioDarkColorScheme else StudioLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
