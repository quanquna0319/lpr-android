package com.lpr.fieldconfig.data.discovery

import com.lpr.fieldconfig.domain.FirmwareVersion

private val HARDWARE_INFO_RE = Regex(
    "(?i)^\\s*OK\\s+gethwinfo=([^\\r\\n]*)$"
)
private val FIRMWARE_IN_HWINFO_RE = Regex(
    "\\^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\^"
)

data class HardwareIdentity(
    val mac: String?,
    val serialNumber: String?,
    val deviceName: String?,
    val firmware: FirmwareVersion?,
    val build: String?,
)

/**
 * Parse the camera firmware's real hardware fingerprint response:
 * `OK gethwinfo=aa:bb:cc:dd:ee:ff^hhhhhhhh-llllllll^nn^name^v.v.v.v^datetime^build`
 * The app must accept this exact format; legacy `OK=` responses remain accepted for compatibility.
 */
fun parseHardwareInfo(body: String?): HardwareIdentity? {
    val raw = body?.trim().orEmpty()
    if (raw.isEmpty()) return null

    val match = HARDWARE_INFO_RE.find(raw)
    val payload = match?.groupValues?.get(1)?.trim().orEmpty()
    if (match == null || payload.isEmpty()) return null

    val parts = payload.split("^")
    if (parts.size < 2) return null
    val mac = parts.getOrNull(0)?.takeIf { it.matches(Regex("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}")) }
    val serial = parts.getOrNull(1)?.takeIf { it.matches(Regex("(?i)[0-9a-f]{8}-[0-9a-f]{8}")) }
        ?.uppercase()
    val name = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
    val firmware = FIRMWARE_IN_HWINFO_RE.find(payload)?.let {
        FirmwareVersion(
            major = it.groupValues[1].toIntOrNull() ?: 0,
            minor = it.groupValues[2].toIntOrNull() ?: 0,
            patch = it.groupValues[3].toIntOrNull() ?: 0,
            build = it.groupValues[4].toIntOrNull() ?: 0,
        )
    }
    val build = parts.getOrNull(6)?.takeIf { it.isNotBlank() }

    return HardwareIdentity(mac, serial, name, firmware, build)
}

/** True for both the real firmware format and legacy OK= responses. */
fun isHardwareInfoOk(body: String?): Boolean {
    val raw = body?.trim().orEmpty()
    return raw.startsWith("OK gethwinfo=", ignoreCase = true) ||
        raw.startsWith("OK=", ignoreCase = true)
}
