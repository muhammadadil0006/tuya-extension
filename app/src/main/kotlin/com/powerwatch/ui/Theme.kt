package com.powerwatch.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF0E7C66)
val BrandSoft = Color(0xFFD5EFE8)
val Warn = Color(0xFFB45309)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = BrandSoft,
    onPrimaryContainer = Color(0xFF00201A),
    background = Color(0xFFF5F8F7),
    surface = Color.White,
    surfaceVariant = Color(0xFFE8EFED),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF58D6BB),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF005142),
    onPrimaryContainer = Color(0xFFB4F0E0),
    background = Color(0xFF0E1513),
    surface = Color(0xFF16201E),
    surfaceVariant = Color(0xFF243230),
)

@Composable
fun PowerWatchTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
