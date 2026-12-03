package com.lpr.fieldconfig.data.repository

import com.lpr.fieldconfig.data.AppDatabase
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.WhitelistEntry
import com.lpr.fieldconfig.data.net.FallbackWhitelistClient
import com.lpr.fieldconfig.data.net.WhitelistClient
import com.lpr.fieldconfig.data.net.CameraWhitelistRecord
import com.lpr.fieldconfig.data.net.VzCredentials
import com.lpr.fieldconfig.data.net.VzResult
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.WhitelistSyncState
import androidx.room.withTransaction
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * Coordinates camera whitelist operations with the local Room snapshot.
 *
 * Every successful write is backed by the client's device readback. Local-only edits remain
 * pending until one of these methods is called; the UI must explain when an operation replaces
 * the complete camera list.
 */
class WhitelistSyncService(
    private val database: AppDatabase,
    private val deviceRepository: DeviceRepository,
    private val client: WhitelistClient = FallbackWhitelistClient(),
) {
    private val dao get() = database.whitelistDao()

    suspend fun readCamera(deviceId: Long): VzResult<Int> = WhitelistMutationGate.mutex.withLock {
        val context = context(deviceId, DeviceCapability.WHITELIST_READ)
            ?: return@withLock VzResult.Failed("设备不存在、尚未保存登录密码或不支持白名单读取")
        when (val result = client.readAll(context.device, context.credentials)) {
            is VzResult.Failed -> result
            is VzResult.SentUnverified -> VzResult.Failed("设备未确认白名单读取结果")
            is VzResult.Confirmed -> {
                persistCameraSnapshot(deviceId, result.value)
                deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_READ, CapabilityState.SUPPORTED)
                VzResult.Confirmed(result.value.size)
            }
        }
    }

    /** Merges one saved local row into a freshly read camera list, preserving unrelated rows. */
    suspend fun writeEntry(deviceId: Long, entryId: Long): VzResult<Unit> = WhitelistMutationGate.mutex.withLock {
        val context = context(deviceId, DeviceCapability.WHITELIST_READ, DeviceCapability.WHITELIST_WRITE)
            ?: return@withLock VzResult.Failed("设备不存在、尚未保存登录密码或不支持白名单写入")
        val entry = dao.getById(entryId) ?: return@withLock VzResult.Failed("白名单记录不存在")
        if (entry.deviceId != deviceId) return@withLock VzResult.Failed("白名单记录不属于所选设备")
        val localRecord = try {
            entry.toCameraRecord()
        } catch (_: IllegalArgumentException) {
            return@withLock VzResult.Failed("白名单时间或字段格式无效")
        }
        when (val current = client.readAll(context.device, context.credentials)) {
            is VzResult.Failed -> current
            is VzResult.SentUnverified -> VzResult.Failed("设备未确认当前白名单，未执行写入")
            is VzResult.Confirmed -> {
                val merged = current.value.associateBy { Validators.normalizePlate(it.plate) }.toMutableMap()
                // A renamed synced row must not leave the old plate installed on the camera.
                entry.previousCameraPlate()?.let { previous ->
                    merged.remove(Validators.normalizePlate(previous))
                }
                merged[Validators.normalizePlate(localRecord.plate)] = localRecord
                when (val write = client.replaceAll(context.device, context.credentials, merged.values.toList())) {
                    is VzResult.Failed -> write
                    is VzResult.SentUnverified -> VzResult.Failed("设备未确认白名单写入")
                    is VzResult.Confirmed -> {
                        val now = System.currentTimeMillis()
                        dao.update(
                            entry.copy(
                                plate = Validators.normalizePlate(entry.plate),
                                devicePayloadJson = localRecord.toJsonObject().toString(),
                                syncState = WhitelistSyncState.SYNCED,
                                lastSyncedAt = now,
                            ),
                        )
                        deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_READ, CapabilityState.SUPPORTED)
                        deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_WRITE, CapabilityState.SUPPORTED)
                        VzResult.Confirmed(Unit)
                    }
                }
            }
        }
    }

    /** Explicit destructive operation: replaces the complete camera list with this device's local rows. */
    suspend fun writeAll(deviceId: Long): VzResult<Unit> = WhitelistMutationGate.mutex.withLock {
        val context = context(deviceId, DeviceCapability.WHITELIST_READ, DeviceCapability.WHITELIST_WRITE)
            ?: return@withLock VzResult.Failed("设备不存在、尚未保存登录密码或不支持白名单写入")
        val entries = dao.getByDevice(deviceId)
        val records = try {
            entries.map { it.toCameraRecord() }
        } catch (_: IllegalArgumentException) {
            return@withLock VzResult.Failed("本机白名单包含无效时间或字段")
        }
        // 固件的 replace_white_list 是「按车牌合并/更新」语义，不会删除相机里多出来的车牌
        // （真机实测 10.0.0.89：相机 5 条时提交 6 条变 6 条，再用原 5 条替换回去仍是 6 条）。
        // 所以完整替换必须先读出相机现存列表，把本机没有的车牌显式删掉，否则界面上承诺的
        // 「删除相机中不在本机列表里的车牌」不会发生，而且随后的回读会因条数不符报
        // 「白名单已发送，但设备回读与提交内容不一致」。
        val desired = records.map { Validators.normalizePlate(it.plate) }.toSet()
        when (val current = client.readAll(context.device, context.credentials)) {
            is VzResult.Failed -> return@withLock current
            is VzResult.SentUnverified -> return@withLock VzResult.Failed("设备未确认当前白名单，未执行完整替换")
            is VzResult.Confirmed -> {
                val extra = current.value
                    .map { it.plate }
                    .filter { Validators.normalizePlate(it) !in desired }
                    .distinctBy { Validators.normalizePlate(it) }
                if (extra.isNotEmpty()) {
                    when (val removal = client.deletePlates(context.device, context.credentials, extra)) {
                        is VzResult.Failed -> return@withLock removal
                        is VzResult.SentUnverified -> return@withLock VzResult.Failed("设备未确认多余白名单的删除结果")
                        is VzResult.Confirmed -> Unit
                    }
                }
            }
        }
        when (val write = client.replaceAll(context.device, context.credentials, records)) {
            is VzResult.Failed -> write
            is VzResult.SentUnverified -> VzResult.Failed("设备未确认白名单写入")
            is VzResult.Confirmed -> {
                val now = System.currentTimeMillis()
                val byPlate = records.associateBy { Validators.normalizePlate(it.plate) }
                entries.forEach { entry ->
                    val record = byPlate.getValue(Validators.normalizePlate(entry.plate))
                    dao.update(
                        entry.copy(
                            plate = Validators.normalizePlate(entry.plate),
                            devicePayloadJson = record.toJsonObject().toString(),
                            syncState = WhitelistSyncState.SYNCED,
                            lastSyncedAt = now,
                        ),
                    )
                }
                deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_READ, CapabilityState.SUPPORTED)
                deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_WRITE, CapabilityState.SUPPORTED)
                VzResult.Confirmed(Unit)
            }
        }
    }

    /** Deletes on the camera only; the local row is kept and marked pending so it can be written back explicitly. */
    suspend fun deleteOnCamera(deviceId: Long, plate: String): VzResult<Unit> = WhitelistMutationGate.mutex.withLock {
        val context = context(deviceId, DeviceCapability.WHITELIST_READ, DeviceCapability.WHITELIST_WRITE)
            ?: return@withLock VzResult.Failed("设备不存在、尚未保存登录密码或不支持白名单写入")
        val normalized = Validators.normalizePlate(plate)
        when (val result = client.deletePlates(context.device, context.credentials, listOf(normalized))) {
            is VzResult.Failed -> result
            is VzResult.SentUnverified -> VzResult.Failed("设备未确认白名单读取结果")
            is VzResult.Confirmed -> {
                dao.getByDevice(deviceId)
                    .filter { it.plate.equals(normalized, ignoreCase = true) }
                    .forEach { dao.update(it.copy(syncState = WhitelistSyncState.PENDING, lastSyncedAt = null)) }
                deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_READ, CapabilityState.SUPPORTED)
                deviceRepository.markCapability(deviceId, DeviceCapability.WHITELIST_WRITE, CapabilityState.SUPPORTED)
                VzResult.Confirmed(Unit)
            }
        }
    }

    private suspend fun context(deviceId: Long, vararg capabilities: DeviceCapability): SessionContext? {
        val device = deviceRepository.get(deviceId) ?: return null
        if (capabilities.any { device.capabilities[it] == CapabilityState.UNSUPPORTED }) return null
        val username = device.username?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val password = deviceRepository.password(device) ?: return null
        return SessionContext(device, VzCredentials(username, password))
    }

    private suspend fun persistCameraSnapshot(deviceId: Long, records: List<CameraWhitelistRecord>) {
        val existing = dao.getByDevice(deviceId)
            .groupBy { Validators.normalizePlate(it.plate) }
            .mapValues { (_, rows) -> rows.first() }
        val cameraPlates = records.map { Validators.normalizePlate(it.plate) }.toSet()
        database.withTransaction {
            val rows = dao.getByDevice(deviceId)
            rows.filter { Validators.normalizePlate(it.plate) !in cameraPlates }.forEach { dao.delete(it) }
            rows.groupBy { Validators.normalizePlate(it.plate) }.values.forEach { duplicates ->
                duplicates.drop(1).forEach { dao.delete(it) }
            }
            records.forEach { record ->
                val old = existing[Validators.normalizePlate(record.plate)]
                val row = record.toLocalEntry(deviceId, old)
                if (old == null) dao.insert(row) else dao.update(row.copy(id = old.id))
            }
        }
    }

    private data class SessionContext(val device: Device, val credentials: VzCredentials)

    companion object {
        private val CAMERA_DATE_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)
        private const val NO_EXPIRY = "2099-12-31 23:59:59"
        private const val FULL_DAY_START = "00:00:00"
        private const val FULL_DAY_END = "23:59:59"

        private fun WhitelistEntry.toCameraRecord(): CameraWhitelistRecord = CameraWhitelistRecord(
            enableTime = CAMERA_DATE_TIME.format(
                LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(createdAt), ZoneId.systemDefault()),
            ),
            overdueTime = expiresAt?.let {
                CAMERA_DATE_TIME.format(LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), ZoneId.systemDefault()))
            } ?: NO_EXPIRY,
            enable = if (enabled) 1 else 0,
            segTimeStart = if (useTimeRange) timeStart else FULL_DAY_START,
            segTimeEnd = if (useTimeRange) timeEnd else FULL_DAY_END,
            context = remark,
            plate = Validators.normalizePlate(plate),
            needAlarm = if (alarm) 1 else 0,
        )

        private fun CameraWhitelistRecord.toLocalEntry(deviceId: Long, old: WhitelistEntry?): WhitelistEntry {
            val now = System.currentTimeMillis()
            val hasRange = segTimeStart != FULL_DAY_START || segTimeEnd != FULL_DAY_END
            return WhitelistEntry(
                id = old?.id ?: 0,
                deviceId = deviceId,
                sourceId = old?.sourceId,
                plate = Validators.normalizePlate(plate),
                enabled = enable == 1,
                createdAt = parseEpoch(enableTime),
                expiresAt = if (overdueTime == NO_EXPIRY) null else parseEpoch(overdueTime),
                useTimeRange = enable == 1 && hasRange,
                timeStart = segTimeStart,
                timeEnd = segTimeEnd,
                alarm = needAlarm == 1,
                vehicleCode = old?.vehicleCode.orEmpty(),
                remark = context,
                devicePayloadJson = rawJson ?: toJsonObject().toString(),
                syncState = WhitelistSyncState.SYNCED,
                lastSyncedAt = now,
            )
        }

        private fun WhitelistEntry.previousCameraPlate(): String? {
            val payload = devicePayloadJson ?: return null
            return runCatching {
                Json.parseToJsonElement(payload).jsonObject["plate"]?.jsonPrimitive?.content
            }.getOrNull()
        }

        private fun parseEpoch(value: String): Long =
            LocalDateTime.parse(value, CAMERA_DATE_TIME).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}
