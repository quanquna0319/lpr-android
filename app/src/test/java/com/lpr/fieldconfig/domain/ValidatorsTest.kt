package com.lpr.fieldconfig.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatorsTest {
    @Test
    fun ipv4AcceptsOnlyUnambiguousFourOctetAddresses() {
        assertTrue(Validators.ipv4("0.0.0.0").isValid)
        assertTrue(Validators.ipv4("255.255.255.255").isValid)
        assertTrue(Validators.ipv4("192.0.2.10").isValid)

        val leadingZero = Validators.ipv4("192.000.2.10")
        assertFalse(leadingZero.isValid)
        assertEquals(
            ValidationCode.LEADING_ZERO,
            (leadingZero as ValidationResult.Invalid).issues.single().code,
        )
        assertEquals(
            ValidationCode.MALFORMED,
            (Validators.ipv4("192.0.2") as ValidationResult.Invalid).issues.single().code,
        )
        assertEquals(
            ValidationCode.OUT_OF_RANGE,
            (Validators.ipv4("256.0.2.10") as ValidationResult.Invalid).issues.single().code,
        )
    }

    @Test
    fun portDnsAndNetmaskUseTypedFailures() {
        assertTrue(Validators.port("1").isValid)
        assertTrue(Validators.port("65535").isValid)
        assertFalse(Validators.port("0").isValid)
        assertFalse(Validators.port("65536").isValid)
        assertFalse(Validators.port("not-a-port").isValid)

        assertTrue(Validators.dns("").isValid)
        assertTrue(Validators.dns("192.0.2.53").isValid)
        assertEquals(
            ValidationField.DNS,
            (Validators.dns("192.0.2.999") as ValidationResult.Invalid).issues.single().field,
        )
        assertTrue(Validators.netmask("255.255.255.0").isValid)
        assertFalse(Validators.netmask("255.0.255.0").isValid)
    }

    @Test
    fun gatewayMustShareTheValidatedSubnet() {
        assertTrue(Validators.gatewaySameSubnet("192.0.2.10", "255.255.255.0", "192.0.2.1").isValid)
        val mismatch = Validators.gatewaySameSubnet("192.0.2.10", "255.255.255.0", "192.0.3.1")
        assertEquals(
            ValidationCode.NOT_IN_SUBNET,
            (mismatch as ValidationResult.Invalid).issues.single().code,
        )
        assertFalse(Validators.gatewaySameSubnet("192.0.2.10", "255.255.255.0", "192.0.03.1").isValid)
    }

    @Test
    fun plateRejectsBadLengthDelimitersWhitespaceAndFormulas() {
        assertTrue(Validators.plate("示A12345").isValid)
        assertTrue(Validators.plate("示A123456").isValid)
        assertFalse(Validators.plate("A12345").isValid)
        assertFalse(Validators.plate("示A1234567").isValid)
        assertEquals(
            ValidationCode.FORBIDDEN_CHARACTER,
            (Validators.plate("示A,2345") as ValidationResult.Invalid).issues.single().code,
        )
        assertEquals(
            ValidationCode.FORBIDDEN_CHARACTER,
            (Validators.plate("示A 2345") as ValidationResult.Invalid).issues.single().code,
        )
        assertEquals(
            ValidationCode.FORMULA_INJECTION,
            (Validators.plate("=A12345") as ValidationResult.Invalid).issues.single().code,
        )
        assertEquals(
            ValidationCode.FORMULA_INJECTION,
            (Validators.plate("-A12345") as ValidationResult.Invalid).issues.single().code,
        )
    }

    @Test
    fun plateNormalizationTrimsAndUppercaseWithoutLocaleDependence() {
        assertEquals("示A12345", Validators.normalizePlate("  示a12345  "))
        assertEquals("ABC123", Validators.normalizePlate("abc123"))
    }

    @Test
    fun timeBitrateOsdAndRuleRangesAreEnforced() {
        assertTrue(Validators.timeRange("00:00:00", "23:59:59").isValid)
        assertEquals(
            ValidationCode.START_AFTER_END,
            (Validators.timeRange("23:00:00", "01:00:00") as ValidationResult.Invalid).issues.single().code,
        )
        assertFalse(Validators.timeRange("24:00:00", "23:59:59").isValid)
        assertFalse(Validators.timeRange("00:60:00", "23:59:59").isValid)

        assertTrue(Validators.bitrate(512, BitrateMode.CBR).isValid)
        assertTrue(Validators.bitrate(4999, BitrateMode.CBR).isValid)
        assertFalse(Validators.bitrate(511, BitrateMode.CBR).isValid)
        assertTrue(Validators.bitrate(100, BitrateMode.VBR).isValid)
        assertFalse(Validators.bitrate(4096, BitrateMode.VBR).isValid)

        assertTrue(Validators.osdCoordinate(0).isValid)
        assertTrue(Validators.osdCoordinate(100).isValid)
        assertFalse(Validators.osdCoordinate(-1).isValid)
        assertFalse(Validators.osdCoordinate(101).isValid)

        assertTrue(Validators.rule("入口", 40, 300, 0).isValid)
        assertTrue(Validators.rule("入口", 40, 300, 255).isValid)
        val invalid = Validators.rule("", 0, -1, 256) as ValidationResult.Invalid
        assertTrue(invalid.issues.any { it.field == ValidationField.RULE_NAME })
        assertTrue(invalid.issues.any { it.code == ValidationCode.MIN_GREATER_THAN_MAX })
        assertTrue(invalid.issues.any { it.field == ValidationField.TRIGGER_GAP })
    }
}
