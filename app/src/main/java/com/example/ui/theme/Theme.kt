package com.example.ui.theme

import android.os.Build
import com.example.ui.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme =
  darkColorScheme(
    primary = Color(0xFF88DFFF),
    onPrimary = Color(0xFF002F56),
    primaryContainer = Color(0xFF2548AC),
    onPrimaryContainer = Color(0xFFDCEAFF),
    secondary = Color(0xFF63E6D0),
    background = Color(0xFF091326),
    onBackground = Color(0xFFE6F2FF),
    surface = Color(0xFF10203B),
    onSurface = Color(0xFFE6F2FF),
    outline = Color(0xFF8DA8C8)
  )

private val LightColorScheme =
  lightColorScheme(
    primary = SpaceBlue,
    onPrimary = Color.White,
    primaryContainer = SpaceIce,
    onPrimaryContainer = Color(0xFF153B85),
    secondary = Color(0xFF006B9B),
    secondaryContainer = Color(0xFFCCF5FF),
    onSecondaryContainer = SpaceInk,
    tertiary = Color(0xFF493CE1),
    surfaceContainer = SpaceMist,
    surfaceContainerHigh = SpaceIce,
    surfaceContainerLow = SpaceCanvas,
    surfaceVariant = SpaceIce,
    onSurfaceVariant = SpaceSlate,
    background = SpaceCanvas,
    onBackground = SpaceInk,
    surface = SpaceCanvas,
    onSurface = SpaceInk,
    outline = Color(0xFFC6D5EC)
  )

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  // Force our beautifully customized Sleek theme to take precedence
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }

      darkTheme -> DarkColorScheme
      else -> LightColorScheme
    }

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
