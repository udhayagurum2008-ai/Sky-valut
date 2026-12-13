package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

private val SkyVaultDarkColorScheme = darkColorScheme(
    primary = VaultIndigoLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF23256B),
    onPrimaryContainer = VaultIndigoSoft,
    secondary = VaultCyanLight,
    onSecondary = VaultDarkBg,
    secondaryContainer = Color(0xFF0A3848),
    onSecondaryContainer = VaultCyanSoft,
    tertiary = TypeVideoColor,
    onTertiary = Color.White,
    background = VaultDarkBg,
    onBackground = VaultDarkText,
    surface = VaultDarkSurface,
    onSurface = VaultDarkText,
    surfaceVariant = VaultDarkSurfaceElevated,
    onSurfaceVariant = VaultDarkTextMuted,
    outline = Color(0x33FFFFFF),
    outlineVariant = Color(0x1AFFFFFF),
    error = Color(0xFFF87171),
    onError = VaultDarkBg
)

private val SkyVaultLightColorScheme = lightColorScheme(
    primary = VaultIndigo,
    onPrimary = Color.White,
    primaryContainer = VaultIndigoSoft,
    onPrimaryContainer = Color(0xFF1E1B4B),
    secondary = VaultCyan,
    onSecondary = Color.White,
    secondaryContainer = VaultCyanSoft,
    onSecondaryContainer = Color(0xFF083344),
    tertiary = TypeVideoColor,
    onTertiary = Color.White,
    background = VaultLightBg,
    onBackground = VaultLightText,
    surface = VaultLightSurface,
    onSurface = VaultLightText,
    surfaceVariant = VaultLightSurfaceElevated,
    onSurfaceVariant = VaultLightTextMuted,
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = VaultDanger,
    onError = Color.White
)

val SkyVaultShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

val LocalSkyVaultColors = staticCompositionLocalOf { DarkExtendedColors }
val LocalReduceMotion = staticCompositionLocalOf { false }

object SkyVaultTheme {
    val colors: SkyVaultExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSkyVaultColors.current

    val reduceMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReduceMotion.current
}

@Composable
fun SkyVaultTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }

    val colorScheme = if (useDark) SkyVaultDarkColorScheme else SkyVaultLightColorScheme
    val extendedColors = if (useDark) DarkExtendedColors else LightExtendedColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !useDark
                    isAppearanceLightNavigationBars = !useDark
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalSkyVaultColors provides extendedColors,
        LocalReduceMotion provides reduceMotion
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SkyVaultTypography,
            shapes = SkyVaultShapes,
            content = content
        )
    }
}
