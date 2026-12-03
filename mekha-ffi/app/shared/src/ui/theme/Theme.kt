// From the design system (design/claude-design/Mekha/compose.md, generated there from tokens.json).
package com.mekha.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

val MekhaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),  // radius-sm
    small      = RoundedCornerShape(8.dp),  // radius-sm
    medium     = RoundedCornerShape(12.dp), // radius-md
    large      = RoundedCornerShape(16.dp), // radius-lg
    extraLarge = RoundedCornerShape(16.dp), // radius-lg
)

object MekhaDimens {
    val space1 = 4.dp; val space2 = 8.dp; val space3 = 12.dp; val space4 = 16.dp; val space5 = 20.dp
    val space6 = 24.dp; val space8 = 32.dp; val space10 = 40.dp; val space12 = 48.dp; val space16 = 64.dp
    val touchMin = 56.dp; val touchMobile = 48.dp; val keyH = 88.dp; val payH = 80.dp
    val railW = 104.dp; val topbarH = 72.dp; val cartW = 440.dp
}

@Composable
fun MekhaTheme(dark: Boolean = true /* dark is the default; pass isSystemInDarkTheme() to follow the OS */, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalMekhaColors provides if (dark) MekhaDarkExtended else MekhaLightExtended) {
        MaterialTheme(
            colorScheme = if (dark) MekhaDarkColors else MekhaLightColors,
            typography = mekhaTypography(),
            shapes = MekhaShapes,
            content = content,
        )
    }
}

object Mekha { val colors @Composable get() = LocalMekhaColors.current }
