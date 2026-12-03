package com.lpr.fieldconfig.data

import android.content.Context
import androidx.room.withTransaction
import com.lpr.fieldconfig.domain.CapabilitySet
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.RuleDirection
import com.lpr.fieldconfig.data.repository.DeviceRepository
import com.lpr.fieldconfig.data.repository.PlateRepository
import com.lpr.fieldconfig.data.repository.RuleRepository
import com.lpr.fieldconfig.data.repository.WhitelistRepository
import kotlinx.coroutines.flow.first
/**
 * Explicitly synthetic offline demo content. Hosts use documentation-only TEST-NET ranges,
 * serial numbers start with DEMO-, plates use the non-province marker 示, and no password is set.
 */
object DemoData {
    data class LoadResult(
        val devicesInserted: Int,
        val platesInserted: Int,
        val whitelistInserted: Int,
        val rulesInserted: Int,
        val configsInserted: Int,
        val deviceIds: List<Long>,
    )

    fun devices(now: Long = System.currentTimeMillis()): List<Device> = listOf(
        Device(
            name = "示例·中心停车场",
            parkingLot = "演示园区（非真实设备）",
            serialNumber = "DEMO-LPR-0001",
            host = "192.0.2.10",
            httpPort = 80,
            username = null,
            passwordCiphertext = null,
            status = DeviceStatus.UNKNOWN,
            capabilities = CapabilitySet(DeviceCapability.entries.associateWith { CapabilityState.UNKNOWN }),
            createdAt = now,
            updatedAt = now,
        ),
        Device(
            name = "示例·园区南门",
            parkingLot = "演示园区（非真实设备）",
            serialNumber = "DEMO-LPR-0002",
            host = "192.0.2.11",
            httpPort = 8080,
            username = null,
            passwordCiphertext = null,
            status = DeviceStatus.UNKNOWN,
            capabilities = CapabilitySet(DeviceCapability.entries.associateWith { CapabilityState.UNKNOWN }),
            createdAt = now,
            updatedAt = now,
        ),
    )

    fun plates(now: Long = System.currentTimeMillis()): List<PlateRecord> = listOf(
        PlateRecord(sourceId = "DEMO-PLATE-0001", plate = "示A12345", capturedAt = now - 20 * 60_000, plateColor = "蓝色", triggerType = "视频触发", plateType = "小型汽车", confidence = 0.98, direction = "入口", note = "合成演示记录"),
        PlateRecord(sourceId = "DEMO-PLATE-0002", plate = "示B54321", capturedAt = now - 55 * 60_000, plateColor = "绿色", triggerType = "视频触发", plateType = "小型新能源汽车", confidence = 0.95, direction = "出口", note = "合成演示记录"),
        PlateRecord(sourceId = "DEMO-PLATE-0003", plate = "示C67890", capturedAt = now - 3 * 60 * 60_000, plateColor = "黄色", triggerType = "视频触发", plateType = "大型汽车", confidence = 0.91, direction = "入口", note = "合成演示记录"),
    )

    fun whitelist(now: Long = System.currentTimeMillis()): List<WhitelistEntry> = listOf(
        WhitelistEntry(
            sourceId = "DEMO-WHITE-0001",
            plate = "示A12345",
            enabled = true,
            createdAt = now - 24 * 60 * 60_000,
            expiresAt = now + 30 * 24 * 60 * 60_000,
            useTimeRange = true,
            timeStart = "00:00:00",
            timeEnd = "23:59:59",
            alarm = false,
            vehicleCode = "DEMO",
            remark = "合成演示白名单",
        ),
        WhitelistEntry(
            sourceId = "DEMO-WHITE-0002",
            plate = "示B54321",
            enabled = false,
            createdAt = now - 48 * 60 * 60_000,
            expiresAt = null,
            useTimeRange = false,
            alarm = true,
            vehicleCode = "DEMO",
            remark = "合成演示白名单（停用）",
        ),
    )

    fun rules(now: Long = System.currentTimeMillis()): List<RuleDraft> = listOf(
        RuleDraft(name = "示例·出入口方向规则", enabled = true, minPlateWidth = 80, maxPlateWidth = 600, triggerGapSeconds = 5, direction = RuleDirection.BOTH, createdAt = now, updatedAt = now),
        RuleDraft(name = "示例·仅入口规则", enabled = false, minPlateWidth = 100, maxPlateWidth = 500, triggerGapSeconds = 10, direction = RuleDirection.FORWARD, createdAt = now, updatedAt = now),
    )

    fun configs(now: Long = System.currentTimeMillis()): List<ConfigDraft> = listOf(
        ConfigDraft(kind = ConfigKind.NETWORK, payloadJson = """{"ip":"192.0.2.10","netmask":"255.255.255.0","gateway":"192.0.2.1","dns":"192.0.2.53","httpPort":80}""", createdAt = now, updatedAt = now),
        ConfigDraft(kind = ConfigKind.ENCODE, payloadJson = """{"width":1920,"height":1080,"frameRate":25,"bitrate":4096,"bitrateMode":"cbr"}""", createdAt = now, updatedAt = now),
        ConfigDraft(kind = ConfigKind.OSD, payloadJson = """{"timestampEnabled":true,"logoX":90,"logoY":5,"textX":5,"textY":90,"overlayText":"演示摄像头"}""", createdAt = now, updatedAt = now),
    )

    /** Idempotently inserts demo devices without duplicating DEMO serial numbers or record rows. */
    suspend fun load(database: AppDatabase): LoadResult = database.withTransaction {
        val deviceDao = database.deviceDao()
        val plateDao = database.plateRecordDao()
        val whitelistDao = database.whitelistDao()
        val ruleDao = database.ruleDao()
        val configDao = database.configDao()
        val now = System.currentTimeMillis()
        val deviceIds = ArrayList<Long>()
        var devicesInserted = 0
        var platesInserted = 0
        var whitelistInserted = 0
        var rulesInserted = 0
        var configsInserted = 0
        devices(now).forEachIndexed { index, device ->
            if (deviceDao.getBySerialNumber(device.serialNumber) != null) return@forEachIndexed
            val id = deviceDao.insert(device)
            deviceIds += id
            devicesInserted++
            // Attach synthetic records only to the first demo device. The source-compatible
            // plate CSV has no device column, so duplicating the same rows across demo
            // devices would produce indistinguishable duplicate records on export.
            if (index == 0) {
                plates(now).forEach { plateDao.insert(it.copy(deviceId = id)); platesInserted++ }
                whitelist(now).forEach { whitelistDao.insert(it.copy(deviceId = id)); whitelistInserted++ }
                rules(now).forEach { ruleDao.insert(it.copy(deviceId = id)); rulesInserted++ }
                configs(now).forEach { configDao.insert(it.copy(deviceId = id)); configsInserted++ }
            }
        }
        LoadResult(devicesInserted, platesInserted, whitelistInserted, rulesInserted, configsInserted, deviceIds)
    }


    /** Repository-oriented loader retained for UI callers that do not own the database object. */
    suspend fun load(
        deviceRepository: DeviceRepository,
        plateRepository: PlateRepository,
        whitelistRepository: WhitelistRepository,
        ruleRepository: RuleRepository,
    ): Long {
        val device = devices().first()
        deviceRepository.devices.first().firstOrNull { it.serialNumber == device.serialNumber }?.let { return it.id }
        val id = deviceRepository.save(device)
        plates().forEach { plateRepository.save(it.copy(deviceId = id)) }
        whitelist().forEach { whitelistRepository.save(it.copy(deviceId = id)) }
        rules().forEach { ruleRepository.save(it.copy(deviceId = id)) }
        return id
    }

    suspend fun load(context: Context): LoadResult = load(AppDatabase.getInstance(context))
}
