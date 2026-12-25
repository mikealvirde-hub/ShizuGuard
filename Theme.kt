package com.mike.shizuguard

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF090612)
val CardDark = Color(0xFF140F24)
val CardBorder = Color(0xFF2B214A)
val AccentPurple = Color(0xFF9B6BFF)
val AccentViolet = Color(0xFFC084FC)
val AccentCyan = Color(0xFF22D3EE)
val AccentGreen = Color(0xFF34D399)
val AccentAmber = Color(0xFFFBBF24)
val TextPrimary = Color(0xFFF3EEFF)
val TextMuted = Color(0xFF9A8FB8)

private val ShizuDarkScheme = darkColorScheme(
    primary = AccentPurple,
    secondary = AccentCyan,
    tertiary = AccentViolet,
    background = BgDark,
    surface = CardDark,
    onPrimary = Color.White,
    onSecondary = BgDark,
    onBackground = TextPrimary,
    onSurface = TextPrimary
)

@Composable
fun ShizuGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ShizuDarkScheme,
        content = content
    )
}
