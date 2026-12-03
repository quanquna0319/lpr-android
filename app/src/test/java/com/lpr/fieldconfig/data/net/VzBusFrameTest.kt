package com.lpr.fieldconfig.data.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VzBusFrameTest {
    @Test
    fun encodeUsesExactMagicBigEndianLengthAndUnmodifiedPayload() {
        val payload = byteArrayOf(0x7B, 0x22, 0xE7.toByte(), 0x94.toByte(), 0xA8.toByte(), 0x22, 0x3A, 0x31, 0x7D)

        val frame = VzBusFrame.encode(payload)

        assertEquals(VzBusFrame.HEADER_SIZE + payload.size, frame.size)
        assertArrayEquals(
            byteArrayOf(0x56, 0x5A, 0, 0, 0, 0, 0, payload.size.toByte()),
            frame.copyOfRange(0, VzBusFrame.HEADER_SIZE),
        )
        assertArrayEquals(payload, frame.copyOfRange(VzBusFrame.HEADER_SIZE, frame.size))
        assertEquals(payload.size, VzBusFrame.payloadLength(frame.copyOfRange(0, VzBusFrame.HEADER_SIZE)))
    }

    @Test
    fun encodeAndPayloadLengthRoundTripBoundarySizes() {
        for (size in listOf(0, 1, 255, 256, 65_535, 65_536, VzBusFrame.MAX_PAYLOAD)) {
            val payload = ByteArray(size) { (it % 251).toByte() }

            val frame = VzBusFrame.encode(payload)

            assertEquals(size, VzBusFrame.payloadLength(frame.copyOfRange(0, VzBusFrame.HEADER_SIZE)))
            assertArrayEquals(payload, frame.copyOfRange(VzBusFrame.HEADER_SIZE, frame.size))
        }

        assertArrayEquals(
            byteArrayOf(0x56, 0x5A, 0, 0, 0, 0x07, 0xD0.toByte(), 0),
            VzBusFrame.encode(ByteArray(VzBusFrame.MAX_PAYLOAD)).copyOfRange(0, VzBusFrame.HEADER_SIZE),
        )
    }

    @Test
    fun encodeRejectsPayloadOneByteOverLimit() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            VzBusFrame.encode(ByteArray(VzBusFrame.MAX_PAYLOAD + 1))
        }

        assertEquals("BUS payload exceeds 0x7d000", error.message)
    }

    @Test
    fun payloadLengthRequiresExactlyEightHeaderBytes() {
        for (size in listOf(0, VzBusFrame.HEADER_SIZE - 1, VzBusFrame.HEADER_SIZE + 1)) {
            val error = assertThrows(IllegalArgumentException::class.java) {
                VzBusFrame.payloadLength(ByteArray(size))
            }
            assertEquals("BUS header must be 8 bytes", error.message)
        }
    }

    @Test
    fun payloadLengthRejectsEveryInvalidMagicByte() {
        for (index in 0..3) {
            val header = byteArrayOf(0x56, 0x5A, 0, 0, 0, 0, 0, 1)
            header[index] = 0x01

            val error = assertThrows(ProtocolException::class.java) {
                VzBusFrame.payloadLength(header)
            }

            assertEquals("设备返回了无效的 BUS 帧头", error.message)
        }
    }

    @Test
    fun payloadLengthRejectsUnsignedLengthsAboveProtocolLimit() {
        for (length in listOf(VzBusFrame.MAX_PAYLOAD + 1, 0x80000000.toInt(), -1)) {
            val header = byteArrayOf(
                0x56,
                0x5A,
                0,
                0,
                (length ushr 24).toByte(),
                (length ushr 16).toByte(),
                (length ushr 8).toByte(),
                length.toByte(),
            )

            val error = assertThrows(ProtocolException::class.java) {
                VzBusFrame.payloadLength(header)
            }

            assertEquals("设备 BUS 帧超过协议上限", error.message)
        }
    }
}
