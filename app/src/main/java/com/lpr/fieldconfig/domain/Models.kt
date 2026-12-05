package com.lpr.fieldconfig.domain

import kotlinx.serialization.Serializable

/** High-level connection state shown in device lists. */
enum class DeviceStatus {
    UNKNOWN,
    CHECKING,
    ONLINE,
    OFFLINE,
    ERROR,
}

/**
 * Operations with a verified request contract. A capability being present never means that
 * a write succeeded; callers must still inspect the network result.
 */
enum class DeviceCapability {
    NETWORK_READ,
    NETWORK_WRITE,
    FIRMWARE_READ,
    RESTART,
    ENCODE_READ,
    ENCODE_WRITE,
    OSD_READ,
    OSD_WRITE,
    MANUAL_RESULT_READ,
    MANUAL_RESULT_WRITE,
    MANUAL_TRIGGER,
    LED_CONTROL,
    WHITELIST_READ,
    WHITELIST_WRITE,
    WEB_FALLBACK,

    /** 相机私有 BUS 端口已探测确认（只代表 start_login 握手可达）。 */
    BUS_PORT,
}

enum class CapabilityState {
    UNKNOWN,
    SUPPORTED,
    UNSUPPORTED,
}

/** Local-to-device synchronization state for a whitelist row. */
enum class WhitelistSyncState {
    LOCAL,
    PENDING,
    SYNCED,
    FAILED,
}

/** Immutable capability snapshot. Unknown is deliberately different from unsupported. */
data class CapabilitySet(
    val states: Map<DeviceCapability, CapabilityState> = emptyMap(),
) {
    operator fun get(capability: DeviceCapability): CapabilityState =
        states[capability] ?: CapabilityState.UNKNOWN

    fun with(capability: DeviceCapability, state: CapabilityState): CapabilitySet =
        copy(states = states + (capability to state))

    companion object {
        fun verified(vararg capabilities: DeviceCapability): CapabilitySet =
            CapabilitySet(capabilities.associateWith { CapabilityState.SUPPORTED })
    }
}

@Serializable
enum class BitrateMode {
    CBR,
    VBR,
}

enum class ConfigKind {
    NETWORK,
    ENCODE,
    OSD,
    RULE,
    MANUAL_RESULT,
    OTHER,
}

@Serializable
enum class RuleDirection {
    ANY,
    FORWARD,
    BACKWARD,
    BOTH,
}

@Serializable
data class NetworkConfig(
    val ip: String,
    val netmask: String,
    val gateway: String,
    val dns: String,
    val httpPort: Int,
    val deviceName: String? = null,
)

@Serializable
data class FirmwareVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val build: Int,
) {
    val text: String get() = "$major.$minor.$patch.$build"
}

/** Common source-derived video fields; rawJson retains fields this app does not yet model. */
@Serializable
data class EncodeParams(
    val channel: Int? = null,
    val streamIndex: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Int? = null,
    val bitrate: Int? = null,
    val bitrateMode: BitrateMode? = null,
    val encodeType: String? = null,
    val imageQuality: Int? = null,
    val rawJson: String? = null,
    // Source-derived AVS keys. Width/height and friendly names are retained for the UI,
    // while these fields allow exact round-trips when the device returns numeric enums.
    val resolution: Int? = null,
    val rateType: Int? = null,
    val dataRate: Int? = null,
    val videoQuality: Int? = null,
    val encodeTypeCode: Int? = null,
)

/** OSD positions use the product's normalized 0–100 coordinate contract. */
@Serializable
data class OsdParams(
    val timestampEnabled: Boolean? = null,
    val logoEnabled: Boolean? = null,
    val textEnabled: Boolean? = null,
    val logoX: Int? = null,
    val logoY: Int? = null,
    val textX: Int? = null,
    val textY: Int? = null,
    val overlayText: String? = null,
    val dateFormat: String? = null,
    val rawJson: String? = null,
    // Verified /body/osd_param keys that are not yet exposed as separate UI controls.
    val realtimeShow: Boolean? = null,
    val distance: Int? = null,
    val platePos: Int? = null,
    val realtimeResult: Boolean? = null,
    val virtualLoopArea: Boolean? = null,
    val textTimeout: Int? = null,
)

@Serializable
data class ManualPlateResult(
    val plate: String,
    val plateColor: String? = null,
    val plateType: String? = null,
    val direction: RuleDirection? = null,
    // Verified AVS result keys. The plate-based fields above are the app's friendly
    // correction view; src/dst/time preserve the actual device contract.
    val src: String? = null,
    val dst: String? = null,
    val time: Int? = null,
)

@Serializable
data class ManualResultParams(
    val enabled: Boolean? = null,
    val mode: Int? = null,
    val results: List<ManualPlateResult> = emptyList(),
    val rawJson: String? = null,
)

@Serializable
data class ProbeResult(
    val reachable: Boolean,
    val firmware: FirmwareVersion? = null,
    val httpStatus: Int? = null,
)
