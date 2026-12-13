package dev.chralpha.pixelxsim.ui

import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import dev.chralpha.pixelxsim.core.model.DaemonSnapshot
import dev.chralpha.pixelxsim.core.model.ImsTech

sealed interface ProblemReason {
    data object MissingDataForceHome : ProblemReason

    data object MissingCallingCarrierConfig : ProblemReason

    data object AutoDataSwitchOff : ProblemReason

    data object CrossSimOff : ProblemReason

    data object VpnByGoogleBlocksIwlan : ProblemReason

    data class ThirdPartyVpnBlocksIwlan(
        val packageName: String,
    ) : ProblemReason

    data object IwlanNetworkDown : ProblemReason

    data object EpdgTunnelDown : ProblemReason

    data object ImsNotRegistered : ProblemReason

    data object SingleSimOnly : ProblemReason
}

data class DiagnosisBanner(
    val healthy: Boolean,
    val callingSimName: String?,
    val dataSimName: String?,
    val imsTech: ImsTech,
    val problems: List<ProblemReason>,
)

object DiagnosticsSummary {
    fun evaluate(snapshot: DaemonSnapshot): DiagnosisBanner {
        val dataSim = snapshot.subs.firstOrNull { it.isDefaultData }
        val calling = snapshot.subs.filterNot { it.isDefaultData }
        val problems = mutableListOf<ProblemReason>()
        if (dataSim == null || calling.isEmpty()) problems += ProblemReason.SingleSimOnly
        if (dataSim?.forceHomeNetwork == false || dataSim?.missingCarrierConfigKeys?.contains(
                "force_home_network_bool",
            ) == true
        ) {
            problems += ProblemReason.MissingDataForceHome
        }
        calling.forEach { sim ->
            if (sim.missingCarrierConfigKeys.isNotEmpty()) problems += ProblemReason.MissingCallingCarrierConfig
            if (sim.autoDataSwitchEnabled == false) problems += ProblemReason.AutoDataSwitchOff
            if (sim.crossSimEnabled == false) problems += ProblemReason.CrossSimOff
            val tech = ImsTech.fromCode(sim.imsTechCode)
            val healthyIms =
                sim.imsRegistered == true &&
                    when (tech) {
                        ImsTech.LTE, ImsTech.NR, ImsTech.THREE_G -> true
                        ImsTech.WIFI, ImsTech.CROSS_SIM -> sim.iwlan?.epdgConnected != false
                        ImsTech.UNKNOWN -> false
                    }
            if (!healthyIms) {
                if (sim.iwlan?.networkConnected == false) problems += ProblemReason.IwlanNetworkDown
                if (sim.iwlan?.epdgConnected == false) problems += ProblemReason.EpdgTunnelDown
                if (sim.imsRegistered != true || tech == ImsTech.UNKNOWN) problems += ProblemReason.ImsNotRegistered
            }
        }
        val covering = snapshot.vpns.filter { it.coversUid1000 }
        if (covering.any { it.ownerPackage == CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE } &&
            snapshot.vpnByGoogleExcludesIwlan != true
        ) {
            problems += ProblemReason.VpnByGoogleBlocksIwlan
        }
        covering.filter { it.ownerPackage != CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE }.forEach {
            problems += ProblemReason.ThirdPartyVpnBlocksIwlan(it.ownerPackage)
        }
        return DiagnosisBanner(
            healthy = problems.isEmpty(),
            callingSimName = calling.firstOrNull()?.displayName,
            dataSimName = dataSim?.displayName,
            imsTech = ImsTech.fromCode(calling.firstOrNull()?.imsTechCode ?: -1),
            problems = problems.distinct(),
        )
    }
}
