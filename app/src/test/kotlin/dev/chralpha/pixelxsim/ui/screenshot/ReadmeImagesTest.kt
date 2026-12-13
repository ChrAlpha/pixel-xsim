package dev.chralpha.pixelxsim.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.then
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.github.takahirom.roborazzi.RoborazziComposeOptions
import com.github.takahirom.roborazzi.background
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.shell.ActivityRoute
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.shell.SettingsRoute
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Renders the README hero and the GitHub social preview into `docs/images/`, so the published images follow the
 * UI. Every phone composes the real [AppShell] from the shared fixtures at Pixel 9 window size inside a drawn
 * Pixel frame. Phones show tab pages, so the gesture handle always sits on the navigation bar rather than over
 * scrolled content. Rendering is deterministic: an unchanged UI rewrites identical files.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ReadmeImagesTest {
    @Test fun readmeHero() {
        hero("readme-hero-light", night = false)
        hero("readme-hero-dark", night = true)
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Test
    fun socialPreview() {
        RuntimeEnvironment.setQualifiers("w640dp-h320dp-notnight-xhdpi")
        captureRoboImage("$DOCS/social-preview.png") {
            XsimTheme {
                val colors = MaterialTheme.colorScheme
                Box(Modifier.fillMaxSize().background(XsimTheme.surfaces.page)) {
                    Box(
                        Modifier
                            .at(296.dp, 24.dp)
                            .size(540.dp)
                            .clip(MaterialShapes.Cookie12Sided.toShape())
                            .background(colors.primaryContainer),
                    )
                    Phone(Fixtures.healthy, ActivityRoute, 150.dp, Modifier.at(482.dp, 74.dp))
                    Phone(Fixtures.healthy, OverviewRoute, 150.dp, Modifier.at(330.dp, 38.dp))
                    Column(Modifier.align(Alignment.CenterStart).padding(start = 48.dp).width(270.dp)) {
                        Box(
                            Modifier.size(64.dp).clip(CircleShape).background(colors.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_launcher_monochrome),
                                contentDescription = null,
                                modifier = Modifier.requiredSize(96.dp),
                                tint = colors.onPrimaryContainer,
                            )
                        }
                        Spacer(Modifier.height(20.dp))
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displayMedium,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Keep backup calling available across SIMs",
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    private fun hero(
        name: String,
        night: Boolean,
    ) {
        RuntimeEnvironment.setQualifiers("w840dp-h590dp-${if (night) "night" else "notnight"}-xhdpi")
        captureRoboImage(
            "$DOCS/$name.png",
            roborazziComposeOptions = RoborazziComposeOptions { background(showBackground = false) },
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Phone(Fixtures.healthy, OverviewRoute, 220.dp)
                Phone(Fixtures.healthy, ActivityRoute, 220.dp)
                Phone(Fixtures.healthy, SettingsRoute, 220.dp)
            }
        }
    }

    private companion object {
        /** Test working directory is the `app` module. */
        const val DOCS = "../docs/images"
    }
}

/** Pixel 9 proportions: 1080 × 2424 px at 420 dpi. Frame measures are in the same window dp. */
private object Pixel9 {
    val WINDOW = DpSize(412.dp, 925.dp)
    val STATUS_BAR = 48.dp
    val GESTURE_BAR = 24.dp
    const val BAND = 6f
    const val BEZEL = 12f
    const val SCREEN_RADIUS = 33f
    const val BUTTON_DEPTH = 3f

    /** Power key and volume rocker on the right edge, as top-to-bottom spans. */
    val BUTTONS = listOf(270f to 345f, 385f to 520f)
    val METAL = Brush.horizontalGradient(listOf(Color(0xFF6B6E74), Color(0xFF2E3034), Color(0xFF6B6E74)))
}

/** Places a phone at an offset, letting it overflow the canvas edge. */
private fun Modifier.at(
    x: Dp,
    y: Dp,
) = offset(x, y).wrapContentSize(Alignment.TopStart, unbounded = true)

/** A Pixel 9 drawn around the app, [screenWidth] wide on the canvas. */
@Composable
private fun Phone(
    state: AppUiState,
    route: NavKey,
    screenWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val scale = screenWidth.value / Pixel9.WINDOW.width.value

    fun d(value: Float) = (value * scale).dp
    val frame = Pixel9.BAND + Pixel9.BEZEL
    val bodyWidth = Pixel9.WINDOW.width.value + 2 * frame
    val bodyHeight = Pixel9.WINDOW.height.value + 2 * frame
    val body = RoundedCornerShape(d(Pixel9.SCREEN_RADIUS + frame))
    Box(modifier.size(d(bodyWidth + Pixel9.BUTTON_DEPTH), d(bodyHeight))) {
        Pixel9.BUTTONS.forEach { (top, bottom) ->
            Box(
                Modifier
                    .offset(x = d(bodyWidth - 2f), y = d(top))
                    .size(d(Pixel9.BUTTON_DEPTH + 2f), d(bottom - top))
                    .background(Pixel9.METAL, RoundedCornerShape(d(2f))),
            )
        }
        Box(
            Modifier
                .size(d(bodyWidth), d(bodyHeight))
                .dropShadow(body, Shadow(d(40f), Color.Black.copy(alpha = 0.28f), offset = DpOffset(0.dp, d(16f))))
                .background(Pixel9.METAL, body)
                .padding(d(Pixel9.BAND))
                .background(Color.Black, RoundedCornerShape(d(Pixel9.SCREEN_RADIUS + Pixel9.BEZEL)))
                .padding(d(Pixel9.BEZEL))
                .clip(RoundedCornerShape(d(Pixel9.SCREEN_RADIUS))),
        ) {
            PhoneScreen(state, route)
        }
    }
}

/** The app at phone window size with status and gesture bars, scaled to fill the frame's screen. */
@Composable
private fun PhoneScreen(
    state: AppUiState,
    route: NavKey,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Insets are applied in this view's pixels, before WindowSize rescales density to the phone window.
        val pxPerDp = constraints.maxWidth / Pixel9.WINDOW.width.value
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(
                    WindowInsetsCompat.Type.statusBars(),
                    Insets.of(0, (Pixel9.STATUS_BAR.value * pxPerDp).roundToInt(), 0, 0),
                ).setInsets(
                    WindowInsetsCompat.Type.navigationBars(),
                    Insets.of(0, 0, 0, (Pixel9.GESTURE_BAR.value * pxPerDp).roundToInt()),
                ).build()
        DeviceConfigurationOverride(
            DeviceConfigurationOverride.WindowInsets(insets) then
                DeviceConfigurationOverride.WindowSize(Pixel9.WINDOW),
        ) {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme {
                    Box(Modifier.fillMaxSize()) {
                        val keys = listOfNotNull(OverviewRoute, route.takeIf { it != OverviewRoute }).toTypedArray()
                        AppShell(state, NoActions, backStack = remember { NavBackStack(*keys) })
                        SystemBars()
                    }
                }
            }
        }
    }
}

@Composable
private fun BoxScope.SystemBars() {
    val color = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .height(Pixel9.STATUS_BAR)
            .padding(horizontal = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("9:30", color = color, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_wifi), null, Modifier.size(17.dp), tint = color)
        Icon(
            painterResource(R.drawable.ic_signal_cellular_alt),
            null,
            Modifier.padding(start = 4.dp).size(17.dp),
            tint = color,
        )
        Box(
            Modifier
                .padding(start = 6.dp)
                .size(22.dp, 11.dp)
                .border(1.5.dp, color, RoundedCornerShape(3.dp))
                .padding(2.dp),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(0.8f).background(color, RoundedCornerShape(1.dp)))
        }
    }
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .padding(top = 13.dp)
            .size(22.dp)
            .background(Color.Black, CircleShape),
    )
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 10.dp)
            .size(100.dp, 4.dp)
            .background(color.copy(alpha = 0.7f), CircleShape),
    )
}
