package com.bookvoice.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val WarmColorScheme = lightColorScheme(
    primary = Color(0xFF8C4A27),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDCC8),
    onPrimaryContainer = Color(0xFF331200),
    secondary = Color(0xFF5D5F42),
    background = Color(0xFFFAF6F0),
    surface = Color(0xFFFFFCF7),
    surfaceVariant = Color(0xFFF0E8DC),
    onBackground = Color(0xFF211A16),
    onSurface = Color(0xFF211A16),
    onSurfaceVariant = Color(0xFF53443C)
)

@Composable
fun BookVoiceTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = WarmColorScheme,
        content = content
    )
}
