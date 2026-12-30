package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Core Brand Palette — Obsidian Sapphire + Crystalline Cyan + Champagne Gold
val VaultIndigo = Color(0xFF4F46E5)
val VaultIndigoLight = Color(0xFF6E77FF)
val VaultIndigoSoft = Color(0xFFE0E7FF)
val VaultCyan = Color(0xFF06B6D4)
val VaultCyanLight = Color(0xFF22D3EE)
val VaultCyanSoft = Color(0xFFCFFAFE)
val VaultGold = Color(0xFFE5C17B)
val VaultGoldSoft = Color(0x33E5C17B)

// Surfaces & Neutrals
val VaultDarkBg = Color(0xFF050814)
val VaultDarkSurface = Color(0xFF0C1224)
val VaultDarkSurfaceElevated = Color(0xFF141D35)
val VaultDarkText = Color(0xFFF3F6FC)
val VaultDarkTextMuted = Color(0xFF94A3B8)

val VaultLightBg = Color(0xFFF5F7FC)
val VaultLightSurface = Color(0xFFFFFFFF)
val VaultLightSurfaceElevated = Color(0xFFECF0FA)
val VaultLightText = Color(0xFF0B1120)
val VaultLightTextMuted = Color(0xFF64748B)

// Semantic File Type Accents
val TypePhotoColor = Color(0xFFF43F5E)      // Rose
val TypeVideoColor = Color(0xFF8B5CF6)      // Violet
val TypeDocumentColor = Color(0xFF5B6CF9)   // Sapphire
val TypeAudioColor = Color(0xFF06B6D4)      // Cyan
val TypeFolderColor = Color(0xFFE5B567)     // Champagne Gold
val TypeArchiveColor = Color(0xFF10B981)    // Emerald

// Status Colors
val VaultSuccess = Color(0xFF10B981)
val VaultWarning = Color(0xFFF59E0B)
val VaultDanger = Color(0xFFEF4444)

@Immutable
data class SkyVaultExtendedColors(
    val glassSurface: Color,
    val glassSurfaceStrong: Color,
    val glassBorder: Color,
    val glassHighlight: Color,
    val shadowTint: Color,
    val mutedText: Color,
    val subtleDivider: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
    val photoAccent: Color,
    val videoAccent: Color,
    val documentAccent: Color,
    val audioAccent: Color,
    val folderAccent: Color,
    val archiveAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    val isDark: Boolean
)

val DarkExtendedColors = SkyVaultExtendedColors(
    glassSurface = Color(0xC70E162B),
    glassSurfaceStrong = Color(0xEC131D38),
    glassBorder = Color(0x26FFFFFF),
    glassHighlight = Color(0x1CFFFFFF),
    shadowTint = Color(0x88000000),
    mutedText = VaultDarkTextMuted,
    subtleDivider = Color(0x1AFFFFFF),
    shimmerBase = Color(0xFF131C33),
    shimmerHighlight = Color(0xFF233056),
    photoAccent = Color(0xFFFB7185),
    videoAccent = Color(0xFFA78BFA),
    documentAccent = Color(0xFF818CF8),
    audioAccent = Color(0xFF22D3EE),
    folderAccent = VaultGold,
    archiveAccent = Color(0xFF34D399),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFF87171),
    isDark = true
)

val LightExtendedColors = SkyVaultExtendedColors(
    glassSurface = Color(0xE8FFFFFF),
    glassSurfaceStrong = Color(0xFAFFFFFF),
    glassBorder = Color(0xDCE2E8F5),
    glassHighlight = Color(0xFFFFFFFF),
    shadowTint = Color(0x1F4F46E5),
    mutedText = VaultLightTextMuted,
    subtleDivider = Color(0xFFE2E8F0),
    shimmerBase = Color(0xFFE8ECF7),
    shimmerHighlight = Color(0xFFF5F7FD),
    photoAccent = TypePhotoColor,
    videoAccent = TypeVideoColor,
    documentAccent = TypeDocumentColor,
    audioAccent = TypeAudioColor,
    folderAccent = TypeFolderColor,
    archiveAccent = TypeArchiveColor,
    success = VaultSuccess,
    warning = VaultWarning,
    danger = VaultDanger,
    isDark = false
)
