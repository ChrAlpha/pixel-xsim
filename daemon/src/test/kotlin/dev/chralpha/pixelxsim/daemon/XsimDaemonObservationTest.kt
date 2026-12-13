package dev.chralpha.pixelxsim.daemon

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.StatusAlert
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec
import dev.chralpha.pixelxsim.core.model.TIMELINE_CAPACITY
import dev.chralpha.pixelxsim.core.model.TimelineEntry
import dev.chralpha.pixelxsim.core.model.WatchdogHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XsimDaemonObservationTest {
    private var now = 1_000_000L
    private val alerts = mutableListOf<StatusAlert>()

    /** Both SIMs registered over LTE, carrier settings and calling switches already in place. */
    private fun healthyDevice() =
        FakeDevice().apply {
            ims[1] = true to ImsTech.LTE.code
            ims[2] = true to ImsTech.LTE.code
            auto[2] = true
            switches[2] = true
            config[1] = CarrierConfigSpec.requiredBooleansForRole(true)
            config[2] = CarrierConfigSpec.requiredBooleansForRole(false)
        }

    private fun engine(
        device: FakeDevice,
        confirm: Boolean = true,
        onAlert: (StatusAlert) -> Unit = { alerts += it },
    ) = XsimDaemonEngine(
        device,
        device,
        expectedAppUid = 20000,
        store = device,
        sleepFn = {},
        nowMsFn = { now },
        packageUid = { device.uid },
        onAlert = onAlert,
    ).also { if (confirm) it.confirmPair(20000, 1, 2) }

    private fun XsimDaemonEngine.status(): DaemonSnapshot = StatusJsonCodec.decodeSnapshot(getStatusJson(20000))

    private fun XsimDaemonEngine.sim(subId: Int) = status().subs.single { it.subId == subId }

    private fun XsimDaemonEngine.timeline(sinceMs: Long = Long.MIN_VALUE): List<TimelineEntry> =
        StatusJsonCodec.decodeTimeline(getTimelineJson(20000, sinceMs))

    /** Runs one watchdog iteration 30 s after the previous one and returns the dumpsys forks it made. */
    private fun FakeDevice.iteration(engine: XsimDaemonEngine): Int {
        val before = dumps
        now += 30_000
        engine.poll()
        return dumps - before
    }

    @Test fun steadyHealthyIterationsForkNoDumpsysWithAutomaticRepairOffOrOn() {
        val manual = healthyDevice()
        val monitoring = engine(manual)
        repeat(5) { assertEquals(0, manual.iteration(monitoring)) }

        val automatic = healthyDevice()
        val repairing = engine(automatic)
        repairing.setWatchdogEnabled(20000, true)
        // Health is unconfirmed, then the first tick re-applies carrier settings for the new daemon.
        assertEquals(2, automatic.iteration(repairing))
        assertEquals(2, automatic.iteration(repairing))
        assertEquals(WatchdogHealth.HEALTHY, repairing.status().watchdogHealth)
        repeat(5) { assertEquals(0, automatic.iteration(repairing)) }
    }

    @Test fun detailProbeRunsOnEveryTrigger() {
        val device = healthyDevice()
        val engine = engine(device)
        assertEquals(0, device.iteration(engine))

        // Key facts: IMS registration of any SIM, data SIM roaming, active SIMs, the confirmed pair.
        device.ims[1] = true to ImsTech.NR.code
        assertEquals(2, device.iteration(engine))
        assertEquals(0, device.iteration(engine))
        device.radio[1] = RadioState(roaming = true)
        assertEquals(2, device.iteration(engine))
        assertEquals(0, device.iteration(engine))
        device.radio[2] = RadioState(roaming = true)
        assertEquals(0, device.iteration(engine))

        // Registration changes of the calling SIM re-read the detail once; steady states, including the core
        // roaming scenario over Cross-SIM and an unregistered SIM, reuse it.
        for (tech in listOf(ImsTech.UNKNOWN, ImsTech.CROSS_SIM, ImsTech.WIFI)) {
            device.ims[2] = (tech != ImsTech.UNKNOWN) to tech.code
            assertEquals(2, device.iteration(engine))
            repeat(3) { assertEquals(0, device.iteration(engine)) }
        }
        device.ims[2] = true to ImsTech.LTE.code
        assertEquals(2, device.iteration(engine))
        assertEquals(0, device.iteration(engine))

        // Stale detail, an explicit refresh, and a pair change.
        now += 15 * 60_000L
        assertEquals(2, device.iteration(engine))
        assertEquals(0, device.iteration(engine))
        val before = device.dumps
        engine.refreshStatus(20000)
        assertEquals(before + 2, device.dumps)
        device.subs += SubMeta(3, 2, "third")
        assertEquals(2, device.iteration(engine))
        assertEquals(null, engine.status().confirmedCallingSubId)
        engine.confirmPair(20000, 1, 3)
        assertEquals(before + 6, device.dumps)
    }

    @Test fun readsReturnTheCacheAndRefreshObservesWithDetail() {
        val device = healthyDevice()
        val engine = engine(device, confirm = false)
        val first = engine.status()
        assertEquals(now, first.timestampMs)
        assertEquals(now, first.detailObservedAtMs)
        assertTrue(first.supportsObservation)
        val dumps = device.dumps

        now += 10_000
        device.ims[2] = false to ImsTech.UNKNOWN.code
        assertEquals(first, engine.status())
        assertEquals(dumps, device.dumps)

        val refreshed = StatusJsonCodec.decodeSnapshot(engine.refreshStatus(20000))
        assertEquals(now, refreshed.timestampMs)
        assertEquals(now, refreshed.detailObservedAtMs)
        assertEquals(false, refreshed.subs.single { it.subId == 2 }.imsRegistered)
        assertEquals(refreshed, engine.status())
        assertEquals(dumps + 2, device.dumps)

        // A light observation keeps the age of the detail it reused.
        device.ims[2] = true to ImsTech.LTE.code
        engine.confirmPair(20000, 1, 2)
        now += 30_000
        engine.poll()
        assertEquals(now, engine.status().timestampMs)
        assertEquals(now - 30_000, engine.status().detailObservedAtMs)
    }

    @Test fun actionsRefreshTheCacheTheAppReadsNext() {
        val device = healthyDevice()
        val engine = engine(device)
        assertEquals(2, engine.status().confirmedCallingSubId)
        engine.setWatchdogEnabled(20000, true)
        assertEquals(true, engine.status().watchdogEnabled)
        engine.setSubSwitches(20000, 2, false, true)
        assertEquals(false, engine.sim(2).autoDataSwitchEnabled)
        engine.setIwlanVpnExcluded(20000, true)
        assertEquals(true, engine.status().vpnByGoogleExcludesIwlan)
        engine.restoreChanges(20000)
        assertEquals(false, engine.status().watchdogEnabled)
        assertEquals(false, engine.status().vpnByGoogleExcludesIwlan)
    }

    @Test fun telemetryFlowsIntoTheSnapshot() {
        val device = healthyDevice()
        device.subs = listOf(SubMeta(1, 0, "data", "Roam Co"), SubMeta(2, 1, "calling"))
        device.radio[1] = RadioState(roaming = true, dataNetworkType = 20, voiceNetworkType = 13, signalLevel = 3)
        val sims = engine(device).status().subs.associateBy { it.subId }
        val data = sims.getValue(1)
        assertEquals("Roam Co", data.operatorName)
        assertEquals(true, data.roaming)
        assertEquals(20, data.dataNetworkType)
        assertEquals(13, data.voiceNetworkType)
        assertEquals(3, data.signalLevel)
        val calling = sims.getValue(2)
        assertEquals(null, calling.operatorName)
        assertEquals(null, calling.roaming)
        assertEquals(0, calling.dataNetworkType)
        assertEquals(null, calling.signalLevel)
        assertEquals(true, calling.imsRegistered)
        assertEquals(ImsTech.LTE.code, calling.imsTechCode)
    }

    @Test fun timelineRecordsChangesOnlyAndResumesAfterTheLastSeenEntry() {
        val device = healthyDevice()
        val engine = engine(device)
        repeat(3) { device.iteration(engine) }
        val start = engine.timeline().single()
        assertEquals(true, start.observation.callingReady)

        device.ims[2] = false to ImsTech.UNKNOWN.code
        device.iteration(engine)
        device.iteration(engine)
        engine.setWatchdogEnabled(20000, true)
        val entries = engine.timeline()
        assertEquals(listOf(true, false, false), entries.map { it.observation.callingReady })
        assertEquals(listOf(false, false, true), entries.map { it.observation.automatic })
        assertEquals(entries.drop(1), engine.timeline(start.atMs))
        assertEquals(emptyList<TimelineEntry>(), engine.timeline(entries.last().atMs))
    }

    @Test fun timelineIsBoundedAndStrictlyOrderedUnderAFrozenClock() {
        val device = healthyDevice()
        val engine = engine(device)
        repeat(TIMELINE_CAPACITY + 50) { index ->
            device.ims[2] = true to if (index % 2 == 0) ImsTech.NR.code else ImsTech.LTE.code
            engine.refreshStatus(20000)
        }
        val entries = engine.timeline()
        assertEquals(TIMELINE_CAPACITY, entries.size)
        assertTrue(entries.zipWithNext().all { (a, b) -> a.atMs < b.atMs && a.observation != b.observation })
        assertEquals(ImsTech.LTE.code, entries.last().observation.callingImsTech)
    }

    @Test fun alertsOncePerSustainedDegradationAndOnceOnRecovery() {
        val device = healthyDevice()
        val engine = engine(device)

        // A short blip stays quiet.
        device.ims[2] = false to ImsTech.UNKNOWN.code
        device.iteration(engine)
        device.ims[2] = true to ImsTech.LTE.code
        device.iteration(engine)
        assertTrue(alerts.isEmpty())

        // Two observations are not enough until they span a minute.
        device.ims[2] = false to ImsTech.UNKNOWN.code
        device.iteration(engine)
        device.iteration(engine)
        assertTrue(alerts.isEmpty())
        device.iteration(engine)
        assertEquals(listOf(StatusAlert(StatusAlert.Kind.DEGRADED, 2, "calling", now, ImsTech.UNKNOWN.code)), alerts)
        repeat(3) { device.iteration(engine) }
        assertEquals(1, alerts.size)

        device.ims[2] = true to ImsTech.CROSS_SIM.code
        device.iteration(engine)
        assertEquals(StatusAlert(StatusAlert.Kind.RECOVERED, 2, "calling", now, ImsTech.CROSS_SIM.code), alerts.last())
        repeat(2) { device.iteration(engine) }
        assertEquals(2, alerts.size)

        // Registered over Cross-SIM with the carrier tunnel down: only the detail probe sees the tunnel, so the
        // state counts once that detail is next read (here when it goes stale), then alerts a minute later.
        device.iwlan =
            "---- IwlanDataServiceProvider[1] ----\nsubID: 2\nisNetworkConnected: true\n" +
            "Has ePDG connected for normal session: false"
        assertEquals(0, device.iteration(engine))
        assertEquals(2, alerts.size)
        now += 15 * 60_000L
        assertEquals(2, device.iteration(engine))
        now += 60_000
        device.iteration(engine)
        assertEquals(StatusAlert(StatusAlert.Kind.DEGRADED, 2, "calling", now, ImsTech.CROSS_SIM.code), alerts.last())
    }

    @Test fun alertDeliveryFailuresAreIgnored() {
        val device = healthyDevice()
        var attempts = 0
        val engine =
            engine(device) {
                attempts++
                error("app unavailable")
            }
        device.ims[2] = false to ImsTech.UNKNOWN.code
        repeat(4) { device.iteration(engine) }
        assertEquals(1, attempts)
        assertEquals(false, engine.sim(2).imsRegistered)
        assertEquals(now, engine.status().timestampMs)
    }
}
