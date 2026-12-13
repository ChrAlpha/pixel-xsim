package dev.chralpha.pixelxsim.ui

object PermissionPolicy {
    fun requiredLocalNetworkPermission(sdkInt: Int): String? =
        when {
            sdkInt >= 37 -> "android.permission.ACCESS_LOCAL_NETWORK"
            sdkInt == 36 -> "android.permission.NEARBY_WIFI_DEVICES"
            else -> null
        }

    fun requiredPermissions(sdkInt: Int): List<String> =
        listOfNotNull(
            requiredLocalNetworkPermission(sdkInt),
            "android.permission.POST_NOTIFICATIONS".takeIf { requiresNotificationPermission(sdkInt) },
        )

    fun missingPermissions(
        sdkInt: Int,
        isGranted: (String) -> Boolean,
    ): List<String> = requiredPermissions(sdkInt).filterNot(isGranted)

    fun hasLocalNetworkPermission(
        sdkInt: Int,
        isGranted: (String) -> Boolean,
    ): Boolean = requiredLocalNetworkPermission(sdkInt)?.let(isGranted) ?: true

    fun hasNotificationPermission(
        sdkInt: Int,
        isGranted: (String) -> Boolean,
    ): Boolean = !requiresNotificationPermission(sdkInt) || isGranted("android.permission.POST_NOTIFICATIONS")

    fun requiresNotificationPermission(sdkInt: Int): Boolean = sdkInt >= 33
}
