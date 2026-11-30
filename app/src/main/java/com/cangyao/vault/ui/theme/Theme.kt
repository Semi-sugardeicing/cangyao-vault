package com.cangyao.vault.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val Light = lightColorScheme(
    primary = Primary,
    onPrimary = OnPrimary,
    secondary = Accent,
    onSecondary = Color.White,
    background = Bg,
    onBackground = TextMain,
    surface = Surface,
    onSurface = TextMain,
    surfaceVariant = Surface,
    onSurfaceVariant = Muted,
    outline = Line,
    outlineVariant = GlassLine,
    error = Danger,
    onError = Color.White,
)

@Composable
fun CangyaoTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val w = (view.context as Activity).window
            w.statusBarColor = android.graphics.Color.TRANSPARENT
            w.navigationBarColor = android.graphics.Color.TRANSPARENT
            WindowCompat.getInsetsController(w, view).isAppearanceLightStatusBars = true
            WindowCompat.getInsetsController(w, view).isAppearanceLightNavigationBars = true
        }
    }
    MaterialTheme(colorScheme = Light, typography = AppTypography, content = content)
}
