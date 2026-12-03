package com.lpr.fieldconfig.data.discovery

import android.net.Network
import com.lpr.fieldconfig.domain.FirmwareVersion

/** Active local IPv4 link used as the basis for a /24 HTTP fingerprint scan. */
data class Ipv4Network(
    val localIPv4: String,
    val prefixLength: Int,
    val interfaceName: String? = null,
    val network: Network? = null,
)

enum class DiscoveryConfidence {
    CONFIRMED,
    INFERRED,
}

/** Evidence is kept explicit so the UI never promotes an inference into a confirmation. */
sealed interface DiscoveryEvidence {
    data class HardwareInfoOk(
        val httpStatus: Int,
        val body: String,
        val setCookiePresent: Boolean,
        val atMillis: Long,
    ) : DiscoveryEvidence

    data class Firmware(
        val version: FirmwareVersion,
        val body: String,
        val atMillis: Long,
    ) : DiscoveryEvidence

    data class Multicast(
        val group: String,
        val port: Int,
        val sourceIPv4: String?,
        val payloadHex: String,
        val payloadUtf8: String,
        val name: String?,
        val serial: String?,
        val atMillis: Long,
    ) : DiscoveryEvidence
}

data class DiscoveredCamera(
    val key: String,
    val host: String,
    val port: Int = 80,
    val confidence: DiscoveryConfidence,
    val evidences: List<DiscoveryEvidence> = emptyList(),
    val firmware: FirmwareVersion? = null,
    val name: String? = null,
    val serial: String? = null,
    val firstSeenAtMillis: Long,
    val lastSeenAtMillis: Long = firstSeenAtMillis,
)

data class HttpProbeResult(
    val httpStatus: Int? = null,
    val gethwinfoBody: String? = null,
    val gethwinfoOk: Boolean = false,
    val setCookiePresent: Boolean = false,
    val firmwareBody: String? = null,
    val firmware: FirmwareVersion? = null,
    val error: String? = null,
)

data class MulticastHint(
    val group: String,
    val port: Int,
    val sourceIPv4: String?,
    val payloadHex: String,
    val payloadUtf8: String,
    val name: String?,
    val serial: String?,
    val atMillis: Long,
)

data class DiscoveryConfig(
    val httpConcurrency: Int = 16,
    val connectTimeoutMs: Long = 700L,
    val readTimeoutMs: Long = 700L,
    val callTimeoutMs: Long = 1_200L,
    val totalTimeoutMs: Long = 15_000L,
    val multicastListenMs: Long = 3_000L,
    val multicastGroups: List<String> = listOf("228.5.6.1", "228.5.6.2"),
    val multicastPort: Int = 22100,
    val maxMulticastPacketBytes: Int = 1024,
    val httpProbePorts: List<Int> = listOf(80),
    val seedHosts: List<String> = listOf("192.168.1.100"),
)

sealed interface DiscoveryEvent {
    data object Started : DiscoveryEvent

    data class Progress(
        val scanned: Int,
        val total: Int,
        val candidates: Int,
    ) : DiscoveryEvent

    data class CandidateUpdated(val camera: DiscoveredCamera) : DiscoveryEvent

    data class Warning(val message: String) : DiscoveryEvent

    data class Finished(val summary: DiscoverySummary) : DiscoveryEvent
}

data class DiscoverySummary(
    val subnet: Ipv4Network?,
    val targetsProbed: Int,
    val confirmed: List<DiscoveredCamera>,
    val hints: List<DiscoveredCamera>,
    val warnings: List<String>,
    val elapsedMillis: Long,
)

fun interface LocalNetworkResolver {
    fun current(): Ipv4Network?
}

fun interface HttpDiscoveryProbe {
    suspend fun probe(host: String, port: Int, config: DiscoveryConfig): HttpProbeResult
}

fun interface MulticastHintSource {
    suspend fun collect(config: DiscoveryConfig, onHint: suspend (MulticastHint) -> Unit)
}

fun cameraKey(host: String, port: Int): String = "$host:$port"
