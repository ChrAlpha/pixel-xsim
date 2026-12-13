package dev.chralpha.pixelxsim.daemon

import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenApiReflectorTest {
    class Subject {
        fun value(value: Int): String = "int:$value"

        fun value(value: String): String = "string:$value"

        fun fail(): String = error("cause")

        fun filled(
            pkg: String,
            enabled: Boolean,
            user: Int,
        ): String = "$pkg:$enabled:$user"
    }

    @Test fun matchesPrimitiveAndBoxedArguments() {
        assertEquals("int:7", HiddenApiReflector.invokeCompat(Subject(), "value", 7))
        assertEquals("string:x", HiddenApiReflector.invokeCompat(Subject(), "value", "x"))
    }

    @Test fun unwrapsInvocationTargetException() {
        val error = runCatching { HiddenApiReflector.invokeCompat(Subject(), "fail") }.exceptionOrNull()
        assertEquals("cause", error?.message)
    }

    @Test fun fillsVersionDependentArguments() {
        assertEquals("com.android.shell:true:0", HiddenApiReflector.invokeFilled(Subject(), "filled"))
    }

    class ActivityManager {
        var acquired: List<Any>? = null
        var released: List<Any>? = null

        fun getContentProviderExternal(
            name: String,
            userId: Int,
            token: Any,
            tag: String,
        ): Any {
            acquired = listOf(name, userId, token, tag)
            return token
        }

        fun removeContentProviderExternalAsUser(
            name: String,
            token: Any,
            userId: Int,
        ) {
            released = listOf(name, token, userId)
        }
    }

    class LegacyActivityManager {
        var released = false

        fun getContentProviderExternal(
            name: String,
            userId: Int,
            token: Any,
        ): Any = token

        fun removeContentProviderExternal(
            name: String,
            token: Any,
        ) {
            released = true
        }
    }

    class Attribution

    class Provider {
        var arguments: List<Any?>? = null

        fun call(
            source: Attribution,
            authority: String,
            method: String,
            arg: String?,
            extras: android.os.Bundle,
        ): android.os.Bundle {
            arguments = listOf(source, authority, method, arg, extras)
            return extras
        }
    }

    class Holder(
        @JvmField val provider: Provider,
    )

    class FeatureProvider {
        var arguments: List<Any?>? = null

        fun call(
            pkg: String,
            feature: String?,
            authority: String,
            method: String,
            arg: String?,
            extras: android.os.Bundle,
        ): android.os.Bundle {
            arguments = listOf(pkg, feature, authority, method, arg, extras)
            return extras
        }
    }

    class LegacyProvider {
        var arguments: List<Any?>? = null

        fun call(
            pkg: String,
            authority: String,
            method: String,
            arg: String?,
            extras: android.os.Bundle,
        ): android.os.Bundle {
            arguments = listOf(pkg, authority, method, arg, extras)
            return extras
        }
    }

    @Test fun externalProviderAcquisitionAndReleaseMatchAndroidContracts() {
        val am = ActivityManager()
        val token = Any()
        assertEquals(token, HiddenApiReflector.getContentProviderExternalCompat(am, "authority", 10, token))
        assertEquals(listOf("authority", 10, token, "authority"), am.acquired)
        HiddenApiReflector.removeContentProviderExternalCompat(am, "authority", token, 10)
        assertEquals(listOf("authority", token, 10), am.released)
        val legacy = LegacyActivityManager()
        assertEquals(token, HiddenApiReflector.getContentProviderExternalCompat(legacy, "authority", 10, token))
        HiddenApiReflector.removeContentProviderExternalCompat(legacy, "authority", token, 10)
        assertEquals(true, legacy.released)
    }

    @Test fun attributionIsFirstArgumentAndHolderIsUnwrapped() {
        val provider = Provider()
        val attribution = Attribution()
        val extras = android.os.Bundle()
        assertEquals(
            extras,
            HiddenApiReflector.callContentProviderCompat(
                Holder(provider),
                "shell",
                "authority",
                "deliver",
                null,
                extras,
                attribution,
            ),
        )
        assertEquals(listOf(attribution, "authority", "deliver", null, extras), provider.arguments)
    }

    @Test fun olderProviderContractsPreserveAuthorityAndFeatureOrder() {
        val feature = FeatureProvider()
        val extras = android.os.Bundle()
        HiddenApiReflector.callContentProviderCompat(feature, "shell", "authority", "deliver", "arg", extras, null)
        assertEquals(listOf("shell", null, "authority", "deliver", "arg", extras), feature.arguments)
        val legacy = LegacyProvider()
        HiddenApiReflector.callContentProviderCompat(legacy, "shell", "authority", "deliver", "arg", extras, null)
        assertEquals(listOf("shell", "authority", "deliver", "arg", extras), legacy.arguments)
    }
}
