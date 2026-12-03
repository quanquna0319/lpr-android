package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.discovery.isHardwareInfoOk
import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
import kotlinx.serialization.json.putJsonArray
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Whitelist transport derived from the C3 firmware's own web UI.
 *
 * The firmware serves /dbopr.php JSON operations in addition to the private BUS used by the
 * Windows SDK. This client is intentionally conservative: it logs in through the same
 * encoder as the camera web page, requires state_code/state == 200, and verifies every write
 * by reading the list back. Failure is reported instead of pretending an unverified change.
 */
class FirmwareHttpWhitelistClient(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    // 白名单接口给更短的上限：部分型号根本没有 /dbopr.php，会让连接挂到读超时，
    // 快速失败后由 FallbackWhitelistClient 转到私有 BUS，避免每次操作都卡十几秒。
    dboprClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build(),
    cookieJar: CookieJar = InMemoryCookieJar(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : WhitelistClient {
    private val client = baseClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val dboprHttp = dboprClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    /** 记录已确认不响应 /dbopr.php 的设备，短期内直接走私有 BUS，避免重复等待超时。 */
    private val dboprUnresponsive = ConcurrentHashMap<String, Long>()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val formMediaType = "application/x-www-form-urlencoded".toMediaType()

    override suspend fun readAll(device: Device, credentials: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
        withContext(Dispatchers.IO) {
            try {
                val base = baseUrl(device)
                val rejection = rejectCredentialHost(base)
                if (rejection != null) return@withContext VzResult.Failed(rejection)
                login(base, credentials)
                VzResult.Confirmed(readAll(base))
            } catch (error: CancellationException) {
                throw error
            } catch (error: ProtocolException) {
                VzResult.Failed("设备白名单登录/响应无效：${error.message ?: "无详细说明"}")
            } catch (error: IOException) {
                VzResult.Failed("无法连接设备网页服务：${error.message ?: "请检查地址、端口和网络"}")
            } catch (error: IllegalArgumentException) {
                VzResult.Failed("设备白名单数据格式无效：${error.message ?: "无详细说明"}")
            } catch (error: Exception) {
                VzResult.Failed("设备白名单响应格式无法识别：${error.message ?: "无详细说明"}")
            }
        }

    override suspend fun replaceAll(
        device: Device,
        credentials: VzCredentials,
        records: List<CameraWhitelistRecord>,
    ): VzResult<Unit> = withContext(Dispatchers.IO) {
        try {
            requireUniquePlates(records)
            val base = baseUrl(device)
            rejectCredentialHost(base)?.let { return@withContext VzResult.Failed(it) }
            login(base, credentials)
            val envelope = buildJsonObject {
                put("cmd", "white_list_operator")
                put("id", "999999")
                put("operator_type", "replace_white_list")
                putJsonArray("white_list_rec") { records.forEach { add(it.toJsonObject()) } }
            }
            requireSuccess(post(base, envelope, "替换白名单"))
            val readback = readAll(base)
            if (!sameRecords(records, readback)) {
                throw ProtocolException("白名单已发送，但设备回读与提交内容不一致")
            }
            VzResult.Confirmed(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProtocolException) {
            // ProtocolException 也是 IOException，必须先捕获，否则会被误报成“无法连接设备网页服务”。
            VzResult.Failed("设备网页白名单响应无效或登录失败：${error.message ?: "无详细说明"}")
        } catch (error: IOException) {
            VzResult.Failed("无法连接设备网页服务：${error.message ?: "请检查地址、端口和网络"}")
        } catch (error: IllegalArgumentException) {
            VzResult.Failed("设备白名单数据格式无效：${error.message ?: "无详细说明"}")
        } catch (error: Exception) {
            VzResult.Failed("设备白名单响应格式无法识别：${error.message ?: "无详细说明"}")
        }
    }

    override suspend fun deletePlates(
        device: Device,
        credentials: VzCredentials,
        plates: List<String>,
    ): VzResult<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalized = plates.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.canonicalPlate() }
            if (normalized.isEmpty()) return@withContext VzResult.Confirmed(Unit)
            val requested = normalized.map { it.canonicalPlate() }.toSet()
            val base = baseUrl(device)
            rejectCredentialHost(base)?.let { return@withContext VzResult.Failed(it) }
            login(base, credentials)
            val before = readAll(base)
            val envelope = buildJsonObject {
                put("cmd", "white_list_operator")
                put("id", "999999")
                put("operator_type", "delete_white_list")
                putJsonArray("plates") { normalized.forEach { add(JsonPrimitive(it)) } }
            }
            requireSuccess(post(base, envelope, "删除白名单"))
            val after = readAll(base)
            if (after.any { it.plate.canonicalPlate() in requested }) {
                throw ProtocolException("删除请求已发送，但设备回读仍包含指定车牌")
            }
            val expectedRemaining = before.filterNot { it.plate.canonicalPlate() in requested }
            if (!sameRecords(expectedRemaining, after)) {
                throw ProtocolException("删除请求已发送，但设备回读显示无关白名单记录发生变化")
            }
            VzResult.Confirmed(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProtocolException) {
            VzResult.Failed("设备白名单操作未完成：${error.message ?: "响应无效"}")
        } catch (error: IOException) {
            VzResult.Failed("无法连接设备网页服务：${error.message ?: "请检查地址、端口和网络"}")
        } catch (error: IllegalArgumentException) {
            VzResult.Failed("设备白名单数据格式无效：${error.message ?: "无详细说明"}")
        } catch (error: Exception) {
            VzResult.Failed("设备白名单响应格式无法识别：${error.message ?: "无详细说明"}")
        }
    }

    private suspend fun login(base: HttpUrl, credentials: VzCredentials) {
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

    private suspend fun readAll(base: HttpUrl): List<CameraWhitelistRecord> {
        val count = buildJsonObject {
            put("cmd", "white_list_operator")
            put("id", "999999")
            put("operator_type", "select_count_by_plate")
            put("plate", "")
        }
        val countResponse = requireSuccess(post(base, count, "读取白名单数量"))
        val total = countResponse["total_count"]?.asIntOrNull()
            ?: countResponse["total"]?.asIntOrNull()
            ?: throw ProtocolException("设备白名单数量字段无效")
        if (total < 0) throw ProtocolException("设备白名单数量无效")

        val records = mutableListOf<CameraWhitelistRecord>()
        var start = 0
        do {
            val pageSize = if (total == 0) PAGE_SIZE else minOf(PAGE_SIZE, total - start)
            val select = buildJsonObject {
                put("cmd", "white_list_operator")
                put("id", "999999")
                put("operator_type", "select_fuzzy")
                put("plate", "")
                put("start_pos", start)
                put("select_count", pageSize)
            }
            val response = requireSuccess(post(base, select, "读取白名单"))
            val pageTotal = response["total_count"]?.asIntOrNull() ?: total
            if (pageTotal != total) throw ProtocolException("读取期间设备白名单数量发生变化，请重试")
            val array = response["dldb_rec"] as? JsonArray ?: throw ProtocolException("设备白名单列表格式错误")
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

    private suspend fun post(base: HttpUrl, envelope: JsonObject, operation: String): JsonObject {
        val hostKey = "${base.host}:${base.port}"
        val unresponsiveSince = dboprUnresponsive[hostKey]
        if (unresponsiveSince != null) {
            if (System.currentTimeMillis() - unresponsiveSince < DBOPR_RETRY_AFTER_MS) {
                throw IOException("该设备网页白名单接口此前无响应，本次直接使用私有 BUS 通道")
            }
            dboprUnresponsive.remove(hostKey)
        }
        val request = Request.Builder()
            .url(base.newBuilder().encodedPath("/dbopr.php").build())
            .header("Accept", "application/json, text/plain, */*")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(envelope.toString().toRequestBody(jsonMediaType))
            .build()
        return try {
            dboprHttp.newCall(request).await().use { response ->
                val body = response.body?.string().orEmpty().trim()
                if (response.code != 200) throw IOException("$operation 失败：HTTP ${response.code}")
                val parsed = json.parseToJsonElement(body) as? JsonObject
                    ?: throw ProtocolException("$operation 返回格式错误")
                dboprUnresponsive.remove(hostKey)
                parsed
            }
        } catch (error: SocketTimeoutException) {
            dboprUnresponsive[hostKey] = System.currentTimeMillis()
            throw IOException("设备网页白名单接口无响应（$operation），该型号可能未启用 /dbopr.php")
        }
    }

    private fun requireSuccess(response: JsonObject): JsonObject {
        val state = response["state_code"]?.asIntOrNull()
            ?: response["state"]?.asIntOrNull()
            ?: throw ProtocolException("设备白名单响应缺少状态码")
        if (state != 200) throw ProtocolException("设备白名单操作被拒绝（state=$state）")
        return response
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

    private fun requireUniquePlates(records: List<CameraWhitelistRecord>) {
        val duplicates = records.groupBy { it.plate.canonicalPlate() }
            .filterValues { it.size > 1 }
            .values.map { it.first().plate }
            .distinct()
        if (duplicates.isNotEmpty()) throw ProtocolException("白名单中存在重复车牌：${duplicates.take(5).joinToString("、")}")
    }

    private fun sameRecords(expected: List<CameraWhitelistRecord>, actual: List<CameraWhitelistRecord>): Boolean {
        if (expected.size != actual.size) return false
        val actualByPlate = actual.associateBy { it.plate.canonicalPlate() }
        return expected.all { record -> actualByPlate[record.plate.canonicalPlate()]?.sameContent(record) == true }
    }

    private fun JsonElement.asIntOrNull(): Int? = (this as? JsonPrimitive)?.let {
        it.intOrNull ?: (it.contentOrNull?.toIntOrNull())
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val DBOPR_RETRY_AFTER_MS = 5 * 60 * 1000L
    }
}
