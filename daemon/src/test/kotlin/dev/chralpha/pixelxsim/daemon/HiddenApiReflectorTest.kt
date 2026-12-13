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
}
