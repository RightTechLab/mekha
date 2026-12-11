// From the design system (design/claude-design/Mekha/compose.md, generated there from tokens.json).
package com.mekha.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mekha.app.resources.Res
import com.mekha.app.resources.ibmplexmono_medium
import com.mekha.app.resources.ibmplexsans_medium
import com.mekha.app.resources.ibmplexsans_semibold
import com.mekha.app.resources.ibmplexsansthai_medium
import com.mekha.app.resources.ibmplexsansthai_regular
import com.mekha.app.resources.ibmplexsansthai_semibold
import org.jetbrains.compose.resources.Font

// Fonts: download from Google Fonts (OFL) into composeResources/font/
@Composable fun DisplayFamily() = FontFamily(
    Font(Res.font.ibmplexsans_medium, FontWeight.Medium),
    Font(Res.font.ibmplexsans_semibold, FontWeight.SemiBold),
)
@Composable fun SansFamily() = FontFamily(
    Font(Res.font.ibmplexsansthai_regular, FontWeight.Normal),
    Font(Res.font.ibmplexsansthai_medium, FontWeight.Medium),
    Font(Res.font.ibmplexsansthai_semibold, FontWeight.SemiBold),
)
@Composable fun MonoFamily() = FontFamily(
    Font(Res.font.ibmplexmono_medium, FontWeight.Medium),
)

private const val TNUM = "tnum, lnum"

@Composable
fun mekhaTypography(compact: Boolean = false): Typography {
    val display = DisplayFamily(); val sans = SansFamily(); val mono = MonoFamily()
    return if (compact) {
        Typography(
            displayLarge   = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 72.sp, lineHeight = 76.sp, letterSpacing = (-0.03).em, fontFeatureSettings = TNUM),
            displayMedium  = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 48.sp, lineHeight = 54.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM),
            displaySmall   = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.01).em, fontFeatureSettings = TNUM),
            headlineLarge  = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 34.sp),
            headlineMedium = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
            headlineSmall  = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
            titleLarge     = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp),
            titleMedium    = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
            bodyLarge      = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 15.sp, lineHeight = 22.sp),
            bodyMedium     = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 14.sp, lineHeight = 20.sp),
            bodySmall      = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 12.sp, lineHeight = 18.sp),
            labelLarge     = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
            labelMedium    = TextStyle(fontFamily = mono, fontWeight = FontWeight.Medium,   fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.04.em),
            labelSmall     = TextStyle(fontFamily = mono, fontWeight = FontWeight.Medium,   fontSize = 11.sp, lineHeight = 15.sp, letterSpacing = 0.04.em),
        )
    } else {
        Typography(
            displayLarge   = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 96.sp, lineHeight = 96.sp, letterSpacing = (-0.03).em, fontFeatureSettings = TNUM), // amount-hero
            displayMedium  = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 64.sp, lineHeight = 68.sp, letterSpacing = (-0.02).em, fontFeatureSettings = TNUM), // amount-xl
            displaySmall   = TextStyle(fontFamily = display, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 44.sp, letterSpacing = (-0.01).em, fontFeatureSettings = TNUM), // amount-lg
            headlineLarge  = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 44.sp),   // title-xl
            headlineMedium = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 34.sp),   // title-lg
            headlineSmall  = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
            titleLarge     = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 30.sp),   // title-md
            titleMedium    = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),   // button-lg
            bodyLarge      = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 18.sp, lineHeight = 28.sp),   // body-lg
            bodyMedium     = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 16.sp, lineHeight = 26.sp),   // body-md
            bodySmall      = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal,   fontSize = 14.sp, lineHeight = 22.sp),   // body-sm
            labelLarge     = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 26.sp),   // button-md
            labelMedium    = TextStyle(fontFamily = mono, fontWeight = FontWeight.Medium,   fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.06.em), // label-md
            labelSmall     = TextStyle(fontFamily = mono, fontWeight = FontWeight.Medium,   fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.06.em), // label-sm
        )
    }
}
// amount-md (24/30 SemiBold, tnum) and key (36/40 Medium, tnum) have no M3 slot:
// expose them as MekhaTextStyles.amountMd / .key via another CompositionLocal if you need them.
