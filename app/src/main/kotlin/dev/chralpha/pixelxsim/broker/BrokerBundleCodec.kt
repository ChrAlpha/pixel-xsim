package dev.chralpha.pixelxsim.broker

import android.os.Bundle
import android.os.PersistableBundle

object BrokerBundleCodec {
    @Suppress("DEPRECATION")
    fun toPersistableBundle(source: Bundle): PersistableBundle =
        PersistableBundle().apply {
            toPersistableValues(source.keySet().associateWith(source::get)).forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Double -> putDouble(key, value)
                    is String -> putString(key, value)
                    is BooleanArray -> putBooleanArray(key, value)
                    is IntArray -> putIntArray(key, value)
                    is LongArray -> putLongArray(key, value)
                    is Array<*> -> putStringArray(key, value.filterIsInstance<String>().toTypedArray())
                }
            }
        }

    fun toPersistableValues(source: Map<String, Any?>): Map<String, Any> =
        buildMap {
            for ((key, value) in source) {
                if (key.startsWith("xsim_")) continue
                when (value) {
                    is Boolean, is Int, is Long, is Double, is String,
                    is BooleanArray, is IntArray, is LongArray,
                    -> put(key, value)
                    is Array<*> ->
                        if (value.all { it is String }) {
                            put(
                                key,
                                value.filterIsInstance<String>().toTypedArray(),
                            )
                        }
                }
            }
        }
}
