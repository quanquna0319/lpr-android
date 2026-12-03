package com.lpr.fieldconfig.ui.navigation

object Routes {
    const val DEVICES = "devices"
    const val RECOGNITION = "recognition"
    const val WHITELIST = "whitelist"
    const val RULES = "rules"
    const val MORE = "more"
    const val DEVICE_DETAIL = "device/{deviceId}"
    const val NETWORK = "network/{deviceId}"
    const val VIDEO = "video/{deviceId}"
    const val OSD = "osd/{deviceId}"
    const val IO = "io/{deviceId}"
    const val BASIC = "basic/{deviceId}"
    const val MANUAL = "manual/{deviceId}"
    const val RECORD_DETAIL = "record/{recordId}"
    const val IMPORT_EXPORT = "import-export"
    const val LAN_DISCOVERY = "lan-discovery"

    fun deviceDetail(deviceId: String) = "device/$deviceId"
    fun network(deviceId: String) = "network/$deviceId"
    fun video(deviceId: String) = "video/$deviceId"
    fun osd(deviceId: String) = "osd/$deviceId"
    fun io(deviceId: String) = "io/$deviceId"
    fun basic(deviceId: String) = "basic/$deviceId"
    fun manual(deviceId: String) = "manual/$deviceId"
    fun recordDetail(recordId: String) = "record/$recordId"

    val topLevel = listOf(DEVICES, RECOGNITION, WHITELIST, RULES, MORE)
}
