package dev.chralpha.pixelxsim.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * Pixel ships Google Sans as a system font family. Resolve it by name so text matches system UI; when the
 * family is missing, `Typeface.create` falls back to the default sans-serif.
 */
private val GoogleSans =
    FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
            Font(DeviceFontFamilyName("google-sans"), weight = it)
        },
    )

private val GoogleSansText =
    FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map {
            Font(DeviceFontFamilyName("google-sans-text"), weight = it)
        },
    )

private fun TextStyle.with(family: FontFamily) = copy(fontFamily = family)

internal fun xsimTypography(): Typography {
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.with(GoogleSans),
        displayMedium = base.displayMedium.with(GoogleSans),
        displaySmall = base.displaySmall.with(GoogleSans),
        headlineLarge = base.headlineLarge.with(GoogleSans),
        headlineMedium = base.headlineMedium.with(GoogleSans),
        headlineSmall = base.headlineSmall.with(GoogleSans),
        titleLarge = base.titleLarge.with(GoogleSans),
        titleMedium = base.titleMedium.with(GoogleSans),
        titleSmall = base.titleSmall.with(GoogleSans),
        bodyLarge = base.bodyLarge.with(GoogleSansText),
        bodyMedium = base.bodyMedium.with(GoogleSansText),
        bodySmall = base.bodySmall.with(GoogleSansText),
        labelLarge = base.labelLarge.with(GoogleSansText),
        labelMedium = base.labelMedium.with(GoogleSansText),
        labelSmall = base.labelSmall.with(GoogleSansText),
    )
}

/** Tabular figures for live numbers so values do not jitter as digits change. */
val TextStyle.tabular: TextStyle get() = copy(fontFeatureSettings = "tnum")
