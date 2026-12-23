package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import java.io.File

private val spaceFont = runCatching {
    val regular = File("/system/fonts/Roboto-Regular.ttf")
    if (regular.canRead()) FontFamily(Font(regular)) else FontFamily.SansSerif
}.getOrDefault(FontFamily.SansSerif)

private val base = Typography()
val Typography = Typography(
    bodySmall = base.bodySmall.copy(fontFamily = spaceFont),
    bodyMedium = base.bodyMedium.copy(fontFamily = spaceFont),
    bodyLarge = base.bodyLarge.copy(fontFamily = spaceFont),
    titleSmall = base.titleSmall.copy(fontFamily = spaceFont),
    titleMedium = base.titleMedium.copy(fontFamily = spaceFont),
    titleLarge = base.titleLarge.copy(fontFamily = spaceFont),
    headlineSmall = base.headlineSmall.copy(fontFamily = spaceFont),
    headlineMedium = base.headlineMedium.copy(fontFamily = spaceFont),
    headlineLarge = base.headlineLarge.copy(fontFamily = spaceFont),
    labelSmall = base.labelSmall.copy(fontFamily = spaceFont),
    labelMedium = base.labelMedium.copy(fontFamily = spaceFont),
    labelLarge = base.labelLarge.copy(fontFamily = spaceFont),
    displaySmall = base.displaySmall.copy(fontFamily = spaceFont),
    displayMedium = base.displayMedium.copy(fontFamily = spaceFont),
    displayLarge = base.displayLarge.copy(fontFamily = spaceFont),
)
