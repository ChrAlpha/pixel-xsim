package dev.chralpha.pixelxsim.ui.sim

import dev.chralpha.pixelxsim.ui.screenshot.Fixtures

/** SIM states beyond the shared [Fixtures]. */
object SimFixtures {
    val workSim =
        Fixtures.callingSim.copy(
            subId = 3,
            slotIndex = 2,
            displayName = "Work",
            operatorName = "Work Net",
            imsRegistered = false,
            iwlan = null,
            missingCarrierConfigKeys = listOf("carrier_wfc_ims_available_bool", "carrier_volte_available_bool"),
        )

    /**
     * Three SIMs and no pair yet. Pixel XSIM earlier applied data overrides to SIM 2, so SIM 2 cannot become the
     * calling SIM until it is reset (F5); SIM 3 is free.
     */
    val roleConflict =
        Fixtures.noPair.copy(
            snapshot =
                Fixtures.noPair.snapshot!!.copy(
                    subs = listOf(Fixtures.dataSim, Fixtures.callingSim, workSim),
                    managedCarrierRoles = mapOf(2 to true),
                ),
        )
}
