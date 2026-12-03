package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.discovery.isHardwareInfoOk
import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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

    fun sameContent(other: CameraWhitelistRecord): Boolean =
        enableTime == other.enableTime && overdueTime == other.overdueTime && enable == other.enable &&
            segTimeStart == other.segTimeStart && segTimeEnd == other.segTimeEnd && context == other.context &&
            plate.canonicalPlate() == other.plate.canonicalPlate() && needAlarm == other.needAlarm

    companion object {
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
) : WhitelistClient {
    private val client = baseClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val formMediaType = "application/x-www-form-urlencoded".toMediaType()

    override suspend fun readAll(device: Device, credentials: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
        withSession(device, credentials) { session -> readAll(session) }

    /** Replaces the complete camera list. Callers must confirm this destructive operation. */
    override suspend fun replaceAll(
        device: Device,
        credentials: VzCredentials,
        records: List<CameraWhitelistRecord>,
    ): VzResult<Unit> = withSession(device, credentials) { session ->
        requireUniquePlates(records)
        val request = buildJsonObject {
            put("type", "replace_white_list")
            put("id", 1321)
            put("module", WHITELIST_MODULE)
            put("body", buildJsonObject {
                put("dldb_rec", buildJsonArray { records.forEach { add(it.toJsonObject()) } })
            })
        }
        session.request(request, "type", 1321, requireState = true)
        val readback = readAll(session)
        if (!sameRecords(records, readback)) {
            throw ProtocolException("白名单已发送，但设备回读与提交内容不一致")
        }
    }

    override suspend fun deletePlates(
        device: Device,
        credentials: VzCredentials,
        plates: List<String>,
    ): VzResult<Unit> = withSession(device, credentials) { session ->
        val normalized = plates.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.canonicalPlate() }
        if (normalized.isEmpty()) return@withSession
        val requestedPlates = normalized.map { it.canonicalPlate() }.toSet()
        val before = readAll(session)
        val deletedBefore = before.count { it.plate.canonicalPlate() in requestedPlates }
        val request = buildJsonObject {
            put("type", "delete_white_list")
            put("id", 1321)
            put("module", WHITELIST_MODULE)
            put("body", buildJsonObject {
                put("plates", JsonArray(normalized.map { JsonPrimitive(it) }))
            })
        }
        val response = session.request(request, "type", 1321, requireState = true)
        validateDeletedCount(response, deletedBefore)
        val after = readAll(session)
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
        block: suspend (BusSession) -> T,
    ): VzResult<T> = withContext<VzResult<T>>(Dispatchers.IO) {
        var session: BusSession? = null
        try {
            val base = baseUrl(device)
            val host = validatedHost(base)
            httpLogin(base, credentials)
            session = BusSession(host, device.busPort)
            startLogin(session, credentials.username)
            VzResult.Confirmed(block(session))
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProtocolException) {
            VzResult.Failed(error.message ?: "设备白名单协议响应无效")
        } catch (_: IOException) {
            VzResult.Failed("无法连接设备私有 BUS，请检查地址、端口和网络")
        } catch (_: IllegalArgumentException) {
            VzResult.Failed("设备白名单数据格式无效")
        } catch (_: Exception) {
            VzResult.Failed("设备白名单响应格式无法识别")
        } finally {
            session?.close()
        }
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
            if (response.code != 200 || body.trim() != "OK" || !response.headers("Set-Cookie").any()) {
                throw ProtocolException("设备登录失败，请检查用户名、密码和设备时间")
            }
        }
    }

    private suspend fun startLogin(session: BusSession, username: String) {
        val start = buildJsonObject {
            put("cmd", "start_login")
            put("id", 12345)
            put("module", "TCP_BUS_REQUEST")
            put("block_flag", 1)
        }
        val startResponse = session.request(start, "cmd", 12345, requireState = true)
        val challenge = startResponse.loginChallenge()
        val signature = challenge.signature
        if (signature.isNullOrBlank()) {
            // 固件 tcp_rx_app 的鉴权级别包含 "none encrypt"（见字符串表 LoginAuth/none encrypt），
            // 此时 start_login 只回状态码、不下发挑战。直接进入业务请求，由设备自行决定是否拒绝；
            // 读取结果和写后回读仍然是唯一的成功依据。
            return
        }
        if (challenge.activeId.isNullOrBlank()) {
            throw ProtocolException("设备登录挑战缺少 active_id：${startResponse.diagnostic()}")
        }

        val authentication = buildJsonObject {
            put("cmd", "login_authentication")
            put("id", "132156")
            put("module", "TCP_BUS_REQUEST")
            put("block_flag", 1)
            put("authentication", VzHash.loginAuth(username, signature))
            put("encrypt_method", 12345)
        }
        try {
            session.request(authentication, "cmd", "132156", requireState = true)
        } catch (error: ProtocolException) {
            throw ProtocolException("设备登录鉴权被拒绝：${error.message}")
        }
    }

    private suspend fun readAll(session: BusSession): List<CameraWhitelistRecord> {
        val countRequest = buildJsonObject {
            put("type", "get_white_list_count")
            put("id", 999999)
            put("module", WHITELIST_MODULE)
            put("body", buildJsonObject { put("plate", "") })
        }
        val countResponse = session.request(countRequest, "type", 999999, requireState = true)
        val countBody = countResponse.requiredObject("body")
        val total = countBody.requiredInt("total_count")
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
            val response = session.request(selectRequest, "type", 1321, requireState = true)
            val body = response.requiredObject("body")
            val pageTotal = body.requiredInt("total_count")
            if (pageTotal != total) throw ProtocolException("读取期间设备白名单数量发生变化，请重试")
            val array = body["dldb_rec"] as? JsonArray ?: throw ProtocolException("设备白名单列表格式错误")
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

    private fun validateDeletedCount(response: JsonObject, expectedDeleted: Int) {
        val bodyElement = response["body"] ?: return
        val body = bodyElement as? JsonObject ?: throw ProtocolException("设备删除响应正文格式错误")
        val deletedElement = body["deleted"] ?: return
        val deleted = (deletedElement as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw ProtocolException("设备删除响应 deleted 字段不是整数")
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

    private inner class BusSession(
        host: String,
        port: Int,
    ) : Closeable {
        private val socket: Socket
        private val input: DataInputStream
        private val output: DataOutputStream

        init {
            socket = Socket()
            socket.connect(InetSocketAddress(host, port), 10_000)
            socket.soTimeout = 12_000
            input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            output = DataOutputStream(socket.getOutputStream())
        }

        suspend fun request(
            payload: JsonObject,
            matchKey: String,
            expectedId: Any,
            requireState: Boolean,
        ): JsonObject {
            val bytes = payload.toString().toByteArray(Charsets.UTF_8)
            output.write(VzBusFrame.encode(bytes))
            output.flush()
            val expectedModule = (payload["module"] as? JsonPrimitive)?.contentOrNull
                ?: throw ProtocolException("设备请求缺少模块")
            val expectedOperation = (payload[matchKey] as? JsonPrimitive)?.contentOrNull
                ?: throw ProtocolException("设备请求缺少操作类型")
            repeat(8) {
                val response = readFrame()
                if (sameJsonScalar(response[matchKey], expectedOperation)) {
                    val responseModule = response["module"]
                    if (responseModule != null && !sameJsonScalar(responseModule, expectedModule)) {
                        throw ProtocolException("设备响应模块不匹配")
                    }
                    // 部分固件不回显请求 id，而是填入自己的序列号。每个操作都是新建连接、单帧在途，
                    // 操作类型和模块已经能唯一对上，因此 id 不一致只记录在诊断信息里，不判失败。
                    if (requireState) {
                        val statePrimitive = (response["state"] ?: response["state_code"]) as? JsonPrimitive
                        val state = statePrimitive?.intOrNull
                            ?: throw ProtocolException("设备响应缺少状态码")
                        if (state != 200) {
                            val observedId = (response["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                            throw ProtocolException("设备拒绝了白名单请求（state=$state，请求 id=$expectedId，响应 id=$observedId）")
                        }
                    }
                    return response
                }
            }
            throw ProtocolException("设备未返回匹配的白名单响应")
        }

        private fun readFrame(): JsonObject {
            val header = ByteArray(VzBusFrame.HEADER_SIZE)
            input.readFully(header)
            val length = VzBusFrame.payloadLength(header)
            val payload = ByteArray(length)
            input.readFully(payload)
            val element = Json.parseToJsonElement(payload.toString(Charsets.UTF_8))
            return element as? JsonObject ?: throw ProtocolException("设备 BUS 响应不是 JSON 对象")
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
     * 固件的 start_login 响应有两种形态：字段在顶层，或包在 body 里；active_id 是数字
     * （模板见 tcp_rx_app @0x8bbe1：`{"active_id":0,...}`），不能当成字符串读。
     */
    private fun JsonObject.loginChallenge(): LoginChallenge {
        val body = this["body"] as? JsonObject
        return LoginChallenge(
            activeId = scalarText("active_id") ?: body?.scalarText("active_id"),
            signature = scalarText("signature") ?: body?.scalarText("signature"),
        )
    }

    private fun JsonObject.scalarText(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun JsonObject.diagnostic(): String = toString().take(DIAGNOSTIC_LIMIT)

    private fun JsonObject.requiredString(key: String): String {
        val value = this[key] as? JsonPrimitive
        if (value == null || !value.isString || value.content.isBlank()) {
            throw ProtocolException("设备响应缺少有效字段：$key")
        }
        return value.content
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
        const val DIAGNOSTIC_LIMIT = 320
        val IPV4_PATTERN = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")
    }
}


internal class ProtocolException(message: String) : IOException(message)
