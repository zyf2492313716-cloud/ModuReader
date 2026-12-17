package com.modu.reader.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily

val Paper = Color(0xFFF3EFE6)
val PaperLight = Color(0xFFFBF9F4)
val PaperDim = Color(0xFFE7E1D3)
val Ink = Color(0xFF201E1A)
val InkSoft = Color(0xFF6C6558)
val InkFaint = Color(0xFF9C9483)
val Hairline = Color(0xFFDCD4C3)
val Vermilion = Color(0xFFB23A2A)
val ReaderBg = Color(0xFF121110)

val Serif = FontFamily.Serif

private val Scheme = lightColorScheme(
    primary = Ink,
    onPrimary = PaperLight,
    secondary = Vermilion,
    onSecondary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = PaperLight,
    onSurface = Ink,
    surfaceVariant = PaperDim,
    onSurfaceVariant = InkSoft,
    outline = Hairline,
    outlineVariant = Hairline,
)

@Composable
fun ModuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Scheme,
        typography = Typography(),
        content = content,
    )
}