package com.lpr.fieldconfig.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY name COLLATE NOCASE, id")
    fun observeAll(): Flow<List<Device>>

    @Query(
        """
        SELECT * FROM devices
        WHERE name LIKE '%' || :query || '%'
           OR parkingLot LIKE '%' || :query || '%'
           OR serialNumber LIKE '%' || :query || '%'
        ORDER BY name COLLATE NOCASE, id
        """,
    )
    fun search(query: String): Flow<List<Device>>

    @Query("SELECT * FROM devices WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<Device?>

    @Query("SELECT * FROM devices WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): Device?

    @Query("SELECT * FROM devices WHERE serialNumber = :serialNumber LIMIT 1")
    suspend fun getBySerialNumber(serialNumber: String): Device?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(device: Device): Long

    @Update
    suspend fun update(device: Device)

    @Upsert
    suspend fun upsert(device: Device): Long

    @Delete
    suspend fun delete(device: Device)

    @Query("DELETE FROM devices WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE devices SET status = :status, lastSeenAt = :lastSeenAt, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: Long, status: com.lpr.fieldconfig.domain.DeviceStatus, lastSeenAt: Long?, updatedAt: Long)

    @Query("UPDATE devices SET passwordCiphertext = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun clearPassword(id: Long, updatedAt: Long)

    @Query("UPDATE devices SET passwordCiphertext = NULL, updatedAt = :updatedAt")
    suspend fun clearAllPasswords(updatedAt: Long)

    @Query("DELETE FROM devices")
    suspend fun deleteAll()
}

@Dao
interface PlateRecordDao {
    @Query("SELECT * FROM plate_records ORDER BY capturedAt DESC, id DESC")
    fun observeAll(): Flow<List<PlateRecord>>

    @Query("SELECT * FROM plate_records WHERE deviceId = :deviceId ORDER BY capturedAt DESC, id DESC")
    fun observeByDevice(deviceId: Long): Flow<List<PlateRecord>>

    @Query(
        """
        SELECT * FROM plate_records
        WHERE (:deviceId IS NULL OR deviceId = :deviceId)
          AND (:plate = '' OR plate LIKE '%' || :plate || '%')
          AND (:startTime IS NULL OR capturedAt >= :startTime)
          AND (:endTime IS NULL OR capturedAt <= :endTime)
        ORDER BY capturedAt DESC, id DESC
        """,
    )
    fun filter(deviceId: Long?, plate: String, startTime: Long?, endTime: Long?): Flow<List<PlateRecord>>

    @Query("SELECT * FROM plate_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PlateRecord?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(record: PlateRecord): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(records: List<PlateRecord>): List<Long>

    @Update
    suspend fun update(record: PlateRecord)

    @Upsert
    suspend fun upsert(record: PlateRecord): Long

    @Delete
    suspend fun delete(record: PlateRecord)

    @Query("DELETE FROM plate_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM plate_records")
    suspend fun deleteAll()
}

@Dao
interface WhitelistDao {
    @Query("SELECT * FROM whitelist_entries ORDER BY plate COLLATE NOCASE, id")
    fun observeAll(): Flow<List<WhitelistEntry>>

    @Query("SELECT * FROM whitelist_entries WHERE deviceId = :deviceId ORDER BY plate COLLATE NOCASE, id")
    fun observeByDevice(deviceId: Long): Flow<List<WhitelistEntry>>

    @Query("SELECT * FROM whitelist_entries WHERE plate LIKE '%' || :query || '%' ORDER BY plate COLLATE NOCASE, id")
    fun search(query: String): Flow<List<WhitelistEntry>>

    @Query("SELECT * FROM whitelist_entries WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): WhitelistEntry?

    @Query("SELECT * FROM whitelist_entries WHERE deviceId = :deviceId ORDER BY plate COLLATE NOCASE, id")
    suspend fun getByDevice(deviceId: Long): List<WhitelistEntry>

    @Query("DELETE FROM whitelist_entries WHERE deviceId = :deviceId AND plate = :plate")
    suspend fun deleteByDeviceAndPlate(deviceId: Long, plate: String)

    @Query("DELETE FROM whitelist_entries WHERE deviceId = :deviceId")
    suspend fun deleteByDevice(deviceId: Long)

    @Query("UPDATE whitelist_entries SET deviceId = NULL, syncState = 'LOCAL', lastSyncedAt = NULL, devicePayloadJson = NULL WHERE deviceId = :deviceId")
    suspend fun detachFromDevice(deviceId: Long)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: WhitelistEntry): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<WhitelistEntry>): List<Long>

    @Update
    suspend fun update(entry: WhitelistEntry)

    @Upsert
    suspend fun upsert(entry: WhitelistEntry): Long

    @Delete
    suspend fun delete(entry: WhitelistEntry)

    @Query("DELETE FROM whitelist_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM whitelist_entries")
    suspend fun deleteAll()
}

@Dao
interface RuleDao {
    @Query("SELECT * FROM rule_drafts ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<RuleDraft>>

    @Query("SELECT * FROM rule_drafts WHERE deviceId = :deviceId ORDER BY updatedAt DESC, id DESC")
    fun observeByDevice(deviceId: Long): Flow<List<RuleDraft>>

    @Query("SELECT * FROM rule_drafts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RuleDraft?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(rule: RuleDraft): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(rules: List<RuleDraft>): List<Long>

    @Update
    suspend fun update(rule: RuleDraft)

    @Upsert
    suspend fun upsert(rule: RuleDraft): Long

    @Delete
    suspend fun delete(rule: RuleDraft)

    @Query("DELETE FROM rule_drafts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM rule_drafts")
    suspend fun deleteAll()
}

@Dao
interface ConfigDao {
    @Query("SELECT * FROM config_drafts ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<ConfigDraft>>

    @Query("SELECT * FROM config_drafts WHERE deviceId = :deviceId ORDER BY updatedAt DESC, id DESC")
    fun observeByDevice(deviceId: Long): Flow<List<ConfigDraft>>

    @Query("SELECT * FROM config_drafts WHERE deviceId = :deviceId AND kind = :kind ORDER BY updatedAt DESC LIMIT 1")
    fun observeLatest(deviceId: Long, kind: com.lpr.fieldconfig.domain.ConfigKind): Flow<ConfigDraft?>

    @Query("SELECT * FROM config_drafts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): ConfigDraft?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(draft: ConfigDraft): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(drafts: List<ConfigDraft>): List<Long>

    @Update
    suspend fun update(draft: ConfigDraft)

    @Upsert
    suspend fun upsert(draft: ConfigDraft): Long

    @Delete
    suspend fun delete(draft: ConfigDraft)

    @Query("DELETE FROM config_drafts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM config_drafts")
    suspend fun deleteAll()
}
