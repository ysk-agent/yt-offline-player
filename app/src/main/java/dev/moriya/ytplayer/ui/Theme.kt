package dev.moriya.ytplayer.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * House palette shared with yt-client and yt-dl-test: both use
 * Theme.Material3.Dark with window background #0B0B10, and yt-client's
 * Ui.kt fixes BG #0B0B10 / SURFACE #17171F / TEXT #F5F5F7 /
 * MUTED #B9B9C4. This app is dark-only with the same values, on top of
 * the Material 3 dark baseline for the remaining roles.
 */
val AppColors = darkColorScheme(
    background = Color(0xFF0B0B10),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF0B0B10),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF17171F),
    surfaceContainer = Color(0xFF17171F),
    surfaceContainerHigh = Color(0xFF1E1E28),
    onSurfaceVariant = Color(0xFFB9B9C4),
)
