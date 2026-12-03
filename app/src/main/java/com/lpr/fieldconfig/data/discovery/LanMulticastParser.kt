package com.lpr.fieldconfig.data.discovery

import java.util.Locale

private fun u16(bytes: ByteArray, offset: Int): Int =
    if (offset + 1 >= bytes.size) -1 else (bytes[offset].toInt() and 0xff or (bytes[offset + 1].toInt() and 0xff shl 8))

private fun u32(bytes: ByteArray, offset: Int): Long =
    if (offset + 3 >= bytes.size) -1L else (
        bytes[offset].toLong() and 0xffL or
            (bytes[offset + 1].toLong() and 0xffL shl 8) or
            (bytes[offset + 2].toLong() and 0xffL shl 16) or
            (bytes[offset + 3].toLong() and 0xffL shl 24)
        )

private fun cString(bytes: ByteArray, offset: Int, maxLength: Int): String? {
    if (offset >= bytes.size) return null
    val end = (offset until minOf(bytes.size, offset + maxLength)).firstOrNull { bytes[it] == 0.toByte() }
        ?: minOf(bytes.size, offset + maxLength)
    val value = String(bytes, offset, end - offset, Charsets.UTF_8).trim()
    return value.takeIf { it.isNotBlank() }
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }

/**
 * Defensive parser for the VS/VZ UDP announcement observed in local disassembly and a
 * synthetic Wine-injected packet. It accepts only the known header shape and never treats a
 * multicast datagram as device confirmation; the caller must verify the IP over HTTP.
 */
internal fun parseMulticastAnnouncement(
    raw: ByteArray,
    sourceIPv4: String?,
    group: String,
    atMillis: Long,
): MulticastHint? {
    if (raw.size < 0x2e) return null
    val magic = String(raw, 0, 2, Charsets.US_ASCII)
    if (magic != "VS" && magic != "VZ") return null
    if (u16(raw, 0x04) != 0x0102) return null
    val subtype = u16(raw, 0x06)
    val declaredLength = u16(raw, 0x2c)
    val expected = when (subtype) {
        0x0509 -> 124
        0x050a -> 716
        else -> null
    }
    if (declaredLength != raw.size) return null
    if (expected != null && raw.size != expected) return null

    val port = u16(raw, 0x34)
    if (port !in 1..65535) return null
    val serialLow = u32(raw, 0x14)
    val serialHigh = u32(raw, 0x18)
    val serial = if (serialLow >= 0 && serialHigh >= 0) {
        String.format(Locale.ROOT, "%08x-%08x", serialHigh, serialLow)
    } else null
    val readable = String(raw, Charsets.UTF_8).replace("\u0000", " ").trim()
    return MulticastHint(
        group = group,
        port = port,
        sourceIPv4 = sourceIPv4?.takeIf { it.toIpv4Bytes() != null },
        payloadHex = raw.hex(),
        payloadUtf8 = readable,
        name = cString(raw, 0x38, 64),
        serial = serial,
        atMillis = atMillis,
    )
}
