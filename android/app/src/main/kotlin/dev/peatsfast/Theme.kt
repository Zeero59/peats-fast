@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalTextApi::class)

package dev.peatsfast

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

private fun sans(vararg weights: Int, round: Float) = FontFamily(weights.map {
    Font(R.font.google_sans_flex, FontWeight(it),
        variationSettings = FontVariation.Settings(FontVariation.weight(it), FontVariation.Setting("ROND", round)))
})

private val Plain = sans(400, 500, round = 0f)
private val Rounded = sans(500, 600, 700, round = 100f)

private fun TextStyle.plain() = copy(fontFamily = Plain)
private fun TextStyle.rounded(weight: Int = 600) = copy(fontFamily = Rounded, fontWeight = FontWeight(weight))

private val Type = Typography().run {
    copy(
        displayLarge = displayLarge.rounded(700), displayMedium = displayMedium.rounded(700), displaySmall = displaySmall.rounded(700),
        headlineLarge = headlineLarge.rounded(), headlineMedium = headlineMedium.rounded(), headlineSmall = headlineSmall.rounded(),
        titleLarge = titleLarge.rounded(), titleMedium = titleMedium.rounded(), titleSmall = titleSmall.rounded(),
        bodyLarge = bodyLarge.plain(), bodyMedium = bodyMedium.plain(), bodySmall = bodySmall.plain(),
        labelLarge = labelLarge.rounded(), labelMedium = labelMedium.rounded(500), labelSmall = labelSmall.rounded(500),
    )
}

/** Material 3 Expressive, in the colours of the phone's wallpaper from Android 12 on. */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    MaterialExpressiveTheme(
        colorScheme = when {
            Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> darkColorScheme()
            else -> expressiveLightColorScheme()
        },
        motionScheme = MotionScheme.expressive(),
        typography = Type,
        content = content,
    )
}
