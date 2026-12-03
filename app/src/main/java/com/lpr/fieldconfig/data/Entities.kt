package com.lpr.fieldconfig.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.lpr.fieldconfig.domain.BitrateMode
import com.lpr.fieldconfig.domain.CapabilitySet
import com.lpr.fieldconfig.domain.ConfigKind
import com.lpr.fieldconfig.domain.DeviceCapability
import com.lpr.fieldconfig.domain.DeviceStatus
import com.lpr.fieldconfig.domain.RuleDirection
import com.lpr.fieldconfig.domain.WhitelistSyncState

/**
 * Local device inventory row.
 *
 * [passwordCiphertext] is the only persisted password representation. It is produced by
 * SecureCredentialStore and must never be replaced with plaintext by a repository or UI.
 */
@Entity(
    tableName = "devices",
    indices = [Index(value = ["serialNumber"], unique = false)],
)
data class Device(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val name: String,
    val parkingLot: String = "",
    val serialNumber: String = "",
    val host: String,
    val httpPort: Int = 80,
    @ColumnInfo(defaultValue = "8131")
    val busPort: Int = 8131,
    val username: String? = null,
    val passwordCiphertext: String? = null,
    val status: DeviceStatus = DeviceStatus.UNKNOWN,
    val capabilities: CapabilitySet = CapabilitySet(),
    val lastSeenAt: Long? = null,
    val firmwareVersion: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "plate_records",
    indices = [Index("deviceId"), Index("capturedAt"), Index("plate")],
)
data class PlateRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val deviceId: Long? = null,
    val sourceId: String? = null,
    val plate: String,
    val capturedAt: Long,
    val plateColor: String = "",
    val triggerType: String = "",
    val plateType: String = "",
    val confidence: Double? = null,
    val direction: String? = null,
    val imageUri: String? = null,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "whitelist_entries",
    indices = [Index("deviceId"), Index("plate"), Index(value = ["deviceId", "plate"], unique = false)],
)
data class WhitelistEntry(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val deviceId: Long? = null,
    val sourceId: String? = null,
    val plate: String,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null,
    val useTimeRange: Boolean = false,
    val timeStart: String = "00:00:00",
    val timeEnd: String = "23:59:59",
    val alarm: Boolean = false,
    val vehicleCode: String = "",
    val remark: String = "",
    val devicePayloadJson: String? = null,
    @ColumnInfo(defaultValue = "'LOCAL'")
    val syncState: WhitelistSyncState = WhitelistSyncState.LOCAL,
    val lastSyncedAt: Long? = null,
)

@Entity(
    tableName = "rule_drafts",
    indices = [Index("deviceId")],
)
data class RuleDraft(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val deviceId: Long? = null,
    val name: String,
    val enabled: Boolean = true,
    val minPlateWidth: Int,
    val maxPlateWidth: Int,
    val triggerGapSeconds: Int,
    val direction: RuleDirection = RuleDirection.ANY,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "config_drafts",
    indices = [Index("deviceId"), Index("kind")],
)
data class ConfigDraft(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val deviceId: Long? = null,
    val kind: ConfigKind,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/** Type converters kept small and deterministic so Room tests do not need Android services. */
class Converters {
    @androidx.room.TypeConverter
    fun deviceStatusToString(value: DeviceStatus): String = value.name

    @androidx.room.TypeConverter
    fun stringToDeviceStatus(value: String): DeviceStatus =
        DeviceStatus.entries.firstOrNull { it.name == value } ?: DeviceStatus.UNKNOWN

    @androidx.room.TypeConverter
    fun capabilitySetToString(value: CapabilitySet): String =
        value.states.entries.sortedBy { it.key.name }.joinToString(";") { it.key.name + "=" + it.value.name }

    @androidx.room.TypeConverter
    fun stringToCapabilitySet(value: String?): CapabilitySet {
        if (value.isNullOrBlank()) return CapabilitySet()
        val states = value.split(';').mapNotNull { entry ->
            val parts = entry.split('=')
            if (parts.size != 2) return@mapNotNull null
            val capability = DeviceCapability.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
            val state = com.lpr.fieldconfig.domain.CapabilityState.entries.firstOrNull { it.name == parts[1] } ?: return@mapNotNull null
            capability to state
        }.toMap()
        return CapabilitySet(states)
    }

    @androidx.room.TypeConverter
    fun whitelistSyncStateToString(value: WhitelistSyncState): String = value.name

    @androidx.room.TypeConverter
    fun stringToWhitelistSyncState(value: String): WhitelistSyncState =
        WhitelistSyncState.entries.firstOrNull { it.name == value } ?: WhitelistSyncState.LOCAL

    @androidx.room.TypeConverter
    fun configKindToString(value: ConfigKind): String = value.name

    @androidx.room.TypeConverter
    fun stringToConfigKind(value: String): ConfigKind =
        ConfigKind.entries.firstOrNull { it.name == value } ?: ConfigKind.OTHER

    @androidx.room.TypeConverter
    fun ruleDirectionToString(value: RuleDirection): String = value.name

    @androidx.room.TypeConverter
    fun stringToRuleDirection(value: String): RuleDirection =
        RuleDirection.entries.firstOrNull { it.name == value } ?: RuleDirection.ANY
}
