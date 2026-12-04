package com.lpr.fieldconfig.domain

import com.lpr.fieldconfig.data.WhitelistEntry
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 到期状态：列表与编辑弹窗共用同一套判定，避免两处口径不一致。 */
enum class WhitelistExpiryStatus {
    /** 未设置到期时间，长期有效。 */
    PERMANENT,

    /** 未到期且距到期超过提醒阈值。 */
    VALID,

    /** 未到期但已进入提醒窗口（默认 7 天内）。 */
    EXPIRING_SOON,

    /** 到期时间已过。 */
    EXPIRED,
}

/**
 * 白名单有效期计算与命中判断（纯逻辑，无 Android 依赖，可直接单元测试）。
 *
 * 到期口径与编辑弹窗保持一致：到期日当天 23:59:59.999 之前仍有效，
 * 次日起视为已过期；剩余天数按本地时区的自然日计算。
 */
object WhitelistExpiry {
    const val EXPIRING_SOON_DAYS: Long = 7L
    const val MIN_SLIDER_DAYS: Int = 1
    const val MAX_SLIDER_DAYS: Int = 365
    const val DEFAULT_SLIDER_DAYS: Int = 30

    /** 滑动选择下方的快捷档位（天）。 */
    val PRESET_DAYS: List<Int> = listOf(7, 30, 90, 180, 365)

    fun status(
        expiresAt: Long?,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): WhitelistExpiryStatus {
        if (expiresAt == null) return WhitelistExpiryStatus.PERMANENT
        if (expiresAt < nowMillis) return WhitelistExpiryStatus.EXPIRED
        return if (daysRemaining(expiresAt, nowMillis, zone) <= EXPIRING_SOON_DAYS) {
            WhitelistExpiryStatus.EXPIRING_SOON
        } else {
            WhitelistExpiryStatus.VALID
        }
    }

    /** 距到期日的自然日天数；到期日当天为 0，已过期为负数。 */
    fun daysRemaining(
        expiresAt: Long,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val expiryDate = Instant.ofEpochMilli(expiresAt).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(today, expiryDate)
    }

    /** 滑动选择 [days] 天后对应的到期时刻：到期日当天结束（23:59:59.999）。 */
    fun expiryMillisForDays(
        days: Int,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val expiryDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
            .plusDays(days.coerceIn(MIN_SLIDER_DAYS, MAX_SLIDER_DAYS).toLong())
        return expiryDate.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
    }

    /** 已有到期时间换算回滑杆位置（天），无到期/已过期时回到默认档位。 */
    fun sliderDaysForExpiry(
        expiresAt: Long?,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        if (expiresAt == null) return DEFAULT_SLIDER_DAYS
        return daysRemaining(expiresAt, nowMillis, zone)
            .coerceIn(MIN_SLIDER_DAYS.toLong(), MAX_SLIDER_DAYS.toLong())
            .toInt()
    }

    fun isExpired(expiresAt: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean =
        expiresAt != null && expiresAt < nowMillis

    /** 车牌是否命中某条记录（归一化后精确匹配，忽略大小写与首尾空白）。 */
    fun matches(entry: WhitelistEntry, plate: String): Boolean =
        entry.plate.isNotBlank() &&
            Validators.normalizePlate(entry.plate) == Validators.normalizePlate(plate)

    /** 在 [entries] 中查找车牌对应的记录（不区分是否启用/过期），无则返回 null。 */
    fun findEntry(entries: List<WhitelistEntry>, plate: String): WhitelistEntry? =
        entries.firstOrNull { matches(it, plate) }

    /**
     * 识别命中判断：车牌在白名单中、已启用且未过期时返回该记录；
     * 已停用、已过期或不在名单中均返回 null。
     */
    fun findActiveEntry(
        entries: List<WhitelistEntry>,
        plate: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WhitelistEntry? = entries.firstOrNull { entry ->
        matches(entry, plate) && entry.enabled && !isExpired(entry.expiresAt, nowMillis)
    }
}
