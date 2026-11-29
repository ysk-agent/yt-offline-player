package dev.moriya.ytplayer.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Deliberate app palette. Until v0.1.1 the app used a bare MaterialTheme
 * (light scheme) over the dark android:Theme.Material window background,
 * which produced the washed-out grey-on-dark look. The schemes below are
 * complete and paired with a root Surface that actually paints the
 * background, so text/surface contrast is coherent in both modes.
 */
val AppDarkColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF0B2A5B),
    primaryContainer = Color(0xFF1D3A5F),
    onPrimaryContainer = Color(0xFFD3E3FD),
    background = Color(0xFF101214),
    onBackground = Color(0xFFE8EAED),
    surface = Color(0xFF101214),
    onSurface = Color(0xFFE8EAED),
    surfaceVariant = Color(0xFF232628),
    onSurfaceVariant = Color(0xFFACB2B6),
    outline = Color(0xFF5F6368),
)

val AppLightColors = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color.White,
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFFAFAFA),
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE8EAED),
    onSurfaceVariant = Color(0xFF5F6368),
    outline = Color(0xFFBDC1C6),
)
