// From the design system (design/claude-design/Mekha/compose.md, generated there from tokens.json).
package com.mekha.app.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val MekhaDarkColors = darkColorScheme(
    primary = Color(0xFFFF5FA2),
    onPrimary = Color(0xFF1D164D),
    primaryContainer = Color(0xFFC9B8F0),
    onPrimaryContainer = Color(0xFF1D164D),
    secondary = Color(0xFFB9A3E3),
    onSecondary = Color(0xFF1D164D),
    secondaryContainer = Color(0xFF5C3976),
    onSecondaryContainer = Color(0xFFF4EEFC),
    tertiary = Color(0xFFFF7A6B),
    onTertiary = Color(0xFF1D164D),
    background = Color(0xFF1D164D),
    onBackground = Color(0xFFF4EEFC),
    surface = Color(0xFF352461),
    onSurface = Color(0xFFF4EEFC),
    surfaceVariant = Color(0xFF4E2F6A),
    onSurfaceVariant = Color(0xFFD6CAEE),
    surfaceDim = Color(0xFF1D164D),
    surfaceBright = Color(0xFF5C3976),
    surfaceContainerLowest = Color(0xFF1D164D),
    surfaceContainerLow = Color(0xFF2A1E56),
    surfaceContainer = Color(0xFF352461),
    surfaceContainerHigh = Color(0xFF4E2F6A),
    surfaceContainerHighest = Color(0xFF5C3976),
    outline = Color(0xFF9C88CC),
    outlineVariant = Color(0xFF4A3880),
    error = Color(0xFFFF9A8C),
    onError = Color(0xFF1D164D),
    errorContainer = Color(0xFF593969),
    onErrorContainer = Color(0xFFF4EEFC),
    scrim = Color(0xB80D0924)
)

val MekhaLightColors = lightColorScheme(
    primary = Color(0xFFFF5FA2),
    onPrimary = Color(0xFF1D164D),
    primaryContainer = Color(0xFF4E2F6A),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFFB9A3E3),
    onSecondary = Color(0xFF1D164D),
    secondaryContainer = Color(0xFFEFE7FA),
    onSecondaryContainer = Color(0xFF1D164D),
    tertiary = Color(0xFFE2553F),
    onTertiary = Color(0xFF1D164D),
    background = Color(0xFFE9E1F6),
    onBackground = Color(0xFF1D164D),
    surface = Color(0xFFFBF8FE),
    onSurface = Color(0xFF1D164D),
    surfaceVariant = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF4E2F6A),
    surfaceDim = Color(0xFFE6DDF4),
    surfaceBright = Color(0xFFEFE7FA),
    surfaceContainerLowest = Color(0xFFE6DDF4),
    surfaceContainerLow = Color(0xFFF4EFFB),
    surfaceContainer = Color(0xFFFBF8FE),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEFE7FA),
    outline = Color(0xFF7D6BA3),
    outlineVariant = Color(0xFFDCD0EE),
    error = Color(0xFFA8341F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF6EBE9),
    onErrorContainer = Color(0xFF1D164D),
    scrim = Color(0x731D164D)
)

/** Colours Material 3 has no slot for: status, payment methods, grounds, QR. */
@Immutable
data class MekhaExtendedColors(
    val groundTop: Color,
    val groundBottom: Color,
    val nebula0: Color,
    val nebula33: Color,
    val nebula67: Color,
    val nebula100: Color,
    val inkFaint: Color,
    val inkDisabled: Color,
    val primaryPressed: Color,
    val primaryText: Color,
    val focusRing: Color,
    val success: Color,
    val successSoft: Color,
    val pending: Color,
    val pendingSoft: Color,
    val error: Color,
    val errorSoft: Color,
    val voided: Color,
    val voidedSoft: Color,
    val payCash: Color,
    val payCashSoft: Color,
    val payPromptpay: Color,
    val payPromptpaySoft: Color,
    val payLightning: Color,
    val payLightningSoft: Color,
    val onPay: Color,
    val qrGround: Color,
    val qrInk: Color,
    val star: Color,
    /** Chart bars. */
    val lavender: Color = Color(0xFFB9A3E3),
) {
    /** Soft 180° ground behind working screens. */
    val groundBrush get() = Brush.verticalGradient(listOf(groundTop, groundBottom))
    /** Full Orion Nebula gradient — PIN lock and payment success only. */
    val nebulaBrush get() = Brush.verticalGradient(
        0f to nebula0, 0.33f to nebula33, 0.67f to nebula67, 1f to nebula100
    )
}

val MekhaDarkExtended = MekhaExtendedColors(
    groundTop = Color(0xFF2A1E56),
    groundBottom = Color(0xFF1D164D),
    nebula0 = Color(0xFF5C3976),
    nebula33 = Color(0xFF4E2F6A),
    nebula67 = Color(0xFF2A1E56),
    nebula100 = Color(0xFF1D164D),
    inkFaint = Color(0xFFC2B3E3),
    inkDisabled = Color(0xFF8A7AB0),
    primaryPressed = Color(0xFFFF86B9),
    primaryText = Color(0xFFFF8DBF),
    focusRing = Color(0xFFFFB3D4),
    success = Color(0xFF6FDDEB),
    successSoft = Color(0xFF3F457A),
    pending = Color(0xFFCDBCF5),
    pendingSoft = Color(0xFF503F7C),
    error = Color(0xFFFF9A8C),
    errorSoft = Color(0xFF593969),
    voided = Color(0xFFBDB2D9),
    voidedSoft = Color(0xFF4D3E77),
    payCash = Color(0xFF86E5AA),
    payCashSoft = Color(0xFF44476E),
    payPromptpay = Color(0xFF9DC0FF),
    payPromptpaySoft = Color(0xFF48407D),
    payLightning = Color(0xFFFFC85E),
    payLightningSoft = Color(0xFF594260),
    onPay = Color(0xFF1D164D),
    qrGround = Color(0xFFFFFFFF),
    qrInk = Color(0xFF1D164D),
    star = Color(0xFFF4EEFC)
)

val MekhaLightExtended = MekhaExtendedColors(
    groundTop = Color(0xFFF4EFFB),
    groundBottom = Color(0xFFE9E1F6),
    nebula0 = Color(0xFFF6F1FC),
    nebula33 = Color(0xFFEFE6F9),
    nebula67 = Color(0xFFE6DBF5),
    nebula100 = Color(0xFFDDD1F1),
    inkFaint = Color(0xFF6A5A8C),
    inkDisabled = Color(0xFFA99BC6),
    primaryPressed = Color(0xFFF0478F),
    primaryText = Color(0xFFB8195F),
    focusRing = Color(0xFFB8195F),
    success = Color(0xFF006775),
    successSoft = Color(0xFFE6F0F1),
    pending = Color(0xFF5A3FA6),
    pendingSoft = Color(0xFFEEECF6),
    error = Color(0xFFA8341F),
    errorSoft = Color(0xFFF6EBE9),
    voided = Color(0xFF625A7C),
    voidedSoft = Color(0xFFEFEEF2),
    payCash = Color(0xFF0B6E3E),
    payCashSoft = Color(0xFFE7F0EC),
    payPromptpay = Color(0xFF1E55C4),
    payPromptpaySoft = Color(0xFFE8EEF9),
    payLightning = Color(0xFF8F5300),
    payLightningSoft = Color(0xFFF4EEE6),
    onPay = Color(0xFFFFFFFF),
    qrGround = Color(0xFFFFFFFF),
    qrInk = Color(0xFF1D164D),
    star = Color(0xFFB9A3E3)
)

val LocalMekhaColors = staticCompositionLocalOf { MekhaDarkExtended }
