package com.fluentflow.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// FluentFlow Signature Brand Palette — bold electric cobalt (#1B6EF3) + vivid cyan (#00B4D8)
private val BrandLightPalette = lightColorScheme(
    primary = Color(0xFF1B6EF3),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6E6FF),
    onPrimaryContainer = Color(0xFF002159),
    secondary = Color(0xFF0096C7),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFF2FC),
    onSecondaryContainer = Color(0xFF002A3A),
    tertiary = Color(0xFF00B4D8),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF3F7FF),
    onBackground = Color(0xFF0B1221),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0B1221),
    surfaceVariant = Color(0xFFE3ECFA),
    onSurfaceVariant = Color(0xFF42526B),
    outlineVariant = Color(0xFFCAD8EE),
    error = Color(0xFFE11D48),
    onError = Color(0xFFFFFFFF)
)

private val BrandDarkPalette = darkColorScheme(
    primary = Color(0xFF4F93FF),
    onPrimary = Color(0xFF001C47),
    primaryContainer = Color(0xFF0F2D63),
    onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFF22D3EE),
    onSecondary = Color(0xFF002A35),
    secondaryContainer = Color(0xFF0A3949),
    onSecondaryContainer = Color(0xFFCFF6FF),
    tertiary = Color(0xFF00B4D8),
    onTertiary = Color(0xFF001F29),
    background = Color(0xFF070B14),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0F172A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF17233B),
    onSurfaceVariant = Color(0xFF9FB0C9),
    outlineVariant = Color(0xFF243452),
    error = Color(0xFFFB7185),
    onError = Color(0xFF4C0519)
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 23.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun FluentFlowTheme(
    themeMode: String = "brand", // "brand" | "material_you" | "dark" | "light"
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val scheme = when (themeMode) {
        "material_you" -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) BrandDarkPalette else BrandLightPalette
            }
        }
        "dark" -> BrandDarkPalette
        "light" -> BrandLightPalette
        else -> if (systemDark) BrandDarkPalette else BrandLightPalette
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = AppTypography,
        content = content
    )
}
