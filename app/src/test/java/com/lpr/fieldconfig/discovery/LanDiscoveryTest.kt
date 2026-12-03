package com.lpr.fieldconfig.discovery

import com.lpr.fieldconfig.data.discovery.DiscoveryConfig
import com.lpr.fieldconfig.data.discovery.Ipv4Network
import com.lpr.fieldconfig.data.discovery.OkHttpDiscoveryProbe
import com.lpr.fieldconfig.data.discovery.discoveryTargets
import com.lpr.fieldconfig.data.discovery.isScannableIpv4
import com.lpr.fieldconfig.data.discovery.parseDiscoveryFirmware
import com.lpr.fieldconfig.data.discovery.parseHardwareInfo
import com.lpr.fieldconfig.data.discovery.parseMulticastAnnouncement
import com.lpr.fieldconfig.data.discovery.isHardwareInfoOk
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanDiscoveryTest {

    @Test
    fun local24TargetsExcludeNetworkBroadcastAndSelf() {
        val targets = discoveryTargets(Ipv4Network("192.168.1.50", 24), listOf("10.0.0.5"))
        assertEquals(254, targets.size)
        assertTrue(targets.contains("192.168.1.1"))
        assertTrue(targets.contains("192.168.1.254"))
        assertTrue(targets.contains("192.168.1.100"))
        assertTrue(targets.contains("10.0.0.5"))
        assertFalse(targets.contains("192.168.1.0"))
        assertFalse(targets.contains("192.168.1.255"))
        assertFalse(targets.contains("192.168.1.50"))
    }

    @Test
    fun onlyPrivateNumericIPv4IsScannable() {
        assertTrue(isScannableIpv4("10.1.2.3"))
        assertTrue(isScannableIpv4("172.16.4.5"))
        assertTrue(isScannableIpv4("192.168.1.100"))
        assertTrue(isScannableIpv4("127.0.0.1"))
        assertFalse(isScannableIpv4("8.8.8.8"))
        assertFalse(isScannableIpv4("camera.local"))
        assertFalse(isScannableIpv4("192.168.01.2"))
    }

    @Test
    fun multicastParserReadsKnownAnnouncementShape() {
        val raw = ByteArray(124)
        "VS".toByteArray(Charsets.US_ASCII).copyInto(raw, 0)
        putU16(raw, 0x04, 0x0102)
        putU16(raw, 0x06, 0x0509)
        putU16(raw, 0x2c, 124)
        putU16(raw, 0x34, 80)
        "CAM-01".toByteArray(Charsets.US_ASCII).copyInto(raw, 0x38)
        putU32(raw, 0x14, 0x11111111L)
        putU32(raw, 0x18, 0x22222222L)

        val hint = parseMulticastAnnouncement(raw, "10.0.0.9", "228.5.6.2", 1_234L)

        assertNotNull(hint)
        assertEquals(80, hint!!.port)
        assertEquals("10.0.0.9", hint.sourceIPv4)
        assertEquals("CAM-01", hint.name)
        assertEquals("22222222-11111111", hint.serial)
        assertEquals(124 * 2, hint.payloadHex.length)
    }

    @Test
    fun multicastParserRejectsMalformedPackets() {
        assertNull(parseMulticastAnnouncement(ByteArray(0), "10.0.0.9", "228.5.6.2", 0L))
        val raw = ByteArray(124)
        "XX".toByteArray(Charsets.US_ASCII).copyInto(raw, 0)
        putU16(raw, 0x04, 0x0102)
        putU16(raw, 0x06, 0x0509)
        putU16(raw, 0x2c, 124)
        putU16(raw, 0x34, 80)
        assertNull(parseMulticastAnnouncement(raw, "10.0.0.9", "228.5.6.2", 0L))
    }

    @Test
    fun hardwareInfoParserReadsRealFirmwareFormat() {
        val body = "OK gethwinfo=00:12:34:56:78:9a^1234abcd-00112233^01^CAM-01^12.1.2.53^2023-10-25 19:02:15^202310250"
        assertTrue(isHardwareInfoOk(body))
        val identity = parseHardwareInfo(body)
        assertNotNull(identity)
        assertEquals("00:12:34:56:78:9a", identity!!.mac)
        assertEquals("1234ABCD-00112233", identity.serialNumber)
        assertEquals("CAM-01", identity.deviceName)
        assertEquals("12.1.2.53", identity.firmware?.text)
        assertEquals("202310250", identity.build)
        assertNull(parseHardwareInfo("OK gethwinfo=broken"))
    }

    @Test
    fun firmwareParserAcceptsKnownShapesOnly() {
        assertEquals("1.2.3.53", parseDiscoveryFirmware("softwareversion:1.2.3.53")?.text)
        assertEquals("2.4.6.8", parseDiscoveryFirmware("{\"firmware\":\"2.4.6.8\"}")?.text)
        assertEquals("3.5.7.9", parseDiscoveryFirmware("<software_version>3.5.7.9</software_version>")?.text)
        assertNull(parseDiscoveryFirmware("<html>200 OK</html>"))
    }

    @Test
    fun httpProbeConfirmsRealFirmwareHardwareInfo() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("OK gethwinfo=00:12:34:56:78:9a^1234abcd-00112233^01^CAM-01^12.1.2.53^2023-10-25 19:02:15^202310250"),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("softwareversion:1.2.3.53"))

            val result = OkHttpDiscoveryProbe().probe(
                host = server.url("/").host,
                port = server.port,
                config = DiscoveryConfig(connectTimeoutMs = 2_000, readTimeoutMs = 2_000, callTimeoutMs = 3_000, seedHosts = emptyList()),
            )

            assertTrue(result.gethwinfoOk)
            assertEquals("CAM-01", parseHardwareInfo(result.gethwinfoBody)?.deviceName)
            assertEquals("12.1.2.53", parseHardwareInfo(result.gethwinfoBody)?.firmware?.text)
            assertEquals("/vb.htm?gethwinfo", server.takeRequest().path)
            assertEquals("/vb.htm?paratest=softwareversion", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun httpProbeDoesNotReadFirmwareWithoutValidFingerprint() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("NG gethwinfo=broken"))

            val result = OkHttpDiscoveryProbe().probe(
                host = server.url("/").host,
                port = server.port,
                config = DiscoveryConfig(connectTimeoutMs = 2_000, readTimeoutMs = 2_000, callTimeoutMs = 3_000, seedHosts = emptyList()),
            )

            assertFalse(result.gethwinfoOk)
            assertNull(result.firmware)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xff).toByte()
        bytes[offset + 1] = ((value shr 8) and 0xff).toByte()
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value and 0xffL).toByte()
        bytes[offset + 1] = ((value shr 8) and 0xffL).toByte()
        bytes[offset + 2] = ((value shr 16) and 0xffL).toByte()
        bytes[offset + 3] = ((value shr 24) and 0xffL).toByte()
    }
}
