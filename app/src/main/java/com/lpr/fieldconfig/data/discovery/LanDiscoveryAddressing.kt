package com.lpr.fieldconfig.data.discovery

import com.lpr.fieldconfig.domain.FirmwareVersion

private val IPV4 = Regex("^(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})\\.(?:0|[1-9][0-9]{0,2})$")

/** Strict numeric IPv4 parsing: no DNS, no leading zeros, no hostname fallback. */
internal fun String.toIpv4Bytes(): IntArray? {
    if (!IPV4.matches(this)) return null
    val parts = split('.').map { it.toInt() }
    return if (parts.all { it in 0..255 }) parts.toIntArray() else null
}

internal fun IntArray.toIpv4String(): String = joinToString(".")

internal fun isScannableIpv4(host: String): Boolean {
    val b = host.toIpv4Bytes() ?: return false
    return when {
        b[0] == 10 -> true
        b[0] == 172 && b[1] in 16..31 -> true
        b[0] == 192 && b[1] == 168 -> true
        b[0] == 169 && b[1] == 254 -> true
        b[0] == 127 -> true // loopback is needed for localhost integration tests
        else -> false
    }
}

/** Enumerates host addresses in the local /24 plus explicit seeds, without DNS. */
internal fun discoveryTargets(network: Ipv4Network?, seedHosts: List<String>): List<String> {
    val result = LinkedHashSet<String>()
    if (network != null) {
        val bytes = network.localIPv4.toIpv4Bytes()
        if (bytes != null) {
            val prefix = "${bytes[0]}.${bytes[1]}.${bytes[2]}"
            (1..254).forEach { last ->
                val candidate = "$prefix.$last"
                if (candidate != network.localIPv4 && isScannableIpv4(candidate)) result += candidate
            }
        }
    }
    seedHosts.forEach { host ->
        val trimmed = host.trim()
        if (trimmed.isNotBlank() && isScannableIpv4(trimmed)) result += trimmed
    }
    return result.toList()
}

/**
 * Parses the firmware strings observed from /vb.htm?paratest=softwareversion.
 * Never invents a version from an HTTP 200 or from an unrelated field.
 */
internal fun parseDiscoveryFirmware(body: String): FirmwareVersion? {
    val direct = Regex("(?i)(?:softwareversion|software_version|firmware|version)\\s*[:=]\\s*(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)")
        .find(body)?.groupValues
    if (direct != null) {
        return FirmwareVersion(direct[1].toInt(), direct[2].toInt(), direct[3].toInt(), direct[4].toInt())
    }
    val quoted = Regex("\"(?:softwareversion|software_version|firmware|firmwareversion|version)\"\\s*:\\s*\"(\\d+\\.\\d+\\.\\d+\\.\\d+)\"", RegexOption.IGNORE_CASE)
        .find(body)?.groupValues?.getOrNull(1)
        ?: Regex("<(?:software_version|firmware|version)>\\s*(\\d+\\.\\d+\\.\\d+\\.\\d+)\\s*</", RegexOption.IGNORE_CASE)
            .find(body)?.groupValues?.getOrNull(1)
    val match = quoted?.let { Regex("(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)").find(it) }
    return match?.let { FirmwareVersion(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt(), it.groupValues[4].toInt()) }
}
