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
}
