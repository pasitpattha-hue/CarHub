package com.carhub.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

// CarHub Dark Cockpit (Tesla Dark Neumorphism + Sentry Matte Obsidian) & High-Contrast Daylight Anti-Glare
val EmeraldPrimaryLight = Color(0xFF15803D)
val EmeraldPrimaryDark = Color(0xFF22C55E)
val TealSecondaryLight = Color(0xFF0284C7)
val TealSecondaryDark = Color(0xFF38BDF8)
val AmberWarning = Color(0xFFF59E0B)
val RoseAlert = Color(0xFFEF4444)

private val DarkColors = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = Color(0xFF051B0E),
    primaryContainer = Color(0xFF0F2E1D),
    onPrimaryContainer = Color(0xFFDCFCE7),
    secondary = TealSecondaryDark,
    onSecondary = Color(0xFF061A26),
    secondaryContainer = Color(0xFF102A3F),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFF59E0B),
    tertiaryContainer = Color(0xFF3B2306),
    onTertiaryContainer = Color(0xFFFEF3C7),
    background = Color(0xFF0B0E14),
    surface = Color(0xFF131822),
    surfaceVariant = Color(0xFF1B2230),
    onBackground = Color(0xFFF3F5F9),
    onSurface = Color(0xFFF3F5F9),
    onSurfaceVariant = Color(0xFFA2ABC0),
    outline = Color(0xFF2D3748),
    error = Color(0xFFEF4444),
    errorContainer = Color(0xFF450A14),
    onErrorContainer = Color(0xFFFFE4E6),
)

private val LightColors = lightColorScheme(
    primary = EmeraldPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF14532D),
    secondary = TealSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFFD97706),
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = Color(0xFFEEF2F6),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFE2E8F0),
    onBackground = Color(0xFF0F172A),
    onSurface = Color(0xFF0F172A),
    onSurfaceVariant = Color(0xFF334155),
    outline = Color(0xFF94A3B8),
    error = RoseAlert,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun CarHubTheme(
    themeMode: String = "system",
    preferDarkForCar: Boolean = false,
    isAutomotiveScreen: Boolean = false,
    darkTheme: Boolean = when (themeMode) {
        "dark" -> true
        "light" -> false
        // In-Car Head Unit / Android Auto follows vehicle headlight ILL day/night state (isSystemInDarkTheme());
        // Mobile Phone defaults to Dark Cockpit theme ("โทนดำ Design ที่ส่งไป").
        else -> if (isAutomotiveScreen) isSystemInDarkTheme() else if (preferDarkForCar) true else true
    },
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
