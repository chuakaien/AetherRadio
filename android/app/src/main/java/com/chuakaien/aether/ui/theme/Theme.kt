package com.chuakaien.aether.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AetherColors {
    val Bg = Color(0xFF121212)
    val Elevated = Color(0xFF1C1C1E)
    val Card = Color(0xFF1E1E20)
    val CardHover = Color(0xFF28282B)
    val ActiveCard = Color(0xFF2A171B)
    val Border = Color(0x1EFFFFFF)
    val BorderStrong = Color(0x33FFFFFF)
    val Accent = Color(0xFFFA233B)
    val AccentHover = Color(0xFFFF374C)
    val AccentSoft = Color(0x2BFA233B)
    val AccentText = Color(0xFFFF6978)
    val Text = Color(0xFFF5F5F7)
    val Muted = Color(0xFFA1A1A6)
    val Success = Color(0xFF30D158)
    val Warning = Color(0xFFFFB340)
    val WarningBg = Color(0x26FFB340)
    val Danger = Color(0xFFFF453A)
    val QualityHdBg = Color(0x26FFD60A)
    val QualityHdText = Color(0xFFFFD60A)
    val QualityHighBg = Color(0x2630D158)
    val QualityHighText = Color(0xFF6EE78F)
    val QualityStdBg = Color(0x2464D2FF)
    val QualityStdText = Color(0xFF7CD8FF)
    val QualityLowBg = Color(0x14FFFFFF)
    val QualityLowText = Color(0xFFA1A1A6)
}

private val AetherDarkColorScheme = darkColorScheme(
    primary = AetherColors.Accent,
    onPrimary = Color.White,
    primaryContainer = AetherColors.AccentSoft,
    onPrimaryContainer = AetherColors.AccentText,
    secondary = AetherColors.AccentHover,
    onSecondary = Color.White,
    background = AetherColors.Bg,
    onBackground = AetherColors.Text,
    surface = AetherColors.Elevated,
    onSurface = AetherColors.Text,
    surfaceVariant = AetherColors.Card,
    onSurfaceVariant = AetherColors.Muted,
    outline = AetherColors.Border,
    error = AetherColors.Danger,
    onError = Color.White,
)

@Composable
fun AetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AetherDarkColorScheme,
        content = content,
    )
}
