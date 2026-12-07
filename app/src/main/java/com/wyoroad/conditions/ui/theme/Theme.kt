package com.wyoroad.conditions.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val WyoRoadDarkColorScheme = darkColorScheme(
    primary = InterstateBlueLight,
    onPrimary = AsphaltDeep,
    primaryContainer = InterstateBlue,
    onPrimaryContainer = TextPrimaryDark,
    secondary = StatusCautionAmber,
    onSecondary = AsphaltDeep,
    secondaryContainer = StatusCautionContainer,
    onSecondaryContainer = StatusCautionAmber,
    tertiary = StatusDryGreen,
    onTertiary = AsphaltDeep,
    tertiaryContainer = StatusDryContainer,
    onTertiaryContainer = StatusDryGreen,
    error = StatusDangerRed,
    onError = TextPrimaryDark,
    errorContainer = StatusDangerContainer,
    onErrorContainer = StatusDangerRed,
    background = AsphaltDeep,
    onBackground = TextPrimaryDark,
    surface = AsphaltSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = AsphaltElevated,
    onSurfaceVariant = TextSecondaryDark,
    outline = AsphaltBorder,
    outlineVariant = AsphaltBorder
)

private val WyoRoadLightColorScheme = lightColorScheme(
    primary = InterstateBlue,
    onPrimary = PaperSurface,
    primaryContainer = InterstateBlueLight.copy(alpha = 0.2f),
    onPrimaryContainer = InterstateBlue,
    secondary = StatusCautionAmber,
    onSecondary = TextPrimaryLight,
    error = StatusDangerRed,
    onError = PaperSurface,
    background = CloudLight,
    onBackground = TextPrimaryLight,
    surface = PaperSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = PaperElevated,
    onSurfaceVariant = TextSecondaryLight
)

val WyoRoadShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
fun WyoRoadTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) WyoRoadDarkColorScheme else WyoRoadLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = WyoRoadTypography,
        shapes = WyoRoadShapes,
        content = content
    )
}
