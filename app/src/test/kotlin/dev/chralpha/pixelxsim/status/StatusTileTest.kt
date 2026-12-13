package dev.chralpha.pixelxsim.status

import dev.chralpha.pixelxsim.R
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.ui.screenshot.Fixtures
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusTileTest {
    private val healthy: DaemonSnapshot = Fixtures.healthy.snapshot!!

    @Test fun noDaemonMakesTheTileUnavailable() {
        assertEquals(TileModel(TileState.UNAVAILABLE, R.string.surface_tile_not_running, false), tileModel(null, true))
        assertEquals(TileModel(TileState.UNAVAILABLE, R.string.surface_tile_not_running, false), tileModel(null, false))
    }

    @Test fun litWhileAutomaticRepairIsOnAndTogglesWithAConfirmedPair() {
        assertEquals(TileModel(TileState.ACTIVE, R.string.surface_tile_ready, true), tileModel(healthy, true))
        assertEquals(
            TileModel(TileState.INACTIVE, R.string.surface_tile_ready, true),
            tileModel(Fixtures.autoRepairOff.snapshot, true),
        )
        assertEquals(
            TileModel(TileState.ACTIVE, R.string.surface_tile_attention, true),
            tileModel(Fixtures.degraded.snapshot, true),
        )
    }

    @Test fun withoutAPairOrAUsableDaemonATapOpensTheApp() {
        assertEquals(
            TileModel(TileState.INACTIVE, R.string.issue_action_confirm_sims, false),
            tileModel(Fixtures.noPair.snapshot, true),
        )
        assertEquals(TileModel(TileState.ACTIVE, R.string.surface_tile_attention, false), tileModel(healthy, false))
        assertEquals(
            TileModel(TileState.ACTIVE, R.string.surface_tile_attention, false),
            tileModel(healthy.copy(supportsObservation = false), true),
        )
        assertEquals(
            TileModel(TileState.INACTIVE, R.string.surface_tile_attention, false),
            tileModel(healthy.copy(watchdogEnabled = false, supportsRecovery = false), true),
        )
    }
}
