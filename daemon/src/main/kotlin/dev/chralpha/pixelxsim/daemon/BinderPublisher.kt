package dev.chralpha.pixelxsim.daemon

import android.os.Bundle
import android.os.IBinder

class BinderPublisher(
    private val pkg: String,
    private val userId: Int,
) {
    fun publish(
        am: Any,
        daemonBinder: IBinder,
        token: IBinder,
    ): IBinder? {
        runCatching {
            HiddenApiReflector.invokeCompat(
                HiddenApiReflector.getService("device_idle", "android.os.IDeviceIdleController"),
                "addPowerSaveTempWhitelistApp",
                pkg,
                30_000L,
                userId,
                316,
                "shell",
            )
        }
        val authority = pkg + XsimContracts.BINDER_PROVIDER_AUTHORITY_SUFFIX
        val provider = HiddenApiReflector.getContentProviderExternalCompat(am, authority, userId, token) ?: return null
        try {
            val extras = Bundle().apply { putBinder(XsimContracts.EXTRA_DAEMON_BINDER, daemonBinder) }
            val reply =
                HiddenApiReflector.callContentProviderCompat(
                    provider,
                    "com.android.shell",
                    authority,
                    XsimContracts.BINDER_METHOD_DELIVER,
                    null,
                    extras,
                )
            return reply?.getBinder(XsimContracts.EXTRA_CLIENT_TOKEN_BINDER)?.also { binder ->
                binder.linkToDeath(IBinder.DeathRecipient {}, 0)
            }
        } finally {
            runCatching { HiddenApiReflector.removeContentProviderExternalCompat(am, authority, token, userId) }
        }
    }
}
