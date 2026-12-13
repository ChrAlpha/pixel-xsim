package dev.chralpha.pixelxsim.ui.overview

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.LocalClock
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import dev.chralpha.pixelxsim.ui.screenshot.NoActions
import dev.chralpha.pixelxsim.ui.shell.AppShell
import dev.chralpha.pixelxsim.ui.shell.OverviewRoute
import dev.chralpha.pixelxsim.ui.theme.XsimTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Overview states beyond the shared fixtures: every card on a tall page, the other call paths, a version mismatch,
 * Chinese, and large text. Busy and loading states are left out: their indicators never idle, which stalls the
 * capture. Images land in `app/build/outputs/roborazzi/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class OverviewScreenshotTest {
    @Test fun fullPage() {
        shot("overview_full_healthy", Fixtures.healthy)
        shot("overview_full_healthy_dark", Fixtures.healthy, night = true)
        shot("overview_full_degraded", Fixtures.degraded)
        shot("overview_full_no_pair", Fixtures.noPair)
        shot("overview_full_auto_repair_off", Fixtures.autoRepairOff)
    }

    @Test fun callPaths() {
        shot("overview_path_wifi", withCalling(ImsTech.WIFI))
        shot("overview_path_lte", withCalling(ImsTech.LTE, iwlan = null, voiceNetworkType = 13))
        shot(
            "overview_path_google_vpn",
            withCalling(ImsTech.UNKNOWN, registered = false, epdg = false).let {
                it.copy(
                    snapshot =
                        it.snapshot?.copy(
                            vpns = listOf(VpnNetworkInfo(10_100, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, true)),
                        ),
                )
            },
        )
    }

    @Test fun versionMismatch() {
        shot("overview_version_mismatch", Fixtures.healthy.copy(appVersionCode = 3), tall = false)
    }

    @Test fun localeAndScale() {
        shot("overview_full_degraded_zh", Fixtures.degraded, locale = "zh-rCN-")
        shot("overview_full_healthy_large_text", Fixtures.healthy, fontScale = 1.5f)
        shot("overview_wide_degraded_dark", Fixtures.degraded, night = true, size = "w841dp-h1400dp", density = "xhdpi")
    }

    private fun withCalling(
        tech: ImsTech,
        registered: Boolean = true,
        iwlan: Boolean? = true,
        epdg: Boolean = true,
        voiceNetworkType: Int = 0,
    ): AppUiState {
        val snapshot = Fixtures.healthy.snapshot!!
        val calling =
            Fixtures.callingSim.copy(
                imsRegistered = registered,
                imsTechCode = tech.code,
                iwlan = iwlan?.let { IwlanSubState(2, networkConnected = it, epdgConnected = epdg) },
                voiceNetworkType = voiceNetworkType,
                signalLevel = if (voiceNetworkType == 0) 0 else 3,
            )
        return Fixtures.healthy.copy(snapshot = snapshot.copy(subs = listOf(Fixtures.dataSim, calling)))
    }

    private fun shot(
        name: String,
        state: AppUiState,
        night: Boolean = false,
        tall: Boolean = true,
        locale: String = "",
        fontScale: Float = 1f,
        size: String = if (tall) "w412dp-h1800dp" else "w412dp-h915dp",
        density: String = "xxhdpi",
    ) {
        RuntimeEnvironment.setQualifiers("$locale$size-${if (night) "night" else "notnight"}-$density")
        RuntimeEnvironment.setFontScale(fontScale)
        captureRoboImage("build/outputs/roborazzi/$name.png") {
            CompositionLocalProvider(LocalClock provides { Fixtures.NOW }) {
                XsimTheme {
                    AppShell(state, NoActions, backStack = remember { NavBackStack<NavKey>(OverviewRoute) })
                }
            }
        }
    }
}
