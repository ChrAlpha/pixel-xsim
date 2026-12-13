package dev.chralpha.pixelxsim.daemon

import android.content.ComponentName
import android.os.Bundle
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

object HiddenApiReflector {
    private val proxies = ConcurrentHashMap<String, Any>()

    fun exemptHiddenApis() {
        runCatching {
            Class
                .forName("org.lsposed.hiddenapibypass.HiddenApiBypass")
                .getMethod("addHiddenApiExemptions", Array<String>::class.java)
                .invoke(null, arrayOf(""))
        }
        runCatching {
            val runtime = Class.forName("dalvik.system.VMRuntime")
            val vm = runtime.getDeclaredMethod("getRuntime").invoke(null)
            runtime
                .getDeclaredMethod("setHiddenApiExemptions", Array<String>::class.java)
                .invoke(vm, arrayOf("L", "I"))
        }
    }

    fun getService(
        name: String,
        interfaceClassName: String,
    ): Any {
        val cached = proxies[name]
        if (cached != null &&
            runCatching {
                invokeCompat(cached, "asBinder")?.let { invokeCompat(it, "isBinderAlive") as Boolean } == true
            }.getOrDefault(false)
        ) {
            return cached
        }
        proxies.remove(name)
        val binder =
            Class
                .forName("android.os.ServiceManager")
                .getDeclaredMethod("getService", String::class.java)
                .invoke(null, name) ?: error("Service $name unavailable")
        val iface = Class.forName(interfaceClassName)

        @Suppress("UNUSED_VARIABLE")
        val checkedInterface = iface
        val stub = Class.forName("$interfaceClassName\$Stub")
        val value =
            stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                ?: error("Unable to proxy $name")
        proxies[name] = value
        return value
    }

    fun invokeCompat(
        target: Any,
        methodName: String,
        vararg args: Any?,
    ): Any? {
        val method =
            target.javaClass.methods.firstOrNull { it.name == methodName && compatible(it.parameterTypes, args) }
                ?: target.javaClass.declaredMethods.firstOrNull {
                    it.name == methodName &&
                        compatible(it.parameterTypes, args)
                }
                ?: error("No compatible $methodName on ${target.javaClass.name}")
        return invoke(method, target, args as Array<Any?>)
    }

    fun invokeFilled(
        target: Any,
        methodName: String,
        callingPackage: String = "com.android.shell",
    ): Any? {
        val method =
            (target.javaClass.methods + target.javaClass.declaredMethods)
                .filter { it.name == methodName && it.parameterTypes.all(::isFillable) }
                .maxByOrNull { it.parameterCount }
                ?: error("No fillable $methodName on ${target.javaClass.name}")
        var strings = 0
        val args: Array<Any?> =
            method.parameterTypes
                .map { type ->
                    when {
                        type == String::class.java -> if (strings++ == 0) callingPackage else null
                        type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType -> true
                        type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType -> 0
                        else -> null
                    }
                }.toTypedArray()
        return invoke(method, target, args)
    }

    fun startInstrumentationCompat(
        am: Any,
        component: ComponentName,
        flags: Int,
        arguments: Bundle,
        watcher: Any?,
        connection: Any?,
        userId: Int,
    ): Boolean {
        val method =
            am.javaClass.methods.firstOrNull {
                it.name == "startInstrumentation" &&
                    it.parameterTypes.firstOrNull() == ComponentName::class.java
            }
                ?: error("startInstrumentation unavailable")
        var ints = 0
        val values =
            method.parameterTypes
                .map { type ->
                    when {
                        type == ComponentName::class.java -> component
                        type == Bundle::class.java -> arguments
                        type.name == "android.app.IInstrumentationWatcher" -> watcher
                        type.name == "android.app.IUiAutomationConnection" -> connection
                        type == Int::class.javaPrimitiveType -> if (ints++ == 0) flags else userId
                        type == Boolean::class.javaPrimitiveType -> false
                        type == Long::class.javaPrimitiveType -> 0L
                        type == String::class.java -> null
                        else -> null
                    }
                }.toTypedArray()
        return invoke(method, am, values) as? Boolean ?: false
    }

    fun getContentProviderExternalCompat(
        am: Any,
        authority: String,
        userId: Int,
        token: Any,
    ): Any? = invokeCompat(am, "getContentProviderExternal", authority, userId, token)

    fun removeContentProviderExternalCompat(
        am: Any,
        authority: String,
        token: Any,
        userId: Int,
    ) {
        runCatching { invokeCompat(am, "removeContentProviderExternal", authority, token, userId) }
    }

    fun callContentProviderCompat(
        provider: Any,
        callingPkg: String,
        authority: String,
        method: String,
        arg: String?,
        extras: Bundle,
    ): Bundle? {
        val contentProvider =
            runCatching { provider.javaClass.getField("provider").get(provider) }.getOrNull() ?: provider
        val attribution =
            runCatching {
                val builder =
                    Class
                        .forName("android.content.AttributionSource\$Builder")
                        .getConstructor(Int::class.javaPrimitiveType)
                        .newInstance(android.system.Os.getuid())
                builder.javaClass.getMethod("setPackageName", String::class.java).invoke(builder, callingPkg)
                builder.javaClass.getMethod("build").invoke(builder)
            }.getOrNull()
        if (attribution != null) {
            runCatching {
                return invokeCompat(
                    contentProvider,
                    "call",
                    callingPkg,
                    authority,
                    method,
                    arg,
                    extras,
                    attribution,
                ) as? Bundle
            }
        }
        return invokeCompat(contentProvider, "call", callingPkg, authority, method, arg, extras) as? Bundle
    }

    fun getPackageUidCompat(
        packageName: String,
        userId: Int,
    ): Int {
        val pm = getService("package", "android.content.pm.IPackageManager")
        return try {
            invokeCompat(pm, "getPackageUid", packageName, 0L, userId) as Int
        } catch (
            _: Throwable,
        ) {
            invokeCompat(pm, "getPackageUid", packageName, 0, userId) as Int
        }
    }

    private fun invoke(
        method: Method,
        receiver: Any?,
        args: Array<out Any?>,
    ): Any? =
        try {
            method.isAccessible = true
            method.invoke(receiver, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }

    private fun compatible(
        types: Array<Class<*>>,
        args: Array<out Any?>,
    ): Boolean =
        types.size == args.size &&
            types.indices.all { i ->
                val arg = args[i] ?: return@all !types[i].isPrimitive
                box(types[i]).isAssignableFrom(arg.javaClass)
            }

    private fun box(type: Class<*>): Class<*> =
        when (type) {
            java.lang.Boolean.TYPE -> java.lang.Boolean::class.java
            java.lang.Integer.TYPE -> java.lang.Integer::class.java
            java.lang.Long.TYPE -> java.lang.Long::class.java
            java.lang.Float.TYPE -> java.lang.Float::class.java
            java.lang.Double.TYPE -> java.lang.Double::class.java
            java.lang.Short.TYPE -> java.lang.Short::class.java
            java.lang.Byte.TYPE -> java.lang.Byte::class.java
            java.lang.Character.TYPE -> java.lang.Character::class.java
            else -> type
        }

    private fun isFillable(type: Class<*>): Boolean =
        type == String::class.java ||
            type == Boolean::class.javaPrimitiveType ||
            type == Boolean::class.javaObjectType ||
            type == Int::class.javaPrimitiveType ||
            type == Int::class.javaObjectType
}
