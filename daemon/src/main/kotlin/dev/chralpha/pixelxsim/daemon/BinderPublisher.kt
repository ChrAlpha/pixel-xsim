package dev.chralpha.pixelxsim.daemon

import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import dev.chralpha.pixelxsim.core.model.StatusAlert
import dev.chralpha.pixelxsim.core.model.StatusJsonCodec

class BinderPublisher(
    private val pkg: String,
    private val userId: Int,
) : ControlStore {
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
        val extras = Bundle().apply { putBinder(XsimContracts.EXTRA_DAEMON_BINDER, daemonBinder) }
        return call(am, token, XsimContracts.BINDER_METHOD_DELIVER, null, extras)
            ?.getBinder(XsimContracts.EXTRA_CLIENT_TOKEN_BINDER)
            ?.also { binder -> binder.linkToDeath(IBinder.DeathRecipient {}, 0) }
    }

    override fun load(): String? = control(null)

    override fun save(value: String) {
        check(control(value) == value) { "Control state save failed" }
    }

    /** Hands a backup-calling alert to the app, which posts the notification. */
    fun alert(alert: StatusAlert) {
        callApp(XsimContracts.BINDER_METHOD_ALERT, StatusJsonCodec.encodeAlert(alert))
    }

    private fun control(value: String?): String? {
        val reply = callApp(XsimContracts.BINDER_METHOD_CONTROL, value)
        check(reply != null && reply.containsKey(XsimContracts.EXTRA_CONTROL_STATE)) { "Control state unavailable" }
        return reply.getString(XsimContracts.EXTRA_CONTROL_STATE)
    }

    /** Calls the app provider as the daemon itself, also while serving an incoming app Binder call. */
    private fun callApp(
        method: String,
        arg: String?,
    ): Bundle? {
        val identity = Binder.clearCallingIdentity()
        try {
            val am = HiddenApiReflector.getService("activity", "android.app.IActivityManager")
            return call(am, Binder(), method, arg, Bundle())
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    private fun call(
        am: Any,
        token: IBinder,
        method: String,
        arg: String?,
        extras: Bundle,
    ): Bundle? {
        val authority = pkg + XsimContracts.BINDER_PROVIDER_AUTHORITY_SUFFIX
        val provider = HiddenApiReflector.getContentProviderExternalCompat(am, authority, userId, token) ?: return null
        try {
            return HiddenApiReflector.callContentProviderCompat(
                provider,
                "com.android.shell",
                authority,
                method,
                arg,
                extras,
            )
        } finally {
            runCatching { HiddenApiReflector.removeContentProviderExternalCompat(am, authority, token, userId) }
        }
    }
}
