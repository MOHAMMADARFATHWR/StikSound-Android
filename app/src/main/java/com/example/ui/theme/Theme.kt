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

private val DarkStudioColorScheme = darkColorScheme(
    primary = StikEmerald,
    onPrimary = Color(0xFF042210),
    primaryContainer = StikEmeraldContainer,
    onPrimaryContainer = StikEmeraldBright,
    secondary = WaveAmber,
    onSecondary = Color(0xFF281800),
    secondaryContainer = WaveAmberContainer,
    onSecondaryContainer = Color(0xFFFFDBA3),
    tertiary = SignalCyan,
    onTertiary = Color(0xFF002022),
    tertiaryContainer = SignalCyanContainer,
    onTertiaryContainer = Color(0xFFA7F5F8),
    background = StudioObsidian,
    onBackground = InkLight,
    surface = StudioRack,
    onSurface = InkLight,
    surfaceVariant = StudioPanel,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioRack,
    surfaceContainer = StudioPanel,
    surfaceContainerHigh = StudioPanelHigh,
    outline = StudioOutline,
    outlineVariant = StudioOutlineSubtle,
    error = AlertCoral,
    onError = Color(0xFF2D0606),
    errorContainer = AlertCoralContainer,
    onErrorContainer = Color(0xFFFFC2C2)
)

private val LightStudioColorScheme = lightColorScheme(
    primary = EmeraldLightPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldLightContainer,
    onPrimaryContainer = Color(0xFF05381A),
    secondary = AmberLightSecondary,
    onSecondary = Color.White,
    secondaryContainer = AmberLightContainer,
    onSecondaryContainer = Color(0xFF3E2200),
    tertiary = Color(0xFF006970),
    onTertiary = Color.White,
    background = PaperCanvas,
    onBackground = InkDark,
    surface = PaperCard,
    onSurface = InkDark,
    surfaceVariant = PaperPanel,
    onSurfaceVariant = InkDarkMuted,
    outline = PaperOutline,
    outlineVariant = Color(0xFFDCE4E7),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

val StikSoundShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun StikSoundTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkStudioColorScheme else LightStudioColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = StikSoundTypography,
        shapes = StikSoundShapes,
        content = content
    )
}
