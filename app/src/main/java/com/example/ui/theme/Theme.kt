package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

enum class AppThemeMode(val displayName: String, val description: String) {
  CLASSIC_BLACK(
    displayName = "Classic Black",
    description = "Pure AMOLED black background with white text and dark separators",
  ),
  WHITE(
    displayName = "White",
    description = "Pure white background with black text and light grey separators",
  ),
}

@Immutable
data class DocsExtendedColors(
  val isDark: Boolean,
  val background: Color,
  val primaryText: Color,
  val secondaryText: Color,
  val separator: Color,
  val surfaceCard: Color,
  val surfaceElevated: Color,
  val border: Color,
  val accent: Color,
  val folderIcon: Color,
  val tabIndicator: Color,
  val viewerCanvas: Color,
)

private val ClassicBlackExtended =
  DocsExtendedColors(
    isDark = true,
    background = AmoledBlack,
    primaryText = ClassicPrimaryText,
    secondaryText = ClassicSecondaryText,
    separator = ClassicSeparator,
    surfaceCard = ClassicSurface,
    surfaceElevated = ClassicSurfaceHigh,
    border = ClassicBorder,
    accent = ClassicAccentBlue,
    folderIcon = FolderSkyBlue,
    tabIndicator = ClassicPrimaryText,
    viewerCanvas = ClassicViewerCanvas,
  )

private val WhiteExtended =
  DocsExtendedColors(
    isDark = false,
    background = PureWhite,
    primaryText = WhitePrimaryText,
    secondaryText = WhiteSecondaryText,
    separator = WhiteSeparator,
    surfaceCard = WhiteSurfaceLow,
    surfaceElevated = WhiteSurface,
    border = WhiteBorder,
    accent = WhiteAccentBlue,
    folderIcon = FolderSkyBlue,
    tabIndicator = WhitePrimaryText,
    viewerCanvas = WhiteViewerCanvas,
  )

val LocalDocsColors = staticCompositionLocalOf { ClassicBlackExtended }

private val ClassicBlackColorScheme =
  darkColorScheme(
    primary = ClassicAccentBlue,
    onPrimary = Color(0xFF001C38),
    primaryContainer = Color(0xFF0F2942),
    onPrimaryContainer = ClassicPrimaryText,
    secondary = ClassicSecondaryText,
    onSecondary = AmoledBlack,
    background = AmoledBlack,
    onBackground = ClassicPrimaryText,
    surface = AmoledBlack,
    onSurface = ClassicPrimaryText,
    surfaceVariant = ClassicSurface,
    onSurfaceVariant = ClassicSecondaryText,
    surfaceContainer = ClassicSurfaceLow,
    surfaceContainerLow = AmoledBlack,
    surfaceContainerHigh = ClassicSurfaceHigh,
    surfaceContainerHighest = ClassicSurfaceHigh,
    outline = ClassicBorder,
    outlineVariant = ClassicSeparator,
    error = Color(0xFFFF6B6B),
    onError = AmoledBlack,
  )

private val WhiteColorScheme =
  lightColorScheme(
    primary = WhiteAccentBlue,
    onPrimary = PureWhite,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF001B3E),
    secondary = WhiteSecondaryText,
    onSecondary = PureWhite,
    background = PureWhite,
    onBackground = WhitePrimaryText,
    surface = PureWhite,
    onSurface = WhitePrimaryText,
    surfaceVariant = WhiteSurface,
    onSurfaceVariant = WhiteSecondaryText,
    surfaceContainer = WhiteSurfaceLow,
    surfaceContainerLow = PureWhite,
    surfaceContainerHigh = WhiteSurfaceHigh,
    surfaceContainerHighest = WhiteSurfaceHigh,
    outline = WhiteBorder,
    outlineVariant = WhiteSeparator,
    error = Color(0xFFD32F2F),
    onError = PureWhite,
  )

@Composable
fun DocsViewTheme(
  themeMode: AppThemeMode = AppThemeMode.CLASSIC_BLACK,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when (themeMode) {
      AppThemeMode.CLASSIC_BLACK -> ClassicBlackColorScheme
      AppThemeMode.WHITE -> WhiteColorScheme
    }
  val extendedColors =
    when (themeMode) {
      AppThemeMode.CLASSIC_BLACK -> ClassicBlackExtended
      AppThemeMode.WHITE -> WhiteExtended
    }

  CompositionLocalProvider(LocalDocsColors provides extendedColors) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = Typography,
      content = content,
    )
  }
}
