package com.lpr.fieldconfig.data.repository

import com.lpr.fieldconfig.data.AppDatabase
import com.lpr.fieldconfig.data.ConfigDao
import com.lpr.fieldconfig.data.ConfigDraft
import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.DeviceDao
import com.lpr.fieldconfig.data.PlateRecord
import com.lpr.fieldconfig.data.PlateRecordDao
import com.lpr.fieldconfig.data.RuleDao
import com.lpr.fieldconfig.data.RuleDraft
import com.lpr.fieldconfig.data.SecureCredentialStore
import com.lpr.fieldconfig.data.WhitelistDao
import com.lpr.fieldconfig.data.WhitelistEntry
import androidx.room.withTransaction
import com.lpr.fieldconfig.domain.CapabilitySet
import com.lpr.fieldconfig.domain.CapabilityState
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.ValidationCode
import com.lpr.fieldconfig.domain.ValidationField
import com.lpr.fieldconfig.domain.ValidationIssue
import com.lpr.fieldconfig.domain.ValidationResult
import com.lpr.fieldconfig.domain.Validators
import com.lpr.fieldconfig.domain.WhitelistSyncState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class ValidationException(val issues: List<ValidationIssue>) : IllegalArgumentException(
    issues.joinToString("；") { it.message },
)

private fun ValidationResult.requireValid() {
    if (this is ValidationResult.Invalid) throw ValidationException(issues)
}

/** Serializes local whitelist mutations with camera reads/writes across the whole app process. */
internal object WhitelistMutationGate {
    val mutex = Mutex()
}

/** Inventory and credential operations. Password plaintext is accepted only as a transient argument. */
class DeviceRepository(
    private val database: AppDatabase,
    private val credentialStore: SecureCredentialStore? = null,
) {
    private val dao get() = database.deviceDao()
    val devices: Flow<List<Device>> = dao.observeAll()

    fun search(query: String): Flow<List<Device>> = dao.search(query.trim())
    fun observe(id: Long): Flow<Device?> = dao.observeById(id)
    suspend fun get(id: Long): Device? = dao.getById(id)

    /**
     * Saves a row. A non-null [plaintextPassword] is encrypted before persistence; null keeps
     * the existing ciphertext. [forgetPassword] explicitly clears it.
     */
    suspend fun save(
        device: Device,
        plaintextPassword: String? = null,
        forgetPassword: Boolean = false,
    ): Long {
        val now = System.currentTimeMillis()
        val existing = if (device.id != 0L) dao.getById(device.id) else null
        val ciphertext = when {
            forgetPassword -> null
            plaintextPassword != null -> credentialStore?.encrypt(plaintextPassword)
                ?: throw IllegalStateException("凭据存储不可用")
            existing != null -> existing.passwordCiphertext
            else -> device.passwordCiphertext
        }
        val row = device.copy(
            passwordCiphertext = ciphertext,
            createdAt = existing?.createdAt ?: device.createdAt,
            updatedAt = now,
        )
        return if (row.id == 0L) dao.insert(row) else {
            dao.update(row)
            row.id
        }
    }

    /** Detaches whitelist rows instead of deleting local data when a device leaves the inventory. */
    suspend fun delete(device: Device) = WhitelistMutationGate.mutex.withLock {
        database.withTransaction {
            database.whitelistDao().detachFromDevice(device.id)
            dao.delete(device)
        }
    }

    suspend fun deleteById(id: Long) = WhitelistMutationGate.mutex.withLock {
        database.withTransaction {
            database.whitelistDao().detachFromDevice(id)
            dao.deleteById(id)
        }
    }

    suspend fun setStatus(id: Long, status: DeviceStatus) {
        dao.updateStatus(id, status, if (status == DeviceStatus.ONLINE) System.currentTimeMillis() else null, System.currentTimeMillis())
    }

    suspend fun setCapabilities(id: Long, capabilities: CapabilitySet) {
        val current = dao.getById(id) ?: return
        dao.update(current.copy(capabilities = capabilities, updatedAt = System.currentTimeMillis()))
    }

    suspend fun markCapability(id: Long, capability: DeviceCapability, state: CapabilityState) {
        val current = dao.getById(id) ?: return
        dao.update(
            current.copy(
                capabilities = current.capabilities.with(capability, state),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun password(device: Device): String? = credentialStore?.decrypt(device.passwordCiphertext)

    /** Clears one device row without invalidating credentials stored for other devices. */
    suspend fun forgetPassword(device: Device) {
        if (device.id != 0L) dao.clearPassword(device.id, System.currentTimeMillis())
    }

    /** Clears all persisted ciphertext and destroys the shared Keystore key. */
    suspend fun forgetAllPasswords() {
        dao.clearAllPasswords(System.currentTimeMillis())
        credentialStore?.forget()
    }

    companion object {
        fun from(database: AppDatabase, credentialStore: SecureCredentialStore? = null): DeviceRepository =
            DeviceRepository(database, credentialStore)
    }
}

class PlateRepository(private val dao: PlateRecordDao) {
    val records: Flow<List<PlateRecord>> = dao.observeAll()
    fun byDevice(deviceId: Long): Flow<List<PlateRecord>> = dao.observeByDevice(deviceId)
    fun filter(deviceId: Long? = null, plate: String = "", startTime: Long? = null, endTime: Long? = null): Flow<List<PlateRecord>> =
        dao.filter(deviceId, plate.trim(), startTime, endTime)
    suspend fun get(id: Long): PlateRecord? = dao.getById(id)

    suspend fun save(record: PlateRecord): Long {
        Validators.plate(record.plate).requireValid()
        val row = record.copy(plate = Validators.normalizePlate(record.plate))
        return if (row.id == 0L) dao.insert(row) else {
            dao.update(row)
            row.id
        }
    }

    suspend fun saveAll(records: List<PlateRecord>): List<Long> {
        records.forEach { Validators.plate(it.plate).requireValid() }
        return dao.insertAll(records.map { it.copy(plate = Validators.normalizePlate(it.plate)) })
    }

    suspend fun delete(record: PlateRecord) = dao.delete(record)
    suspend fun deleteById(id: Long) = dao.deleteById(id)

    companion object {
        fun from(database: AppDatabase): PlateRepository = PlateRepository(database.plateRecordDao())
    }
}

class WhitelistRepository(private val dao: WhitelistDao) {
    val entries: Flow<List<WhitelistEntry>> = dao.observeAll()
    fun byDevice(deviceId: Long): Flow<List<WhitelistEntry>> = dao.observeByDevice(deviceId)
    fun search(query: String): Flow<List<WhitelistEntry>> = dao.search(query.trim())
    suspend fun get(id: Long): WhitelistEntry? = dao.getById(id)

    suspend fun save(entry: WhitelistEntry): Long = WhitelistMutationGate.mutex.withLock {
        validate(entry)
        val row = markLocalEdit(entry)
        if (row.id == 0L) dao.insert(row) else {
            dao.update(row)
            row.id
        }
    }

    suspend fun saveAll(entries: List<WhitelistEntry>): List<Long> = WhitelistMutationGate.mutex.withLock {
        entries.forEach { validate(it) }
        dao.insertAll(entries.map(::markLocalEdit))
    }

    /** Local edits are pending only when tied to a camera; unassociated rows stay local-only. */
    private fun markLocalEdit(entry: WhitelistEntry): WhitelistEntry {
        val normalized = entry.copy(plate = Validators.normalizePlate(entry.plate))
        return if (normalized.deviceId == null) {
            normalized.copy(
                devicePayloadJson = null,
                syncState = WhitelistSyncState.LOCAL,
                lastSyncedAt = null,
            )
        } else {
            normalized.copy(
                // Keep the last confirmed camera payload as the rename/merge baseline.
                devicePayloadJson = normalized.devicePayloadJson,
                syncState = WhitelistSyncState.PENDING,
                lastSyncedAt = null,
            )
        }
    }

    suspend fun delete(entry: WhitelistEntry) = WhitelistMutationGate.mutex.withLock { dao.delete(entry) }
    suspend fun deleteById(id: Long) = WhitelistMutationGate.mutex.withLock { dao.deleteById(id) }

    private fun validate(entry: WhitelistEntry) {
        Validators.plate(entry.plate).requireValid()
        Validators.timeRange(entry.timeStart, entry.timeEnd).requireValid()
        if (entry.expiresAt != null && entry.expiresAt < entry.createdAt) {
            throw ValidationException(
                listOf(ValidationIssue(ValidationField.TIME_RANGE, ValidationCode.START_AFTER_END, "过期时间不能早于建档时间")),
            )
        }
    }

    companion object {
        fun from(database: AppDatabase): WhitelistRepository = WhitelistRepository(database.whitelistDao())
    }
}

class RuleRepository(private val dao: RuleDao) {
    val rules: Flow<List<RuleDraft>> = dao.observeAll()
    fun byDevice(deviceId: Long): Flow<List<RuleDraft>> = dao.observeByDevice(deviceId)
    suspend fun get(id: Long): RuleDraft? = dao.getById(id)

    suspend fun save(rule: RuleDraft): Long {
        Validators.rule(rule.name, rule.minPlateWidth, rule.maxPlateWidth, rule.triggerGapSeconds).requireValid()
        val row = if (rule.id == 0L) rule else rule.copy(updatedAt = System.currentTimeMillis())
        return if (row.id == 0L) dao.insert(row) else {
            dao.update(row)
            row.id
        }
    }

    suspend fun delete(rule: RuleDraft) = dao.delete(rule)
    suspend fun deleteById(id: Long) = dao.deleteById(id)

    companion object {
        fun from(database: AppDatabase): RuleRepository = RuleRepository(database.ruleDao())
    }
}

class ConfigRepository(private val dao: ConfigDao) {
    private val json = Json { ignoreUnknownKeys = true }
    val drafts: Flow<List<ConfigDraft>> = dao.observeAll()
    fun byDevice(deviceId: Long): Flow<List<ConfigDraft>> = dao.observeByDevice(deviceId)
    fun latest(deviceId: Long, kind: ConfigKind): Flow<ConfigDraft?> = dao.observeLatest(deviceId, kind)
    suspend fun get(id: Long): ConfigDraft? = dao.getById(id)

    suspend fun save(deviceId: Long?, kind: ConfigKind, payloadJson: String): Long {
        validateJson(payloadJson)
        val now = System.currentTimeMillis()
        val draft = ConfigDraft(deviceId = deviceId, kind = kind, payloadJson = payloadJson, updatedAt = now)
        return dao.insert(draft)
    }

    /** Validates every row before Room performs one transactional batch insert. */
    suspend fun importAll(drafts: List<ConfigDraft>): Int {
        drafts.forEach { validateJson(it.payloadJson) }
        return dao.insertAll(drafts).size
    }

    suspend fun update(draft: ConfigDraft): Long {
        validateJson(draft.payloadJson)
        val row = draft.copy(updatedAt = System.currentTimeMillis())
        dao.update(row)
        return row.id
    }

    suspend fun delete(draft: ConfigDraft) = dao.delete(draft)
    suspend fun deleteById(id: Long) = dao.deleteById(id)

    private fun validateJson(payload: String) {
        try {
            json.parseToJsonElement(payload) as? JsonObject
                ?: throw IllegalArgumentException("configuration payload must be a JSON object")
        } catch (_: Exception) {
            throw ValidationException(
                listOf(ValidationIssue(ValidationField.CONFIG, ValidationCode.MALFORMED, "配置 JSON 必须是对象")),
            )
        }
    }

    companion object {
        fun from(database: AppDatabase): ConfigRepository = ConfigRepository(database.configDao())
    }
}
