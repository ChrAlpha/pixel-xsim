package dev.chralpha.pixelxsim.daemon

import android.os.PersistableBundle
import dev.chralpha.pixelxsim.core.model.CarrierConfigSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidTelephonyBackendTest {
    class CarrierConfigLoader {
        var args: List<Any?>? = null

        fun overrideConfig(
            subId: Int,
            config: PersistableBundle?,
            persistent: Boolean,
        ) {
            args = listOf(subId, config, persistent)
        }
    }

    @Test fun onlyExplicitResetPassesNullToTransientOverride() {
        val loader = CarrierConfigLoader()
        val backend = AndroidTelephonyBackend { _, _ -> loader }
        backend.overrideCarrierConfigDirect(42, emptyMap())
        assertTrue(loader.args?.get(1) is PersistableBundle)
        backend.overrideCarrierConfigDirect(42, null)
        assertEquals(listOf(42, null, false), loader.args)
    }

    class VpnManager {
        var args: List<Any>? = null
        var readFails = false
        var writeResult = false

        fun getAppExclusionList(
            userId: Int,
            vpnPackage: String,
        ): List<String> {
            args = listOf(userId, vpnPackage)
            check(!readFails) { "vpn read failed" }
            return listOf("existing")
        }

        fun setAppExclusionList(
            userId: Int,
            vpnPackage: String,
            packages: List<String>,
        ): Boolean {
            args = listOf(userId, vpnPackage, packages)
            return writeResult
        }
    }

    @Test fun vpnContractUsesUserFirstAndPropagatesResults() {
        val manager = VpnManager()
        val backend = AndroidTelephonyBackend { _, _ -> manager }
        assertEquals(listOf("existing"), backend.getGoogleVpnExclusionList(10).getOrThrow())
        assertEquals(listOf(10, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE), manager.args)
        assertEquals(false, backend.setGoogleVpnExclusionList(10, listOf("iwlan")))
        assertEquals(listOf(10, CarrierConfigSpec.VPN_BY_GOOGLE_PACKAGE, listOf("iwlan")), manager.args)
        manager.writeResult = true
        assertEquals(true, backend.setGoogleVpnExclusionList(10, listOf("iwlan")))
        manager.readFails = true
        assertTrue(backend.getGoogleVpnExclusionList(10).isFailure)
    }

    class ServiceState(
        private val roaming: Boolean,
    ) {
        fun getRoaming() = roaming

        fun getDataNetworkType() = 20

        fun getVoiceNetworkType() = 13
    }

    class SignalStrength {
        fun getLevel() = 3
    }

    class Telephony {
        var args: List<Any?>? = null

        fun getServiceStateForSubscriber(
            subId: Int,
            renounceFineLocationAccess: Boolean,
            renounceCoarseLocationAccess: Boolean,
            callingPackage: String,
            callingFeatureId: String?,
        ): ServiceState {
            args =
                listOf(
                    subId,
                    renounceFineLocationAccess,
                    renounceCoarseLocationAccess,
                    callingPackage,
                    callingFeatureId,
                )
            return ServiceState(true)
        }

        fun getSignalStrength(subId: Int) = SignalStrength()
    }

    class LegacyTelephony {
        fun getServiceStateForSubscriber(
            subId: Int,
            callingPackage: String,
            callingFeatureId: String?,
        ) = ServiceState(false)
    }

    /** Android 16: ServiceState by slot. */
    class SlotTelephony {
        var args: List<Any?>? = null

        fun getServiceStateForSlot(
            slotIndex: Int,
            renounceFineLocationAccess: Boolean,
            renounceCoarseLocationAccess: Boolean,
            callingPackage: String,
            callingFeatureId: String?,
        ): ServiceState {
            args =
                listOf(
                    slotIndex,
                    renounceFineLocationAccess,
                    renounceCoarseLocationAccess,
                    callingPackage,
                    callingFeatureId,
                )
            return ServiceState(false)
        }

        fun getSignalStrength(subId: Int) = SignalStrength()
    }

    /** No ServiceState access, but the per-subscription network type calls answer. */
    class TypesOnlyTelephony {
        fun getDataNetworkTypeForSubscriber(
            subId: Int,
            callingPackage: String,
            callingFeatureId: String?,
        ) = 13

        fun getVoiceNetworkTypeForSubscriber(
            subId: Int,
            callingPackage: String,
            callingFeatureId: String?,
        ) = 13
    }

    class DeniedTelephony {
        fun getServiceStateForSubscriber(
            subId: Int,
            callingPackage: String,
            callingFeatureId: String?,
        ): ServiceState = throw SecurityException("denied")

        fun getSignalStrength(subId: Int): SignalStrength = throw SecurityException("denied")
    }

    @Test fun radioStateReadsBySlotOrSubscriptionRenouncesLocationAndFallsBackToUnknown() {
        val telephony = Telephony()
        assertEquals(RadioState(true, 20, 13, 3), AndroidTelephonyBackend { _, _ -> telephony }.readRadioState(7, 1))
        assertEquals(listOf(7, true, true, "com.android.shell", null), telephony.args)
        val slot = SlotTelephony()
        assertEquals(RadioState(false, 20, 13, 3), AndroidTelephonyBackend { _, _ -> slot }.readRadioState(7, 1))
        assertEquals(listOf(1, true, true, "com.android.shell", null), slot.args)
        assertEquals(
            RadioState(false, 20, 13, null),
            AndroidTelephonyBackend { _, _ -> LegacyTelephony() }.readRadioState(7, 1),
        )
        assertEquals(
            RadioState(null, 13, 13, null),
            AndroidTelephonyBackend {
                _,
                _,
                ->
                TypesOnlyTelephony()
            }.readRadioState(7, 1),
        )
        assertEquals(RadioState(), AndroidTelephonyBackend { _, _ -> DeniedTelephony() }.readRadioState(7, 1))
        assertEquals(RadioState(), AndroidTelephonyBackend { _, _ -> error("phone unavailable") }.readRadioState(7, 1))
    }

    class SubscriptionInfo(
        private val id: Int,
        private val carrier: CharSequence?,
    ) {
        fun getSubscriptionId() = id

        fun getSimSlotIndex() = id - 1

        fun getDisplayName(): CharSequence = "Line $id"

        fun getCarrierName() = carrier
    }

    class Subscriptions {
        fun getActiveSubIdList(visibleOnly: Boolean) = intArrayOf(1, 2, 3)

        fun getActiveSubscriptionInfoList(
            callingPackage: String,
            callingFeatureId: String?,
            isForAllProfiles: Boolean,
        ) = listOf(SubscriptionInfo(1, "Roam Co"), SubscriptionInfo(2, " "), SubscriptionInfo(3, null))
    }

    @Test fun activeSubsCarryTheCarrierNameWhenKnown() {
        assertEquals(
            listOf(SubMeta(1, 0, "Line 1", "Roam Co"), SubMeta(2, 1, "Line 2"), SubMeta(3, 2, "Line 3")),
            AndroidTelephonyBackend { _, _ -> Subscriptions() }.getActiveSubs(),
        )
    }
}
