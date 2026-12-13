package dev.chralpha.pixelxsim.broker

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BrokerBundleCodecTest {
    @Test
    fun stripsControlKeysAndPreservesPersistableValues() {
        val source =
            mapOf(
                "bool" to true,
                "int" to 5,
                "long" to 9L,
                "double" to 2.5,
                "string" to "value",
                "bools" to booleanArrayOf(true, false),
                "ints" to intArrayOf(1, 2),
                "longs" to longArrayOf(3L, 4L),
                "strings" to arrayOf("a", "b"),
                "xsim_control" to "secret",
                "unsupported" to Any(),
            )

        val result = BrokerBundleCodec.toPersistableValues(source)

        assertEquals(true, result["bool"])
        assertEquals(5, result["int"])
        assertEquals(9L, result["long"])
        assertEquals(2.5, result["double"])
        assertEquals("value", result["string"])
        assertArrayEquals(booleanArrayOf(true, false), result["bools"] as BooleanArray)
        assertArrayEquals(intArrayOf(1, 2), result["ints"] as IntArray)
        assertArrayEquals(longArrayOf(3L, 4L), result["longs"] as LongArray)
        assertArrayEquals(arrayOf("a", "b"), result["strings"] as Array<*>)
        assertFalse(result.containsKey("xsim_control"))
        assertFalse(result.containsKey("unsupported"))
    }
}
