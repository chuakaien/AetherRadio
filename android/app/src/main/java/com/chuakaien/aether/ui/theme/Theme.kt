package com.chuakaien.aether.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AetherColors {
    val Bg = Color(0xFF0B0C0F)
    val Elevated = Color(0xFF13151A)
    val Card = Color(0xFF17191F)
    val CardHover = Color(0xFF1F222A)
    val ActiveCard = Color(0xFF15222C)
    val Border = Color(0x14FFFFFF)
    val BorderStrong = Color(0x26FFFFFF)
    val Accent = Color(0xFF38BDF8)
    val AccentHover = Color(0xFF7DD3FC)
    val AccentSoft = Color(0x2438BDF8)
    val AccentText = Color(0xFF7DD3FC)
    val Text = Color(0xFFF8FAFC)
    val Muted = Color(0xFF94A3B8)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
    val WarningBg = Color(0x24FBBF24)
    val Danger = Color(0xFFF87171)
    val CoralBg = Color(0x26F87171)
    val CoralText = Color(0xFFFCA5A5)
    val QualityHdBg = Color(0x24FACC15)
    val QualityHdText = Color(0xFFFDE047)
    val QualityHighBg = Color(0x2434D399)
    val QualityHighText = Color(0xFF6EE7B7)
    val QualityStdBg = Color(0x2438BDF8)
    val QualityStdText = Color(0xFF7DD3FC)
    val QualityLowBg = Color(0x14FFFFFF)
    val QualityLowText = Color(0xFF94A3B8)
}

private val AetherDarkColorScheme = darkColorScheme(
    primary = AetherColors.Accent,
    onPrimary = AetherColors.Bg,
    primaryContainer = AetherColors.AccentSoft,
    onPrimaryContainer = AetherColors.AccentText,
    secondary = AetherColors.AccentHover,
    onSecondary = AetherColors.Bg,
    background = AetherColors.Bg,
    onBackground = AetherColors.Text,
    surface = AetherColors.Elevated,
    onSurface = AetherColors.Text,
    surfaceVariant = AetherColors.Card,
    onSurfaceVariant = AetherColors.Muted,
    outline = AetherColors.Border,
    error = AetherColors.Danger,
    onError = AetherColors.Bg,
)

@Composable
fun AetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AetherDarkColorScheme,
        content = content,
    )
}
