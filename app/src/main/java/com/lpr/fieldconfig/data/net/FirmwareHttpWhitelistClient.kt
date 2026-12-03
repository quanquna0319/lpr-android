package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.discovery.isHardwareInfoOk
import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Whitelist transport derived from the firmware's own web UI.
 *
 * The firmware serves /dbopr.php JSON operations in addition to the private BUS used by the
 * Windows SDK. The C++ handler DboprHdl requires cmd == "white_list_operator" and forwards the
 * whole request to BUS as {"type": operator_type, "body": request} with a hard-coded 5s BUS
 * timeout. The BUS operator table on this firmware build accepts the web-UI names
 * (select_count_by_plate / select_fuzzy / replace_white_list / delete_white_list /
 * get_white_list_count / select_white_list). Some builds additionally expose aliases such as
 * update_or_add or delete; those are used only as a fallback when the primary name is rejected.
 * Every write is verified by reading the list back; failure is reported instead of pretending an unverified change.
 */
class FirmwareHttpWhitelistClient(
    baseClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    // The BUS handler has a hard-coded 5s timeout, so the HTTP read timeout must leave headroom.
    // A 5s read timeout raced the BUS and produced false "unresponsive" classifications.
    // Some models do not serve /dbopr.php at all; a short connect timeout still fails fast and
    // lets FallbackWhitelistClient switch to the private BUS.
    dboprClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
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

    /** Host -> (timestamp, original failure cause) for endpoints that timed out recently. */
    private val dboprUnresponsive = ConcurrentHashMap<String, Pair<Long, String>>()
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
                VzResult.Failed("设备白名单响应无效：${describe(error)}")
            } catch (error: IOException) {
                VzResult.Failed("设备网页白名单请求失败：${describe(error)}")
            } catch (error: IllegalArgumentException) {
                VzResult.Failed("设备白名单数据格式无效：${describe(error)}")
            } catch (error: Exception) {
                VzResult.Failed("设备白名单响应格式无法识别：${describe(error)}")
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
            postWithFallback(
                base,
                OPERATOR_REPLACE_LEGACY,
                OPERATOR_UPDATE_OR_ADD,
                "替换白名单",
            ) {
                putJsonArray("white_list_rec") { records.forEach { add(it.toJsonObject()) } }
            }
            val readback = readAll(base)
            if (!sameRecords(records, readback)) {
                throw ProtocolException("白名单已发送，但设备回读与提交内容不一致")
            }
            VzResult.Confirmed(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ProtocolException) {
            VzResult.Failed("设备白名单操作未完成：${describe(error)}")
        } catch (error: IOException) {
            VzResult.Failed("设备网页白名单请求失败：${describe(error)}")
        } catch (error: IllegalArgumentException) {
            VzResult.Failed("设备白名单数据格式无效：${describe(error)}")
        } catch (error: Exception) {
            VzResult.Failed("设备白名单响应格式无法识别：${describe(error)}")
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
            postWithFallback(
                base,
                OPERATOR_DELETE_LEGACY,
                OPERATOR_DELETE,
                "删除白名单",
            ) {
                putJsonArray("plates") { normalized.forEach { add(JsonPrimitive(it)) } }
            }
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
            VzResult.Failed("设备白名单操作未完成：${describe(error)}")
        } catch (error: IOException) {
            VzResult.Failed("设备网页白名单请求失败：${describe(error)}")
        } catch (error: IllegalArgumentException) {
            VzResult.Failed("设备白名单数据格式无效：${describe(error)}")
        } catch (error: Exception) {
            VzResult.Failed("设备白名单响应格式无法识别：${describe(error)}")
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
            // 真机实测：登录成功只回 HTTP 200 + body "OK"；Set-Cookie 时有时无，
            // 失败则回 body "FAILED" + Set-Cookie: sessionID=0。判据只能用 body。
            if (response.code != 200 || body.trim() != "OK") {
                throw ProtocolException("设备登录失败，请检查用户名、密码和设备时间")
            }
        }
    }

    private suspend fun readAll(base: HttpUrl): List<CameraWhitelistRecord> {
        val countResponse = postWithFallback(
            base,
            OPERATOR_SELECT_COUNT_BY_PLATE,
            OPERATOR_GET_COUNT_LEGACY,
            "读取白名单数量",
        ) {
            put("plate", "")
        }
        val total = countResponse["total_count"]?.asIntOrNull()
            ?: countResponse["total"]?.asIntOrNull()
            ?: throw ProtocolException("设备白名单数量字段无效")
        if (total < 0) throw ProtocolException("设备白名单数量无效")

        val records = mutableListOf<CameraWhitelistRecord>()
        var start = 0
        do {
            val pageSize = if (total == 0) PAGE_SIZE else minOf(PAGE_SIZE, total - start)
            val response = postWithFallback(
                base,
                OPERATOR_SELECT_FUZZY,
                OPERATOR_SELECT_LEGACY,
                "读取白名单",
            ) {
                put("plate", "")
                put("start_pos", start)
                put("select_count", pageSize)
            }
            val pageTotal = response["total_count"]?.asIntOrNull() ?: total
            if (pageTotal != total) throw ProtocolException("读取期间设备白名单数量发生变化，请重试")
            // 真机实测：白名单为空时设备返回 "dldb_rec":null 而不是 []。
            val array = when (val node = response["dldb_rec"]) {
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

    private fun whitelistEnvelope(operatorType: String, extras: JsonObjectBuilder.() -> Unit): JsonObject =
        buildJsonObject {
            put("cmd", "white_list_operator")
            put("id", "999999")
            put("operator_type", operatorType)
            extras()
        }

    /**
     * Sends the operator name used by the firmware web UI first and retries with the alternate
     * alias only when the device returns a well-formed JSON rejection. DboprHdl reads a single
     * operator_type string and maps it to the BUS "type"; mirror keys in the envelope are ignored
     * by both firmware generations, so a second request is the only reliable compatibility
     * mechanism. Transport failures (timeout / unreachable endpoint) are not retried here because
     * they say nothing about operator support.
     */
    private suspend fun postWithFallback(
        base: HttpUrl,
        operatorType: String,
        legacyOperatorType: String,
        operation: String,
        extras: JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val primary = post(base, whitelistEnvelope(operatorType, extras), operation)
        if (isSuccess(primary)) return primary
        if (legacyOperatorType == operatorType) return primary
        val legacy = post(base, whitelistEnvelope(legacyOperatorType, extras), operation)
        if (isSuccess(legacy)) return legacy
        throw ProtocolException(
            "$operation 被设备拒绝：operator_type=$operatorType 返回 ${stateText(primary)}；" +
                "兼容 operator_type=$legacyOperatorType 返回 ${stateText(legacy)}；设备不支持该白名单操作",
        )
    }

    private suspend fun post(base: HttpUrl, envelope: JsonObject, operation: String): JsonObject {
        val hostKey = "${base.host}:${base.port}"
        val cached = dboprUnresponsive[hostKey]
        if (cached != null) {
            if (System.currentTimeMillis() - cached.first < DBOPR_RETRY_AFTER_MS) {
                throw IOException("该设备网页白名单接口此前无响应，本次直接使用私有 BUS 通道（${cached.second}）")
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
                if (response.code != 200) {
                    val reason = if (response.code == 404) {
                        "不支持 /dbopr.php 端点"
                    } else {
                        "固件不返回结构化错误，已切换到私有 BUS 通道；响应片段=${body.take(RESPONSE_SNIPPET)}"
                    }
                    throw IOException("$operation 失败：HTTP ${response.code}；$reason")
                }
                // DboprHdl returns HTTP 200 with an empty body on failure; it does not emit a
                // structured error. Keep the wording aligned with the other firmware failures.
                if (body.isEmpty()) {
                    throw ProtocolException("$operation 失败：固件不返回结构化错误，已切换到私有 BUS 通道")
                }
                val parsed = try {
                    json.parseToJsonElement(body) as? JsonObject
                } catch (error: Exception) {
                    throw ProtocolException(
                        "$operation 返回格式错误：固件不返回结构化错误，已切换到私有 BUS 通道（${describe(error)}）；" +
                            "响应片段=${body.take(RESPONSE_SNIPPET)}",
                    )
                } ?: throw ProtocolException(
                    "$operation 返回格式错误：固件不返回结构化错误，已切换到私有 BUS 通道；响应片段=${body.take(RESPONSE_SNIPPET)}",
                )
                dboprUnresponsive.remove(hostKey)
                parsed
            }
        } catch (error: ProtocolException) {
            throw error
        } catch (error: SocketTimeoutException) {
            dboprUnresponsive[hostKey] = System.currentTimeMillis() to describe(error)
            throw IOException(
                "网页通道 5 秒内未收到设备响应（$operation）；该机型可能未启用网页白名单，已切换到私有 BUS 通道（${describe(error)}）",
                error,
            )
        } catch (error: IOException) {
            throw IOException("网页白名单接口请求失败（$operation）：${describe(error)}", error)
        }
    }

    private fun isSuccess(response: JsonObject): Boolean = stateOf(response) == 200

    private fun stateOf(response: JsonObject): Int? =
        response["state_code"]?.asIntOrNull() ?: response["state"]?.asIntOrNull()

    private fun stateText(response: JsonObject): String =
        stateOf(response)?.let { "state=$it" } ?: "缺少状态码"

    private fun describe(error: Throwable): String {
        val message = error.message?.takeIf { it.isNotBlank() }
        return if (message == null) error.javaClass.simpleName else "${error.javaClass.simpleName}: $message"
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
        // A five-minute suppression hid devices that had recovered from a transient timeout.
        const val DBOPR_RETRY_AFTER_MS = 30 * 1000L
        const val RESPONSE_SNIPPET = 200

        const val OPERATOR_SELECT_COUNT_BY_PLATE = "select_count_by_plate"
        const val OPERATOR_SELECT_FUZZY = "select_fuzzy"
        // Alias operators present on some builds; probed only when the web-UI operator is rejected.
        const val OPERATOR_UPDATE_OR_ADD = "update_or_add"
        const val OPERATOR_DELETE = "delete"

        const val OPERATOR_GET_COUNT_LEGACY = "get_white_list_count"
        const val OPERATOR_SELECT_LEGACY = "select_white_list"
        const val OPERATOR_REPLACE_LEGACY = "replace_white_list"
        const val OPERATOR_DELETE_LEGACY = "delete_white_list"
    }
}
