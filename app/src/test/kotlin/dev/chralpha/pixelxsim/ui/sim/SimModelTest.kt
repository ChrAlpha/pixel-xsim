package dev.chralpha.pixelxsim.ui.sim

import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.ImsTech
import dev.chralpha.pixelxsim.core.model.IwlanSubState
import dev.chralpha.pixelxsim.core.model.RadioGeneration
import dev.chralpha.pixelxsim.ui.components.Tone
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimModelTest {
    private val snapshot = Fixtures.healthy.snapshot!!
    private val data = Fixtures.dataSim
    private val calling = Fixtures.callingSim
    private val third = calling.copy(subId = 3, slotIndex = 2, displayName = "Work")

    @Test fun roleFollowsDefaultDataAndConfirmedCalling() {
        val three = snapshot.copy(subs = listOf(data, calling, third))
        assertEquals(SimRole.DATA, three.roleOf(1))
        assertEquals(SimRole.CALLING, three.roleOf(2))
        assertEquals(SimRole.UNASSIGNED, three.roleOf(3))
        assertEquals(SimRole.UNASSIGNED, three.copy(confirmedCallingSubId = null).roleOf(2))
    }

    @Test fun radioGenerationPrefersDataBearerThenVoice() {
        assertEquals(RadioGeneration.NR, data.radioGeneration())
        assertEquals(RadioGeneration.LTE, data.copy(dataNetworkType = 0, voiceNetworkType = 13).radioGeneration())
        assertEquals(RadioGeneration.IWLAN, data.copy(dataNetworkType = 18, voiceNetworkType = 13).radioGeneration())
        assertEquals(RadioGeneration.UNKNOWN, calling.radioGeneration())
    }

    @Test fun callsToneAndLabelDescribeRegistration() {
        assertEquals(Tone.GOOD, calling.callsTone())
        assertEquals(R.string.ims_cross_sim, calling.callsLabel())

        val tunnelDown = calling.copy(iwlan = IwlanSubState(2, networkConnected = true, epdgConnected = false))
        assertEquals(Tone.WARNING, tunnelDown.callsTone())

        val unknownTech = calling.copy(imsTechCode = ImsTech.UNKNOWN.code)
        assertEquals(Tone.WARNING, unknownTech.callsTone())
        assertEquals(R.string.sim_calls_registered, unknownTech.callsLabel())

        assertEquals(Tone.BAD, data.callsTone())
        assertEquals(R.string.ims_unregistered, data.callsLabel())

        val unread = data.copy(imsRegistered = null)
        assertEquals(Tone.NEUTRAL, unread.callsTone())
        assertEquals(R.string.unknown_value, unread.callsLabel())
    }

    @Test fun tunnelStateNamesTheFirstBrokenLink() {
        assertEquals(
            TunnelState.CONNECTED,
            IwlanSubState(2, networkConnected = true, epdgConnected = true).tunnelState(),
        )
        assertEquals(
            TunnelState.TUNNEL_DOWN,
            IwlanSubState(2, networkConnected = true, epdgConnected = false).tunnelState(),
        )
        assertEquals(
            TunnelState.NO_NETWORK,
            IwlanSubState(2, networkConnected = false, epdgConnected = false).tunnelState(),
        )
    }

    @Test fun missingCarrierSettingsMatterOnlyForSimsWithARole() {
        val missing = calling.copy(missingCarrierConfigKeys = listOf("carrier_volte_available_bool"))
        assertEquals(Tone.GOOD, calling.carrierTone(SimRole.CALLING))
        assertEquals(Tone.WARNING, missing.carrierTone(SimRole.CALLING))
        assertEquals(Tone.WARNING, missing.carrierTone(SimRole.DATA))
        assertEquals(Tone.NEUTRAL, missing.carrierTone(SimRole.UNASSIGNED))
    }

    @Test fun candidatesExcludeTheDataSimAndNameEveryConflictingSim() {
        val free = snapshot.copy(subs = listOf(data, calling, third), managedCarrierRoles = emptyMap())
        assertEquals(listOf(2, 3), free.callingCandidates(data).map { it.sim.subId })
        assertTrue(free.callingCandidates(data).all { it.selectable })

        // Swapped roles: the data SIM carries calling overrides and SIM 2 carries data overrides.
        val swapped = free.copy(managedCarrierRoles = mapOf(1 to false, 2 to true))
        val (second, work) = swapped.callingCandidates(data)
        assertEquals(listOf(1, 2), second.conflicts.map { it.subId })
        assertEquals(listOf(1), work.conflicts.map { it.subId })

        // Overrides that match the proposed roles never conflict.
        val matching = free.copy(managedCarrierRoles = mapOf(1 to true, 2 to false))
        assertTrue(matching.callingCandidates(data).all { it.selectable })
    }

    @Test fun selectionPrefersChoiceThenConfirmedThenOnlyOption() {
        val candidates =
            snapshot
                .copy(subs = listOf(data, calling, third), managedCarrierRoles = emptyMap())
                .callingCandidates(data)
        assertEquals(3, selectedCandidate(candidates, chosen = 3, confirmed = 2)?.sim?.subId)
        assertEquals(2, selectedCandidate(candidates, chosen = null, confirmed = 2)?.sim?.subId)
        assertNull(selectedCandidate(candidates, chosen = null, confirmed = null))

        val blocked = candidates.map { if (it.sim.subId == 3) it.copy(conflicts = listOf(third)) else it }
        assertEquals(2, selectedCandidate(blocked, chosen = 3, confirmed = null)?.sim?.subId)
        assertNull(selectedCandidate(blocked.map { it.copy(conflicts = listOf(data)) }, chosen = 2, confirmed = 2))
    }
}
