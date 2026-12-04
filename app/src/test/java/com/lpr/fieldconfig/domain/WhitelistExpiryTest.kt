package com.lpr.fieldconfig.domain

import com.lpr.fieldconfig.data.WhitelistEntry
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhitelistExpiryTest {
    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val today: LocalDate = LocalDate.of(2026, 12, 4)
    private val nowMillis: Long = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun endOfDayMillis(date: LocalDate): Long =
        date.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `no expiry is permanent`() {
        assertEquals(WhitelistExpiryStatus.PERMANENT, WhitelistExpiry.status(null, nowMillis, zone))
    }

    @Test
    fun `past expiry is expired`() {
        val expiry = endOfDayMillis(today.minusDays(1))
        assertEquals(WhitelistExpiryStatus.EXPIRED, WhitelistExpiry.status(expiry, nowMillis, zone))
        assertTrue(WhitelistExpiry.isExpired(expiry, nowMillis))
    }

    @Test
    fun `expiry within seven days is expiring soon`() {
        val expiry = endOfDayMillis(today.plusDays(3))
        assertEquals(WhitelistExpiryStatus.EXPIRING_SOON, WhitelistExpiry.status(expiry, nowMillis, zone))
        assertEquals(3L, WhitelistExpiry.daysRemaining(expiry, nowMillis, zone))
    }

    @Test
    fun `expiry far ahead is valid`() {
        val expiry = endOfDayMillis(today.plusDays(30))
        assertEquals(WhitelistExpiryStatus.VALID, WhitelistExpiry.status(expiry, nowMillis, zone))
    }

    @Test
    fun `slider days round trip`() {
        val expiry = WhitelistExpiry.expiryMillisForDays(30, nowMillis, zone)
        assertEquals(endOfDayMillis(today.plusDays(30)), expiry)
        assertEquals(30, WhitelistExpiry.sliderDaysForExpiry(expiry, nowMillis, zone))
    }

    @Test
    fun `slider days are clamped to range`() {
        val expiry = WhitelistExpiry.expiryMillisForDays(10_000, nowMillis, zone)
        assertEquals(endOfDayMillis(today.plusDays(WhitelistExpiry.MAX_SLIDER_DAYS.toLong())), expiry)
        assertEquals(WhitelistExpiry.DEFAULT_SLIDER_DAYS, WhitelistExpiry.sliderDaysForExpiry(null, nowMillis, zone))
    }

    @Test
    fun `active lookup requires enabled and unexpired`() {
        val active = WhitelistEntry(plate = "京A12345", expiresAt = endOfDayMillis(today.plusDays(10)))
        val expired = WhitelistEntry(plate = "京B12345", expiresAt = endOfDayMillis(today.minusDays(1)))
        val disabled = WhitelistEntry(plate = "京C12345", enabled = false)
        val entries = listOf(active, expired, disabled)

        assertEquals(active, WhitelistExpiry.findActiveEntry(entries, "京a12345", nowMillis))
        assertNull(WhitelistExpiry.findActiveEntry(entries, "京B12345", nowMillis))
        assertNull(WhitelistExpiry.findActiveEntry(entries, "京C12345", nowMillis))
        assertNull(WhitelistExpiry.findActiveEntry(entries, "京D12345", nowMillis))
        // 过期/停用记录仍能被 findEntry 找到，供详情页给出准确提示。
        assertEquals(expired, WhitelistExpiry.findEntry(entries, "京B12345"))
        assertEquals(disabled, WhitelistExpiry.findEntry(entries, "京C12345"))
    }
}
