package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.data.discovery.isHardwareInfoOk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Selects the private-BUS whitelist wire schema. AUTO falls back only on an explicit rejection or a silent read timeout. */
enum class BusWhitelistSchema { AUTO, NEW, LEGACY }

/** One camera whitelist row with the exact private-BUS field types. */
data class CameraWhitelistRecord(
    val enableTime: String,
    val overdueTime: String,
    val enable: Int,
    val segTimeStart: String,
    val segTimeEnd: String,
    val context: String,
    val plate: String,
    val needAlarm: Int,
    val rawJson: String? = null,
) {
    init {
        require(enable == 0 || enable == 1) { "enable must be 0 or 1" }
        require(needAlarm == 0 || needAlarm == 1) { "need_alarm must be 0 or 1" }
        require(plate.isNotBlank()) { "plate must not be blank" }
        LocalDateTime.parse(enableTime, DATE_TIME)
        LocalDateTime.parse(overdueTime, DATE_TIME)
        LocalTime.parse(segTimeStart, TIME)
        LocalTime.parse(segTimeEnd, TIME)
    }

    fun toJsonObject(): JsonObject = buildJsonObject {
        put("enable_time", enableTime)
        put("overdue_time", overdueTime)
        put("enable", enable)
        put("seg_time_start", segTimeStart)
        put("seg_time_end", segTimeEnd)
        put("context", context)
        put("plate", plate)
        put("need_alarm", needAlarm)
    }

    /**
     * 真机实测（10.0.0.89 / VZ_C 9.1.3.2021111502）：固件把 enable_time / overdue_time 的秒位清零
     * （提交 "2026-12-04 01:23:45"，回读 "2026-12-04 01:23:00"），但 seg_time_start / seg_time_end
     * 的秒位完整保留（"07:11:33" 原样返回）。因此这两个日期时间字段只能按分钟比较，
     * 否则每次写入都必然判定「回读与提交内容不一致」。时段字段仍按秒严格比较。
     */
    fun sameContent(other: CameraWhitelistRecord): Boolean =
        minutePrecision(enableTime) == minutePrecision(other.enableTime) &&
            minutePrecision(overdueTime) == minutePrecision(other.overdueTime) && enable == other.enable &&
            segTimeStart == other.segTimeStart && segTimeEnd == other.segTimeEnd && context == other.context &&
            plate.canonicalPlate() == other.plate.canonicalPlate() && needAlarm == other.needAlarm

    companion object {
        /**
         * Drops the seconds component so firmware-normalized timestamps compare equal.
         * 固件把 enable_time / overdue_time 的秒位清零，这里统一裁到分钟再比较。
         */
        internal fun minutePrecision(value: String): String {
            val text = value.trim()
            return if (text.length >= 19 && text[10] == ' ') text.substring(0, 16) else text
        }

        private val DATE_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)
        private val TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("HH:mm:ss").withResolverStyle(ResolverStyle.STRICT)

        fun fromJsonObject(value: JsonObject): CameraWhitelistRecord = CameraWhitelistRecord(
            enableTime = value.requiredString("enable_time"),
            overdueTime = value.requiredString("overdue_time"),
            enable = value.requiredInt("enable"),
            segTimeStart = value.requiredString("seg_time_start"),
            segTimeEnd = value.requiredString("seg_time_end"),
            context = value.requiredString("context"),
            plate = value.requiredString("plate"),
            needAlarm = value.requiredInt("need_alarm"),
            rawJson = value.toString(),
        )

        private fun JsonObject.requiredString(key: String): String {
            val primitive = this[key] as? JsonPrimitive
            if (primitive == null || !primitive.isString) throw ProtocolException("白名单字段类型错误：$key")
            return primitive.content
        }

        private fun JsonObject.requiredInt(key: String): Int {
            val primitive = this[key] as? JsonPrimitive
            if (primitive == null || primitive.isString) throw ProtocolException("白名单字段类型错误：$key")
            return primitive.intOrNull ?: throw ProtocolException("白名单字段不是整数：$key")
        }
    }
}

/** Strict VZ private-BUS framing: 56 5a 00 00 + u32be length + JSON payload. */
internal object VzBusFrame {
    const val HEADER_SIZE = 8
    const val MAX_PAYLOAD = 0x7D000

    fun encode(payload: ByteArray): ByteArray {
        require(payload.size <= MAX_PAYLOAD) { "BUS payload exceeds 0x7d000" }
        return byteArrayOf(0x56, 0x5A, 0, 0) + ByteArray(4).also { header ->
            header[0] = (payload.size ushr 24).toByte()
            header[1] = (payload.size ushr 16).toByte()
            header[2] = (payload.size ushr 8).toByte()
            header[3] = payload.size.toByte()
        } + payload
    }

    fun payloadLength(header: ByteArray): Int {
        require(header.size == HEADER_SIZE) { "BUS header must be 8 bytes" }
        if (header[0] != 0x56.toByte() || header[1] != 0x5A.toByte() || header[2] != 0.toByte() || header[3] != 0.toByte()) {
            throw ProtocolException("设备返回了无效的 BUS 帧头")
        }
        val length = ((header[4].toLong() and 0xFF) shl 24) or
            ((header[5].toLong() and 0xFF) shl 16) or
            ((header[6].toLong() and 0xFF) shl 8) or
            (header[7].toLong() and 0xFF)
        if (length > MAX_PAYLOAD) throw ProtocolException("设备 BUS 帧超过协议上限")
        return length.toInt()
    }
}

/**
 * Portable whitelist subset of the VzLPRSDK private protocol.
 *
 * HTTP login and every BUS exchange use real sockets. A successful response is never enough:
 * replace/delete methods read the list back and compare it before returning Confirmed.
 */
class VzPrivateWhitelistClient(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    cookieJar: CookieJar = InMemoryCookieJar(),
    private val schema: BusWhitelistSchema = BusWhitelistSchema.AUTO,
    private val busConnectTimeoutMs: Int = 10_000,
    private val busReadTimeoutMs: Int = 12_000,
) : WhitelistClient {
    private val client = baseClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val formMediaType = "application/x-www-form-urlencoded".toMediaType()

    init {
        require(busConnectTimeoutMs > 0 && busReadTimeoutMs > 0) { "BUS timeouts must be positive" }
    }

    override suspend fun readAll(device: Device, credentials: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
        withSession(device, credentials) { attempt -> readAll(attempt) }

    /** Replaces the complete camera list. Callers must confirm this destructive operation. */
    override suspend fun replaceAll(
        device: Device,
        credentials: VzCredentials,
        records: List<CameraWhitelistRecord>,
    ): VzResult<Unit> = withSession(device, credentials, destructive = true) { attempt ->
        requireUniquePlates(records)
        val request = when (attempt.schema) {
            BusWhitelistSchema.LEGACY -> buildJsonObject {
                put("type", "replace_white_list")
                put("id", 1321)
                put("module", WHITELIST_MODULE)
                put("body", buildJsonObject {
                    put("dldb_rec", buildJsonArray { records.forEach { add(it.toJsonObject()) } })
                })
            }
            else -> buildJsonObject {
                put("cmd", WHITELIST_OPERATION)
                put("id", "1321")
                put("operator_type", "update_or_add")
                put("dldb_rec", buildJsonArray { records.forEach { add(it.toJsonObject()) } })
            }
        }
        attempt.markWriteAttempted()
        attempt.session.request(request, "1321", attempt.schema, requireState = true)
        val readback = readAll(attempt)
        if (!sameRecords(records, readback)) {
            throw ProtocolException("白名单已发送，但设备回读与提交内容不一致")
        }
    }

    override suspend fun deletePlates(
        device: Device,
        credentials: VzCredentials,
        plates: List<String>,
    ): VzResult<Unit> = withSession(device, credentials, destructive = true) { attempt ->
        val normalized = plates.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.canonicalPlate() }
        if (normalized.isEmpty()) return@withSession
        val requestedPlates = normalized.map { it.canonicalPlate() }.toSet()
        val before = readAll(attempt)
        val deletedBefore = before.count { it.plate.canonicalPlate() in requestedPlates }
        val request = when (attempt.schema) {
            BusWhitelistSchema.LEGACY -> buildJsonObject {
                put("type", "delete_white_list")
                put("id", 1321)
                put("module", WHITELIST_MODULE)
                put("body", buildJsonObject {
                    put("plates", JsonArray(normalized.map { JsonPrimitive(it) }))
                })
            }
            else -> buildJsonObject {
                put("cmd", WHITELIST_OPERATION)
                put("id", "1321")
                put("operator_type", "delete")
                put("plate", JsonArray(normalized.map { JsonPrimitive(it) }))
            }
        }
        attempt.markWriteAttempted()
        val response = attempt.session.request(
            request,
            "1321",
            attempt.schema,
            requireState = attempt.schema == BusWhitelistSchema.LEGACY,
        )
        validateDeletedCount(response, deletedBefore)
        val after = readAll(attempt)
        if (after.any { it.plate.canonicalPlate() in requestedPlates }) {
            throw ProtocolException("删除请求已发送，但设备回读仍包含指定车牌")
        }
        val expectedRemaining = before.filterNot { it.plate.canonicalPlate() in requestedPlates }
        if (!sameRecords(expectedRemaining, after)) {
            throw ProtocolException("删除请求已发送，但设备回读显示无关白名单记录发生变化")
        }
    }

    private suspend fun <T> withSession(
        device: Device,
        credentials: VzCredentials,
        destructive: Boolean = false,
        block: suspend (BusAttempt) -> T,
    ): VzResult<T> = withContext(Dispatchers.IO) {
        val base = try {
            baseUrl(device)
        } catch (error: ProtocolException) {
            return@withContext VzResult.Failed(error.message ?: "设备地址无效")
        }
        val host = try {
            validatedHost(base)
        } catch (error: ProtocolException) {
            return@withContext VzResult.Failed(error.message ?: "设备地址不在私有网络")
        }
        val modes = when (schema) {
            BusWhitelistSchema.AUTO -> listOf(BusWhitelistSchema.NEW, BusWhitelistSchema.LEGACY)
            BusWhitelistSchema.NEW -> listOf(BusWhitelistSchema.NEW)
            BusWhitelistSchema.LEGACY -> listOf(BusWhitelistSchema.LEGACY)
        }
        var autoFailure: String? = null

        modes.forEach { mode ->
            var attempt: BusAttempt? = null
            var session: BusSession? = null
            try {
                httpLogin(base, credentials)
                session = BusSession(host, device.busPort, busConnectTimeoutMs, busReadTimeoutMs)
                attempt = BusAttempt(session, mode)
                authenticate(attempt, credentials.username)
                return@withContext VzResult.Confirmed(block(attempt))
            } catch (error: CancellationException) {
                throw error
            } catch (error: SchemaRejectedException) {
                val detail = error.message ?: "设备明确拒绝了当前白名单协议"
                if (schema == BusWhitelistSchema.AUTO && mode == BusWhitelistSchema.NEW && attempt?.writeAttempted != true) {
                    autoFailure = detail
                    return@forEach
                }
                if (schema == BusWhitelistSchema.AUTO && mode == BusWhitelistSchema.NEW) {
                    return@withContext VzResult.Failed("新固件写入已被明确拒绝，停止 AUTO 回退以避免重复应用：$detail")
                }
                return@withContext VzResult.Failed(detail)
            } catch (error: BusReadTimeoutException) {
                val detail = error.message ?: "BUS 读取超时"
                if (schema == BusWhitelistSchema.AUTO && mode == BusWhitelistSchema.NEW && attempt?.writeAttempted != true) {
                    autoFailure = detail
                    return@forEach
                }
                if (destructive && attempt?.writeAttempted == true) {
                    return@withContext VzResult.Failed("写入后读取超时，已停止以避免重复应用：$detail")
                }
                return@withContext VzResult.Failed(detail)
            } catch (error: ProtocolException) {
                return@withContext VzResult.Failed(error.message ?: "设备白名单协议响应无效")
            } catch (error: IOException) {
                val detail = "${error.javaClass.simpleName}: ${error.message ?: "无消息"}"
                return@withContext VzResult.Failed("设备私有 BUS I/O 失败：$detail")
            } catch (error: IllegalArgumentException) {
                return@withContext VzResult.Failed("设备白名单数据格式无效：${error.message ?: "无消息"}")
            } catch (error: Exception) {
                val detail = "${error.javaClass.simpleName}: ${error.message ?: "无消息"}"
                return@withContext VzResult.Failed("设备白名单响应格式无法识别：$detail")
            } finally {
                session?.close()
            }
        }
        VzResult.Failed(
            "新固件白名单协议不可用：${autoFailure ?: "未知原因"}；旧协议尝试也未成功" +
                if (destructive) "（未确认写入，未重复发送）" else "",
        )
    }

    private suspend fun httpLogin(base: HttpUrl, credentials: VzCredentials) {
        val hardwareRequest = Request.Builder()
            .url(base.newBuilder().encodedPath("/vb.htm").encodedQuery("gethwinfo").build())
            .get()
            .build()
        client.newCall(hardwareRequest).await().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code != 200 || !isHardwareInfoOk(body)) {
                throw ProtocolException("设备硬件信息/会话初始化失败")
            }
        }

        val encoded = VzLoginEncoder.encode(credentials.username, credentials.password)
        val request = Request.Builder()
            .url(base.newBuilder().encodedPath("/login.php").build())
            .header("Authorization", Credentials.basic(credentials.username, credentials.password))
            .header("Accept", "*/*")
            .post(encoded.toRequestBody(formMediaType))
            .build()
        client.newCall(request).await().use { response ->
            val body = response.body?.string().orEmpty()
            // 真机实测：成功只回 body "OK"，失败回 "FAILED"；Set-Cookie 不可作为判据。
            if (response.code != 200 || body.trim() != "OK") {
                throw ProtocolException("设备登录失败，请检查用户名、密码和设备时间")
            }
        }
    }

    private suspend fun authenticate(attempt: BusAttempt, username: String) {
        val session = attempt.session
        val legacy = attempt.schema == BusWhitelistSchema.LEGACY
        val startRequest = buildJsonObject {
            put("cmd", "start_login")
            put("id", JsonPrimitive(if (legacy) "12345" else "12345"))
            if (legacy) {
                put("module", "TCP_BUS_REQUEST")
                put("block_flag", 1)
            }
        }
        val startResponse = session.request(startRequest, "12345", attempt.schema, requireState = true)
        var signature = startResponse.loginChallenge().signature
        var signatureFromGetEms = false

        if (signature.isNullOrBlank() && !legacy) {
            try {
                val emsRequest = buildJsonObject {
                    put("cmd", "get_ems")
                    put("id", "132157")
                }
                val emsResponse = session.request(emsRequest, "132157", attempt.schema, requireState = true)
                signature = emsResponse.loginChallenge().signature
                signatureFromGetEms = !signature.isNullOrBlank()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: IOException) {
                // Older firmware does not implement get_ems; keep the legacy HMAC20 path below.
            } catch (_: Exception) {
                // Malformed get_ems response is also treated as unsupported.
            }
        }
        if (signature.isNullOrBlank()) {
            // No firmware in this branch publishes a challenge; there is nothing to authenticate against.
            return
        }

        val newAuthentication = newFirmwareAuthentication(signature)
        val legacyAuthentication = VzHash.loginAuth(username, signature)
        val newRequest = buildJsonObject {
            put("cmd", "login_authentication")
            put("id", "132156")
            if (!legacy) {
                put("authentication", newAuthentication)
            } else {
                put("module", "TCP_BUS_REQUEST")
                put("block_flag", 1)
                put("authentication", legacyAuthentication)
                put("encrypt_method", 12345)
            }
        }
        try {
            session.request(newRequest, "132156", attempt.schema, requireState = true)
            return
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: SchemaRejectedException) {
            // request() maps every non-200 state under NEW to SchemaRejectedException, including
            // an authentication rejection. Only authentication has a second defined HMAC path;
            // a business-level rejection still propagates to the AUTO schema fallback.
            if (legacy || signatureFromGetEms) throw error
        } catch (error: ProtocolException) {
            if (legacy || signatureFromGetEms) {
                // The primary path is the only defined path when the signature came from get_ems.
                throw ProtocolException("设备登录鉴权被拒绝：${error.message}")
            }
        }

        // Some firmware publishes a signature from start_login but still expects the legacy HMAC20 login.
        val fallbackRequest = buildJsonObject {
            put("cmd", "login_authentication")
            put("id", "132156")
            put("authentication", legacyAuthentication)
        }
        try {
            session.request(fallbackRequest, "132156", attempt.schema, requireState = true)
        } catch (error: ProtocolException) {
            throw ProtocolException("设备登录鉴权被拒绝：${error.message}")
        }
        return
    }

    /**
     * Firmware evidence (p-auth2 VA-level check): CheckUserKey @VA 0x29605c passes
     * authManager+0x48 (encrypt_key/user_key) as the HMAC key and authManager+0x18
     * (signature published by GetEncryptInfoJson @VA 0x29614c) as the message to
     * HmacSha1ToBase64 @VA 0x4b599c. Default encrypt_key is "123456789" @VA 0x296cec;
     * "12345678-87654321" is the default device_sn/prime-key seed at +0x30, not the
     * HMAC key. This helper is the single place to adjust if that evidence changes.
     */
    private fun newFirmwareAuthentication(signature: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(ENCRYPT_KEY.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(signature.toByteArray(Charsets.UTF_8)))
    }

    private suspend fun readAll(attempt: BusAttempt): List<CameraWhitelistRecord> =
        if (attempt.schema == BusWhitelistSchema.LEGACY) readAllLegacy(attempt.session) else readAllNew(attempt.session)

    private suspend fun readAllLegacy(session: BusSession): List<CameraWhitelistRecord> {
        val countRequest = buildJsonObject {
            put("type", "get_white_list_count")
            put("id", 999999)
            put("module", WHITELIST_MODULE)
            put("body", buildJsonObject { put("plate", "") })
        }
        val countResponse = session.request(countRequest, "999999", BusWhitelistSchema.LEGACY, requireState = true)
        val total = countResponse.requiredObject("body").requiredInt("total_count")
        if (total < 0) throw ProtocolException("设备白名单数量无效")

        val records = mutableListOf<CameraWhitelistRecord>()
        var start = 0
        do {
            val pageSize = if (total == 0) PAGE_SIZE else minOf(PAGE_SIZE, total - start)
            val selectRequest = buildJsonObject {
                put("type", "select_white_list")
                put("id", 1321)
                put("module", WHITELIST_MODULE)
                put("body", buildJsonObject {
                    put("plate", "")
                    put("start_pos", start)
                    put("select_count", pageSize)
                })
            }
            val response = session.request(selectRequest, "1321", BusWhitelistSchema.LEGACY, requireState = true)
            val body = response.requiredObject("body")
            val pageTotal = body.requiredInt("total_count")
            if (pageTotal != total) throw ProtocolException("读取期间设备白名单数量发生变化，请重试")
            // 真机实测：白名单为空时设备返回 "dldb_rec":null 而不是 []。
            val array = when (val node = body["dldb_rec"]) {
                null, JsonNull -> JsonArray(emptyList())
                is JsonArray -> node
                else -> throw ProtocolException("设备白名单列表格式错误")
            }
            if (array.size > pageSize) throw ProtocolException("设备返回的白名单分页大小超出请求")
            if (array.isEmpty()) {
                if (total == 0) break
                throw ProtocolException("设备白名单读取不完整")
            }
            array.forEach { element ->
                val value = element as? JsonObject ?: throw ProtocolException("设备白名单记录格式错误")
                records += CameraWhitelistRecord.fromJsonObject(value)
            }
            start += array.size
        } while (start < total)
        if (records.size != total) throw ProtocolException("设备白名单读取不完整")
        requireUniquePlates(records)
        return records
    }

    /**
     * New firmware: every field is top-level. The dispatcher echoes cmd/id/state_code, and the
     * whitelist handler echoes operator_type. select_count does not read any request field.
     */
    private suspend fun readAllNew(session: BusSession): List<CameraWhitelistRecord> {
        val countRequest = buildJsonObject {
            put("cmd", WHITELIST_OPERATION)
            put("id", "999999")
            put("operator_type", "select_count")
        }
        val countResponse = session.request(countRequest, "999999", BusWhitelistSchema.NEW, requireState = true)
        val total = countResponse.fieldInt("total_count") ?: throw ProtocolException("设备白名单数量字段无效")
        if (total < 0) throw ProtocolException("设备白名单数量无效")

        val records = mutableListOf<CameraWhitelistRecord>()
        var start = 0
        do {
            val pageSize = if (total == 0) PAGE_SIZE else minOf(PAGE_SIZE, total - start)
            val selectRequest = buildJsonObject {
                put("cmd", WHITELIST_OPERATION)
                put("id", "1321")
                put("operator_type", "select_fuzzy")
                put("plate", "")
                put("start_pos", start)
                put("select_count", pageSize)
            }
            val response = session.request(selectRequest, "1321", BusWhitelistSchema.NEW, requireState = true)
            val pageTotal = response.fieldInt("total_count")
            if (pageTotal != null && pageTotal != total) {
                throw ProtocolException("读取期间设备白名单数量发生变化，请重试")
            }
            val rows = response.parseRecords(required = total > 0)
            if (rows.size > pageSize) throw ProtocolException("设备返回的白名单分页大小超出请求")
            if (rows.isEmpty() && total > 0) throw ProtocolException("设备白名单读取不完整")
            records += rows
            start += rows.size
        } while (start < total)
        if (records.size != total) throw ProtocolException("设备白名单读取不完整")
        requireUniquePlates(records)
        return records
    }

    private fun sameRecords(expected: List<CameraWhitelistRecord>, actual: List<CameraWhitelistRecord>): Boolean {
        if (expected.size != actual.size) return false
        val actualByPlate = actual.associateBy { it.plate.canonicalPlate() }
        return expected.all { record -> actualByPlate[record.plate.canonicalPlate()]?.sameContent(record) == true }
    }

    private fun requireUniquePlates(records: List<CameraWhitelistRecord>) {
        val duplicates = records.groupBy { it.plate.canonicalPlate() }
            .filterValues { it.size > 1 }
            .values.map { it.first().plate }
            .distinct()
        if (duplicates.isNotEmpty()) throw ProtocolException("白名单包含重复车牌：" + duplicates.sorted().joinToString("、"))
    }

    /** `deleted` is absent on the new firmware; when present it must still match the pre-change snapshot. */
    private fun validateDeletedCount(response: JsonObject, expectedDeleted: Int) {
        val deleted = response.fieldInt("deleted") ?: return
        if (deleted < 0) throw ProtocolException("设备删除响应 deleted 字段无效")
        if (deleted != expectedDeleted) {
            throw ProtocolException("设备删除响应 deleted 数量与删除前快照不一致")
        }
    }

    private fun baseUrl(device: Device): HttpUrl {
        val host = device.host.trim()
        if (host.isEmpty()) throw ProtocolException("设备地址不能为空")
        val candidate = if (host.contains("://")) host else "http://$host"
        val parsed = candidate.toHttpUrlOrNull() ?: throw ProtocolException("设备地址格式无效")
        return try {
            parsed.newBuilder().port(device.httpPort).build()
        } catch (_: IllegalArgumentException) {
            throw ProtocolException("设备地址或端口格式无效")
        }
    }

    private fun validatedHost(base: HttpUrl): String {
        val host = base.host.lowercase(Locale.ROOT)
        if (host == "localhost") return host
        val match = IPV4_PATTERN.matchEntire(host)
            ?: throw ProtocolException("设备地址必须是本地或私有 IPv4 地址（不支持 IPv6 或其他主机名）")
        val octets = match.groupValues.drop(1).map { it.toInt() }
        if (octets.any { it !in 0..255 }) {
            throw ProtocolException("设备 IPv4 地址格式无效")
        }
        val first = octets[0]
        val second = octets[1]
        val allowed = first == 10 || first == 127 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            (first == 169 && second == 254)
        if (!allowed) throw ProtocolException("拒绝向公网 IPv4 地址发送设备凭据；请使用本地或私有网络地址")
        return host
    }

    private class BusAttempt(
        val session: BusSession,
        val schema: BusWhitelistSchema,
    ) {
        var writeAttempted: Boolean = false
            private set

        fun markWriteAttempted() {
            writeAttempted = true
        }
    }

    private inner class BusSession(
        host: String,
        port: Int,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ) : Closeable {
        private val socket: Socket
        private val input: DataInputStream
        private val output: DataOutputStream

        init {
            socket = Socket()
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            socket.soTimeout = readTimeoutMs
            input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            output = DataOutputStream(socket.getOutputStream())
        }

        suspend fun request(
            payload: JsonObject,
            expectedId: Any,
            schema: BusWhitelistSchema,
            requireState: Boolean,
        ): JsonObject {
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            output.write(VzBusFrame.encode(bytes))
            output.flush()
            repeat(8) {
                val response = readFrame()
                if (!matchesRequest(payload, response)) return@repeat
                val state = response.responseState()
                if (state != null && state != 200) {
                    val observedId = response.fieldElement("id")?.primitiveText().orEmpty()
                    val detail = "设备拒绝了白名单请求（state=$state，请求 id=$expectedId，响应 id=$observedId）"
                    if (schema == BusWhitelistSchema.NEW) throw SchemaRejectedException(detail)
                    throw ProtocolException(detail)
                }
                if (requireState && state == null) throw ProtocolException("设备响应缺少状态码")
                // 部分固件不回显请求 id，而是填入自己的序列号。每个操作都是新建连接、单帧在途，
                // 操作类型和 cmd 已经能唯一对上，因此 id 不一致只记录在诊断信息里，不判失败。
                return response
            }
            throw ProtocolException("设备未返回匹配的白名单响应")
        }

        private fun matchesRequest(request: JsonObject, response: JsonObject): Boolean {
            val requestCmd = request.fieldElement("cmd")?.primitiveText()
            if (requestCmd != null) {
                if (!sameJsonScalar(response["cmd"], requestCmd)) return false
                val requestOperation = request.fieldElement("operator_type")?.primitiveText()
                val responseOperation = response.fieldElement("operator_type")?.primitiveText()
                return requestOperation == null || responseOperation == null || requestOperation == responseOperation
            }
            val requestType = request.fieldElement("type")?.primitiveText()
            return requestType != null && sameJsonScalar(response["type"], requestType)
        }

        private fun readFrame(): JsonObject {
            val header = ByteArray(VzBusFrame.HEADER_SIZE)
            try {
                input.readFully(header)
                val length = VzBusFrame.payloadLength(header)
                val payload = ByteArray(length)
                input.readFully(payload)
                val element = Json.parseToJsonElement(payload.toString(Charsets.UTF_8))
                return element as? JsonObject ?: throw ProtocolException("设备 BUS 响应不是 JSON 对象")
            } catch (error: SocketTimeoutException) {
                throw BusReadTimeoutException("BUS 读取超时（SocketTimeoutException: ${error.message ?: "Read timed out"}）")
            }
        }

        override fun close() {
            try {
                socket.close()
            } catch (_: IOException) {
                // Closing a failed session must not mask the original protocol error.
            }
        }
    }

    private data class LoginChallenge(val activeId: String?, val signature: String?)

    /**
     * Legacy start_login responses may carry fields at the top level or under body; active_id
     * can be numeric, so primitiveText reads both string and numeric primitives.
     */
    private fun JsonObject.loginChallenge(): LoginChallenge = LoginChallenge(
        activeId = fieldElement("active_id")?.primitiveText(),
        signature = fieldElement("signature")?.primitiveText(),
    )

    private fun JsonElement.primitiveText(): String? =
        (this as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.fieldElement(key: String): JsonElement? =
        this[key] ?: (this["body"] as? JsonObject)?.get(key)

    private fun JsonObject.fieldInt(key: String): Int? {
        val primitive = fieldElement(key) as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.intOrNull
    }

    private fun JsonObject.responseState(): Int? = fieldInt("state") ?: fieldInt("state_code")

    /** Accepts an array of objects, a JSON string containing an array, or a double-encoded JSON string. */
    private fun JsonObject.parseRecords(required: Boolean): List<CameraWhitelistRecord> {
        val element = fieldElement("dldb_rec")
        if (element == null) {
            if (required) throw ProtocolException("设备白名单响应缺少 dldb_rec")
            return emptyList()
        }
        val array = when (element) {
            is JsonArray -> element
            is JsonPrimitive -> parseJsonLike(element.content) as? JsonArray
                ?: throw ProtocolException("设备白名单列表格式错误")
            else -> throw ProtocolException("设备白名单列表格式错误")
        }
        return array.map { row ->
            val value = when (row) {
                is JsonObject -> row
                is JsonPrimitive -> parseJsonLike(row.content) as? JsonObject
                    ?: throw ProtocolException("设备白名单记录格式错误")
                else -> throw ProtocolException("设备白名单记录格式错误")
            }
            CameraWhitelistRecord.fromJsonObject(value)
        }
    }

    private fun parseJsonLike(text: String): JsonElement {
        val first = try {
            Json.parseToJsonElement(text)
        } catch (_: Exception) {
            throw ProtocolException("设备白名单响应包含无效 JSON 字符串")
        }
        if (first is JsonPrimitive && first.isString) {
            val inner = first.content
            if (inner.startsWith("{") || inner.startsWith("[")) {
                return try {
                    Json.parseToJsonElement(inner)
                } catch (_: Exception) {
                    throw ProtocolException("设备白名单响应包含无效 JSON 字符串")
                }
            }
        }
        return first
    }

    private fun JsonObject.requiredInt(key: String): Int {
        val value = this[key] as? JsonPrimitive
        if (value == null || value.isString) throw ProtocolException("设备响应字段类型错误：$key")
        return value.intOrNull ?: throw ProtocolException("设备响应字段不是整数：$key")
    }

    private fun JsonObject.requiredObject(key: String): JsonObject =
        this[key] as? JsonObject ?: throw ProtocolException("设备响应缺少对象：$key")

    private fun sameJsonScalar(actual: JsonElement?, expected: Any): Boolean =
        (actual as? JsonPrimitive)?.contentOrNull == expected.toString()

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response)
                else response.close()
            }
        })
        continuation.invokeOnCancellation { cancel() }
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val WHITELIST_MODULE = "BUS_WHITE_LIST_REQUEST"
        const val WHITELIST_OPERATION = "white_list_operator"
        const val ENCRYPT_KEY = "123456789"
        val IPV4_PATTERN = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    }
}

private class BusReadTimeoutException(message: String) : IOException(message)

/** A well-formed NEW-schema response with a non-success state; safe to retry LEGACY when no write was attempted. */
private class SchemaRejectedException(message: String) : ProtocolException(message)

internal open class ProtocolException(message: String) : IOException(message)
