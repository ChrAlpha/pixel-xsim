package dev.chralpha.pixelxsim.ui.screenshot

import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.HealEvent
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.Observation
import dev.chralpha.pixelxsim.core.model.SimStatus
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.core.model.VpnNetworkInfo
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import dev.chralpha.pixelxsim.daemon.IXsimDaemon
import dev.chralpha.pixelxsim.ipc.DaemonConnectionState
import dev.chralpha.pixelxsim.ui.AppUiState
import dev.chralpha.pixelxsim.ui.RecoveryResult

/** Representative app states for screenshot tests. Times are relative to [NOW]. */
object Fixtures {
    const val NOW = 1_765_600_000_000L
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN

    private val connection = DaemonConnectionState.Connected(IXsimDaemon.Default(), 4242, 2000, 2, NOW - 26 * HOUR)

    val dataSim =
        SimStatus(
            subId = 1,
            slotIndex = 0,
            displayName = "Travel eSIM",
            isDefaultData = true,
            forceHomeNetwork = true,
            autoDataSwitchEnabled = true,
            crossSimEnabled = false,
            imsRegistered = false,
            operatorName = "Roam Co",
            roaming = true,
            dataNetworkType = 20,
            voiceNetworkType = 20,
            signalLevel = 3,
        )

    val callingSim =
        SimStatus(
            subId = 2,
            slotIndex = 1,
            displayName = "Home Mobile",
            isDefaultData = false,
            crossSimAvailable = true,
            autoDataSwitchEnabled = true,
            crossSimEnabled = true,
            imsRegistered = true,
            imsTechCode = ImsTech.CROSS_SIM.code,
            iwlan = IwlanSubState(2, networkConnected = true, epdgConnected = true, ikeNetwork = "101"),
            operatorName = "Home Mobile",
            roaming = false,
            dataNetworkType = 0,
            voiceNetworkType = 0,
            signalLevel = 0,
        )

    private val healthySnapshot =
        DaemonSnapshot(
            timestampMs = NOW - 2 * MIN,
            daemonVersionCode = 2,
            daemonPid = 4242,
            daemonUid = 2000,
            daemonStartTimeMs = NOW - 26 * HOUR,
            watchdogEnabled = true,
            defaultDataSubId = 1,
            defaultNetwork = "101",
            subs = listOf(dataSim, callingSim),
            vpnByGoogleExcludesIwlan = true,
            vpnExclusionList = listOf("com.google.android.iwlan"),
            watchdogHealth = WatchdogHealth.HEALTHY,
            totalRecoveries = 3,
            supportsRecovery = true,
            confirmedCallingSubId = 2,
            managedCarrierRoles = mapOf(1 to true, 2 to false),
            detailObservedAtMs = NOW - 9 * MIN,
            supportsObservation = true,
        )

    private fun observation(
        ready: Boolean?,
        tech: ImsTech = ImsTech.CROSS_SIM,
        health: WatchdogHealth = WatchdogHealth.HEALTHY,
        roaming: Boolean = true,
        vpn: Boolean = false,
    ) = Observation(
        dataSubId = 1,
        callingSubId = if (ready == null) null else 2,
        callingReady = ready,
        callingImsTech = tech.code,
        epdgConnected = if (tech == ImsTech.CROSS_SIM || tech == ImsTech.WIFI) ready else null,
        dataRoaming = roaming,
        vpnBlocksIwlan = vpn,
        health = health,
        automatic = true,
    )

    val timeline =
        listOf(
            TimelineEntry(NOW - 26 * HOUR, observation(null, ImsTech.UNKNOWN, WatchdogHealth.IDLE, roaming = false)),
            TimelineEntry(NOW - 25 * HOUR, observation(true, ImsTech.LTE, roaming = false)),
            TimelineEntry(NOW - 14 * HOUR, observation(true)),
            TimelineEntry(NOW - 9 * HOUR, observation(false, health = WatchdogHealth.BLOCKED_BY_VPN, vpn = true)),
            TimelineEntry(NOW - 8 * HOUR - 40 * MIN, observation(false, health = WatchdogHealth.RECOVERING)),
            TimelineEntry(NOW - 8 * HOUR - 38 * MIN, observation(true)),
            TimelineEntry(NOW - 3 * HOUR, observation(false, health = WatchdogHealth.DEGRADED)),
            TimelineEntry(NOW - 3 * HOUR + 2 * MIN, observation(false, health = WatchdogHealth.RECOVERING)),
            TimelineEntry(NOW - 3 * HOUR + 3 * MIN, observation(true)),
        )

    val events =
        listOf(
            HealEvent(NOW - 25 * HOUR, "carrier_config", 1),
            HealEvent(NOW - 25 * HOUR, "carrier_config", 2),
            HealEvent(NOW - 25 * HOUR, "enable_switches", 2),
            HealEvent(NOW - 9 * HOUR, "vpn_exclusion", detail = "excluded=true"),
            HealEvent(NOW - 8 * HOUR - 39 * MIN, "kick_cross_sim", detail = "2"),
            HealEvent(
                NOW - 3 * HOUR + 2 * MIN,
                "kick_cross_sim",
                ok = false,
                error = "Write could not be verified",
                detail = "2",
            ),
            HealEvent(NOW - 3 * HOUR + 3 * MIN, "kick_cross_sim", detail = "2"),
        )

    val healthy =
        AppUiState(
            connection = connection,
            initializing = false,
            snapshot = healthySnapshot,
            events = events,
            timeline = timeline,
            appVersionCode = 2,
            localNetworkGranted = true,
            notificationGranted = true,
            usbCommand =
                "adb shell CLASSPATH=… app_process / dev.chralpha.pixelxsim.daemon.XsimDaemon " +
                    "--pkg dev.chralpha.pixelxsim",
        )

    val degraded =
        healthy.copy(
            snapshot =
                healthySnapshot.copy(
                    subs =
                        listOf(
                            dataSim,
                            callingSim.copy(
                                imsRegistered = false,
                                iwlan = IwlanSubState(2, networkConnected = true, epdgConnected = false),
                                crossSimEnabled = false,
                            ),
                        ),
                    vpns = listOf(VpnNetworkInfo(10_234, "com.example.vpn", coversUid1000 = true)),
                    watchdogHealth = WatchdogHealth.BLOCKED_BY_VPN,
                ),
            timeline =
                timeline +
                    TimelineEntry(
                        NOW - 20 * MIN,
                        observation(false, health = WatchdogHealth.BLOCKED_BY_VPN, vpn = true),
                    ),
        )

    val noPair =
        healthy.copy(
            snapshot =
                healthySnapshot.copy(
                    confirmedCallingSubId = null,
                    watchdogEnabled = false,
                    watchdogHealth = WatchdogHealth.IDLE,
                    managedCarrierRoles = emptyMap(),
                ),
            timeline = emptyList(),
            events = emptyList(),
        )

    val autoRepairOff =
        healthy.copy(
            snapshot = healthySnapshot.copy(watchdogEnabled = false, watchdogHealth = WatchdogHealth.IDLE),
        )

    val legacy = healthy.copy(legacyDaemon = true, snapshot = null, events = emptyList(), timeline = emptyList())

    val restoreResult =
        healthy.copy(
            recovery =
                RecoveryResult(
                    null,
                    listOf(
                        HealEvent(NOW, "restore_AUTO_DATA", 2, "Restored to false"),
                        HealEvent(NOW, "restore_IWLAN_EXCLUSION", null, "Already at original value (false)"),
                        HealEvent(NOW, "carrier_config", 1, "Separate reset required for data overrides", ok = false),
                    ),
                ),
        )

    val setupFresh =
        AppUiState(initializing = false, usbCommand = healthy.usbCommand, appVersionCode = 2)

    val setupReady =
        setupFresh.copy(
            localNetworkGranted = true,
            notificationGranted = true,
            endpoint = ResolvedEndpoint("192.168.1.23", 37_215),
        )
}
