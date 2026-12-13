package dev.chralpha.pixelxsim.ui.setup

import dev.chralpha.pixelxsim.adb.ResolvedEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ManualPairInputTest {
    @Test
    fun hostPortSplitsAtLastColon() {
        assertEquals(ResolvedEndpoint("192.168.1.5", 41234), parseHostPort("192.168.1.5:41234"))
    }

    @Test
    fun hostPortAcceptsBracketedAndBareIpv6() {
        assertEquals(ResolvedEndpoint("fe80::1", 37000), parseHostPort("[fe80::1]:37000"))
        assertEquals(ResolvedEndpoint("fe80::1", 37000), parseHostPort("fe80::1:37000"))
    }

    @Test
    fun hostPortIgnoresSurroundingWhitespace() {
        assertEquals(ResolvedEndpoint("192.168.1.5", 41234), parseHostPort("  192.168.1.5:41234\n"))
    }

    @Test
    fun hostPortRejectsMissingOrUnusableParts() {
        listOf("", "192.168.1.5", "192.168.1.5:", ":41234", "[]:41234", "host:abc", "host:0", "host:65536", "host:-1")
            .forEach { assertNull(it, parseHostPort(it)) }
        assertEquals(ResolvedEndpoint("host", 65535), parseHostPort("host:65535"))
        assertEquals(ResolvedEndpoint("host", 1), parseHostPort("host:1"))
    }

    @Test
    fun validFormWithoutConnectionLeavesDiscoveryToTheApp() {
        assertEquals(
            ManualPairInput.Valid(ResolvedEndpoint("192.168.1.5", 41234), "123456", null),
            parseManualPair("192.168.1.5:41234", "123456", "  "),
        )
    }

    @Test
    fun validFormCarriesTheConnectionEndpoint() {
        assertEquals(
            ManualPairInput.Valid(
                ResolvedEndpoint("192.168.1.5", 41234),
                "012345",
                ResolvedEndpoint("192.168.1.5", 37215),
            ),
            parseManualPair("192.168.1.5:41234", "012345", "192.168.1.5:37215"),
        )
    }

    @Test
    fun everyInvalidFieldIsReportedAtOnce() {
        assertEquals(
            ManualPairInput.Invalid(
                setOf(ManualPairField.PAIRING_ADDRESS, ManualPairField.CODE, ManualPairField.CONNECTION_ADDRESS),
            ),
            parseManualPair("192.168.1.5", "12345", "192.168.1.5:99999"),
        )
    }

    @Test
    fun codeNeedsExactlySixDigits() {
        listOf("", "12345", "1234567", "12345a").forEach { code ->
            assertEquals(
                code,
                ManualPairInput.Invalid(setOf(ManualPairField.CODE)),
                parseManualPair("192.168.1.5:41234", code, ""),
            )
        }
    }
}
