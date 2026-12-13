package dev.chralpha.pixelxsim.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode

/**
 * Material 3 Expressive theme driven entirely by the system: wallpaper colours and colour style through dynamic
 * colour (API 34+ reads Android's own colour roles), light/dark from the system, Google Sans from the device.
 * There are no in-app appearance settings by design.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun XsimTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dynamic = !LocalInspectionMode.current
    val scheme =
        when {
            dynamic && dark -> dynamicDarkColorScheme(context)
            dynamic -> dynamicLightColorScheme(context)
            dark -> darkColorScheme()
            else -> expressiveLightColorScheme()
        }
    val status = remember(scheme, dark) { statusColors(scheme, dark) }
    val surfaces = remember(scheme, dark) { surfaces(scheme, dark) }
    val typography = remember { xsimTypography() }
    CompositionLocalProvider(LocalStatusColors provides status, LocalSurfaces provides surfaces) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            typography = typography,
            content = content,
        )
    }
}

/**
 * Structure comes from tonal fill steps, never borders (FlClash `.agents/surfaces.md`): page → card → block → inset.
 * Colour is reserved for state.
 */
@Immutable
data class Surfaces(
    val page: Color,
    val card: Color,
    val block: Color,
    val inset: Color,
)

val LocalSurfaces = staticCompositionLocalOf<Surfaces> { error("Surfaces not provided") }

private fun surfaces(
    scheme: ColorScheme,
    dark: Boolean,
) = if (dark) {
    Surfaces(scheme.surface, scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
} else {
    Surfaces(scheme.surfaceContainer, scheme.surfaceBright, scheme.surfaceContainer, scheme.surfaceContainerHigh)
}

object XsimTheme {
    val status: StatusColors
        @Composable get() = LocalStatusColors.current

    val surfaces: Surfaces
        @Composable get() = LocalSurfaces.current

    val colors
        @Composable get() = MaterialTheme.colorScheme
}
