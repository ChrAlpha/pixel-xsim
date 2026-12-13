package dev.chralpha.pixelxsim.ui

object PermissionPolicy {
    fun requiredLocalNetworkPermission(sdkInt: Int): String? =
        when {
            sdkInt >= 37 -> "android.permission.ACCESS_LOCAL_NETWORK"
            sdkInt == 36 -> "android.permission.NEARBY_WIFI_DEVICES"
            else -> null
        }

    fun requiresNotificationPermission(sdkInt: Int): Boolean = sdkInt >= 33
}
