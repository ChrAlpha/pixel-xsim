package dev.chralpha.pixelxsim.ui

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionPolicyTest {
    @Test
    fun localNetworkPermissionTracksAndroidVersions() {
        for (sdk in 31..35) assertEquals(null, PermissionPolicy.requiredLocalNetworkPermission(sdk))
        assertEquals(Manifest.permission.NEARBY_WIFI_DEVICES, PermissionPolicy.requiredLocalNetworkPermission(36))
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", PermissionPolicy.requiredLocalNetworkPermission(37))
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", PermissionPolicy.requiredLocalNetworkPermission(38))
    }

    @Test
    fun notificationsRequireRuntimePermissionFromAndroid13() {
        assertFalse(PermissionPolicy.requiresNotificationPermission(32))
        assertTrue(PermissionPolicy.requiresNotificationPermission(33))
        assertTrue(PermissionPolicy.requiresNotificationPermission(37))
    }

    @Test
    fun permissionMatrixAcrossSupportedAndroidVersions() {
        for (sdk in 31..38) {
            val local = PermissionPolicy.requiredLocalNetworkPermission(sdk)
            val notification = "android.permission.POST_NOTIFICATIONS"
            val expected = listOfNotNull(local, notification.takeIf { sdk >= 33 })
            assertEquals(expected, PermissionPolicy.requiredPermissions(sdk))
            assertEquals(expected, PermissionPolicy.missingPermissions(sdk) { false })
            assertEquals(emptyList<String>(), PermissionPolicy.missingPermissions(sdk) { true })
            assertEquals(local == null, PermissionPolicy.hasLocalNetworkPermission(sdk) { false })
            assertEquals(sdk < 33, PermissionPolicy.hasNotificationPermission(sdk) { false })
            assertTrue(PermissionPolicy.hasLocalNetworkPermission(sdk) { true })
            assertTrue(PermissionPolicy.hasNotificationPermission(sdk) { true })
            assertEquals(listOfNotNull(local), PermissionPolicy.missingPermissions(sdk) { it == notification })
            assertTrue(PermissionPolicy.hasNotificationPermission(sdk) { it == notification })
            assertEquals(local == null, PermissionPolicy.hasLocalNetworkPermission(sdk) { it == notification })
            assertTrue(PermissionPolicy.hasLocalNetworkPermission(sdk) { it == local })
            assertEquals(sdk < 33, PermissionPolicy.hasNotificationPermission(sdk) { it == local })
        }
    }
}
