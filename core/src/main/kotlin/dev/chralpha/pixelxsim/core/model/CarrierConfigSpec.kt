package dev.chralpha.pixelxsim.core.model

object CarrierConfigSpec {
    const val IWLAN_PACKAGE = "com.google.android.iwlan"
    const val VPN_BY_GOOGLE_PACKAGE = "com.google.android.apps.privacy.wildlife"
    const val MOBILE_DATA_POLICY_AUTO_DATA_SWITCH = 3
    val DATA_SIM_REQUIRED_BOOLEANS: Map<String, Boolean> = mapOf("force_home_network_bool" to true)
    val CALLING_SIM_REQUIRED_BOOLEANS: Map<String, Boolean> =
        mapOf(
            "carrier_cross_sim_ims_available_bool" to true,
            "enable_cross_sim_calling_on_opportunistic_data_bool" to true,
            "carrier_wfc_ims_available_bool" to true,
            "carrier_default_wfc_ims_enabled_bool" to true,
            "carrier_default_wfc_ims_roaming_enabled_bool" to true,
            "editable_wfc_mode_bool" to true,
            "editable_wfc_roaming_mode_bool" to true,
            "carrier_wfc_supports_wifi_only_bool" to true,
            "carrier_volte_available_bool" to true,
            "use_wfc_home_network_mode_in_roaming_network_bool" to true,
        )

    fun requiredBooleansForRole(isDefaultData: Boolean): Map<String, Boolean> =
        if (isDefaultData) DATA_SIM_REQUIRED_BOOLEANS else CALLING_SIM_REQUIRED_BOOLEANS

    fun computeMissingOverrides(
        liveValues: Map<String, Boolean?>,
        required: Map<String, Boolean>,
    ): Map<String, Boolean> = required.filter { (key, expected) -> liveValues[key] != expected }
}
