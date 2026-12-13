package dev.chralpha.pixelxsim.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One semantic status role with Material-style container pairing. */
@Immutable
data class StatusRole(
    val color: Color,
    val onColor: Color,
    val container: Color,
    val onContainer: Color,
)

/**
 * Semantic status colours that Material's scheme lacks. Good and warning start from fixed seeds and are rotated
 * toward the wallpaper-derived primary hue, so they read as "green"/"amber" yet sit comfortably in every
 * dynamic palette. Bad reuses the scheme's error role.
 */
@Immutable
data class StatusColors(
    val good: StatusRole,
    val warning: StatusRole,
    val bad: StatusRole,
    val neutral: StatusRole,
)

val LocalStatusColors = staticCompositionLocalOf<StatusColors> { error("StatusColors not provided") }

private val GoodSeed = Color(0xFF2E7D32)
private val WarningSeed = Color(0xFFB26A00)

internal fun statusColors(
    scheme: ColorScheme,
    dark: Boolean,
): StatusColors {
    fun role(seed: Color): StatusRole {
        val hue = harmonizedHue(Oklch.from(seed).h, Oklch.from(scheme.primary).h)
        val chroma = Oklch.from(seed).c
        return if (dark) {
            StatusRole(
                color = Oklch(0.80, chroma * 0.75, hue).toColor(),
                onColor = Oklch(0.25, chroma * 0.6, hue).toColor(),
                container = Oklch(0.34, chroma * 0.6, hue).toColor(),
                onContainer = Oklch(0.90, chroma * 0.45, hue).toColor(),
            )
        } else {
            StatusRole(
                color = Oklch(0.50, chroma, hue).toColor(),
                onColor = Color.White,
                container = Oklch(0.92, chroma * 0.4, hue).toColor(),
                onContainer = Oklch(0.28, chroma * 0.8, hue).toColor(),
            )
        }
    }
    return StatusColors(
        good = role(GoodSeed),
        warning = role(WarningSeed),
        bad = StatusRole(scheme.error, scheme.onError, scheme.errorContainer, scheme.onErrorContainer),
        neutral =
            StatusRole(
                scheme.onSurfaceVariant,
                scheme.surface,
                scheme.surfaceContainerHighest,
                scheme.onSurfaceVariant,
            ),
    )
}

/** Rotates [seedHue] toward [targetHue] by at most 15°, a quarter of their distance (Material harmonization). */
internal fun harmonizedHue(
    seedHue: Double,
    targetHue: Double,
): Double {
    var delta = (targetHue - seedHue) % 360.0
    if (delta > 180) delta -= 360
    if (delta < -180) delta += 360
    val step = (abs(delta) * 0.25).coerceAtMost(15.0)
    return ((seedHue + step * kotlin.math.sign(delta)) % 360.0 + 360.0) % 360.0
}

/** Minimal OkLCH conversion for colour construction; out-of-gamut values are clipped per channel. */
internal data class Oklch(
    val l: Double,
    val c: Double,
    val h: Double,
) {
    fun toColor(): Color {
        val rad = Math.toRadians(h)
        val a = c * cos(rad)
        val b = c * sin(rad)
        val l1 = (l + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m1 = (l - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s1 = (l - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        val r = 4.0767416621 * l1 - 3.3077115913 * m1 + 0.2309699292 * s1
        val g = -1.2684380046 * l1 + 2.6097574011 * m1 - 0.3413193965 * s1
        val bl = -0.0041960863 * l1 - 0.7034186147 * m1 + 1.7076147010 * s1
        return Color(encode(r), encode(g), encode(bl))
    }

    companion object {
        fun from(color: Color): Oklch {
            val argb = color.toArgb()
            val r = decode(((argb shr 16) and 0xFF) / 255.0)
            val g = decode(((argb shr 8) and 0xFF) / 255.0)
            val b = decode((argb and 0xFF) / 255.0)
            val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val ll = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
            val aa = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
            val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
            val hue = (Math.toDegrees(atan2(bb, aa)) + 360.0) % 360.0
            return Oklch(ll, sqrt(aa * aa + bb * bb), hue)
        }

        private fun decode(v: Double) = if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)

        private fun encode(v: Double): Float {
            val clipped = v.coerceIn(0.0, 1.0)
            val s = if (clipped <= 0.0031308) clipped * 12.92 else 1.055 * clipped.pow(1 / 2.4) - 0.055
            return s.toFloat()
        }
    }
}
