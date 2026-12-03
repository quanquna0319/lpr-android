package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import com.lpr.fieldconfig.domain.BitrateMode
import com.lpr.fieldconfig.domain.EncodeParams
import com.lpr.fieldconfig.domain.FirmwareVersion
import com.lpr.fieldconfig.domain.ManualPlateResult
import com.lpr.fieldconfig.domain.ManualResultParams
import com.lpr.fieldconfig.domain.NetworkConfig
import com.lpr.fieldconfig.domain.OsdParams
import com.lpr.fieldconfig.domain.ProbeResult
import com.lpr.fieldconfig.domain.RuleDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Transient credentials. The redacted toString prevents accidental password disclosure. */
data class VzCredentials(
    val username: String,
    val password: String,
) {
    override fun toString(): String = "VzCredentials(username=$username, password=***)"
}

/** A confirmed value, an unacknowledged HTTP 200, or a safe user-facing failure. */
sealed interface VzResult<out T> {
    data class Confirmed<T>(val value: T) : VzResult<T>
    data class SentUnverified<T>(val value: T? = null) : VzResult<T>
    data class Failed(val message: String) : VzResult<Nothing>
}

/** Process-local cookie jar. A device session normally lives only for one app process. */
class InMemoryCookieJar : CookieJar {
    private val cookies = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val key = url.topPrivateHost()
        val current = this.cookies[key].orEmpty().toMutableList()
        cookies.forEach { incoming ->
            current.removeAll { it.name == incoming.name && it.path == incoming.path && it.domain == incoming.domain }
            if (incoming.expiresAt > System.currentTimeMillis()) current += incoming
        }
        this.cookies[key] = current
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        return cookies[url.topPrivateHost()].orEmpty().filter { it.matches(url) && it.expiresAt > now }
    }

    fun clear() = cookies.clear()

    private fun HttpUrl.topPrivateHost(): String = host.lowercase(Locale.ROOT) + ":" + port
}

/**
 * Minimal Vzicar HTTP client for the verified /vb.htm and AVS JSON endpoints.
 *
 * Protocol notes:
 * - AVS getters are exactly {"type":"AVS_GET_*"}; the channel is carried by the query string.
 * - DLL disassembly proves setter envelopes use a body object. Encode stores its inner
 *   parameter object as a JSON string in body.encode_param; OSD and manual results use
 *   body.osd_param and body.manu_results respectively.
 * - Response schemas vary, so parsing accepts several common envelopes and never treats a
 *   bare HTTP 200 as confirmation.
 * - /login.php is attempted only after a 401/403 and only when credentials are supplied,
 *   as required by specs/ANDROID_SPEC.md.
 */
class VzHttpClient(
    baseClient: OkHttpClient = OkHttpClient(),
    cookieJar: CookieJar = InMemoryCookieJar(),
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .cookieJar(cookieJar)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val formMediaType = "application/x-www-form-urlencoded".toMediaType()

    suspend fun probe(device: Device, credentials: VzCredentials? = null): VzResult<ProbeResult> =
        when (val result = readFirmware(device, credentials)) {
            is VzResult.Confirmed -> VzResult.Confirmed(ProbeResult(reachable = true, firmware = result.value))
            is VzResult.SentUnverified -> VzResult.SentUnverified(ProbeResult(reachable = true))
            is VzResult.Failed -> result
        }

    suspend fun readNetwork(device: Device, credentials: VzCredentials? = null): VzResult<NetworkConfig> =
        performGet(device, "/vb.htm?getnetip&getnetmask&getgateway&getdnsip", credentials) { body ->
            val config = parseNetwork(body)
            when {
                config == null -> ParseOutcome.Unknown
                config.isCompleteForRead() -> ParseOutcome.Value(config)
                else -> ParseOutcome.Rejected
            }
        }

    suspend fun writeNetwork(
        device: Device,
        config: NetworkConfig,
        credentials: VzCredentials? = null,
    ): VzResult<NetworkConfig> {
        val path = "/vb.htm?" + listOf(
            "netip" to config.ip,
            "netmask" to config.netmask,
            "gateway" to config.gateway,
            "dnsip" to config.dns,
            "httpport" to config.httpPort.toString(),
        ).joinToString("&") { (key, value) -> key + "=" + value }
        return performGet(device, path, credentials, fallbackValue = config) { body ->
            val echoed = parseNetwork(body)
            when {
                echoed != null && echoed.matches(config) -> ParseOutcome.Value(config)
                echoed != null -> ParseOutcome.Rejected
                explicitSuccess(body) -> ParseOutcome.Acknowledged
                else -> ParseOutcome.Unknown
            }
        }
    }

    suspend fun readFirmware(device: Device, credentials: VzCredentials? = null): VzResult<FirmwareVersion> =
        performGet(device, "/vb.htm?paratest=softwareversion", credentials) { body ->
            val version = parseFirmware(body)
            if (version == null) ParseOutcome.Unknown else ParseOutcome.Value(version)
        }

    suspend fun restart(device: Device, credentials: VzCredentials? = null): VzResult<Unit> =
        performGet(device, "/vb.htm?ipcamrestartcmd", credentials, fallbackValue = Unit) { body ->
            when {
                explicitFailure(body) -> ParseOutcome.Rejected
                explicitSuccess(body) -> ParseOutcome.Acknowledged
                else -> ParseOutcome.Unknown
            }
        }

    suspend fun readEncode(
        device: Device,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<EncodeParams> = readAvs(device, AVS_GET_ENCODE_PARAM, channel, credentials) { body ->
        parseEncode(body)
    }

    suspend fun writeEncode(
        device: Device,
        params: EncodeParams,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<EncodeParams> {
        encodeWriteIssue(params)?.let { return VzResult.Failed(it) }
        val request = encodeRequest(params, channel)
        val submitted = parseEncode(request.toString()) ?: return VzResult.Failed("设备编码参数无法序列化")
        return writeAvs(device, AVS_SET_ENCODE_PARAM, channel, credentials, params, request) { body ->
            compareEncode(parseEncode(body), submitted, params)
        }
    }

    suspend fun readOsd(
        device: Device,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<OsdParams> = readAvs(device, AVS_GET_OSD_PARAM, channel, credentials) { body ->
        parseOsd(body)
    }

    suspend fun writeOsd(
        device: Device,
        params: OsdParams,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<OsdParams> {
        osdWriteIssue(params)?.let { return VzResult.Failed(it) }
        val request = osdRequest(params)
        val submitted = parseOsd(request.toString()) ?: return VzResult.Failed("设备 OSD 参数无法序列化")
        return writeAvs(device, AVS_SET_OSD_PARAM, channel, credentials, params, request) { body ->
            compareOsd(parseOsd(body), submitted, params)
        }
    }

    suspend fun readManual(
        device: Device,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<ManualResultParams> = readAvs(device, AVS_GET_MANU_RESULT_PARAM, channel, credentials) { body ->
        parseManual(body)
    }

    suspend fun writeManual(
        device: Device,
        params: ManualResultParams,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<ManualResultParams> {
        manualWriteIssue(params)?.let { return VzResult.Failed(it) }
        val request = manualRequest(params)
        val submitted = parseManual(request.toString()) ?: return VzResult.Failed("设备手动结果参数无法序列化")
        return writeAvs(device, AVS_SET_MANU_RESULT_PARAM, channel, credentials, params, request) { body ->
            compareManual(parseManual(body), submitted, params)
        }
    }


    // Password-only compatibility overloads used by the UI contract. They deliberately
    // collapse unverified/failed writes to false; callers needing the distinction use the
    // VzCredentials + VzResult overloads above.
    suspend fun readNetwork(device: Device, password: String?): NetworkConfig? =
        (readNetwork(device, device.credentials(password)) as? VzResult.Confirmed)?.value

    suspend fun writeNetwork(device: Device, password: String?, config: NetworkConfig): Boolean =
        writeNetwork(device, config, device.credentials(password)) is VzResult.Confirmed

    suspend fun readFirmware(device: Device, password: String?): FirmwareVersion? =
        (readFirmware(device, device.credentials(password)) as? VzResult.Confirmed)?.value

    suspend fun restart(device: Device, password: String?): Boolean =
        restart(device, device.credentials(password)) is VzResult.Confirmed

    suspend fun readEncode(device: Device, password: String?): EncodeParams? =
        (readEncode(device, credentials = device.credentials(password)) as? VzResult.Confirmed)?.value

    suspend fun writeEncode(device: Device, password: String?, config: EncodeParams): Boolean =
        writeEncode(device, config, credentials = device.credentials(password)) is VzResult.Confirmed

    suspend fun readOsd(device: Device, password: String?): OsdParams? =
        (readOsd(device, credentials = device.credentials(password)) as? VzResult.Confirmed)?.value

    suspend fun writeOsd(device: Device, password: String?, config: OsdParams): Boolean =
        writeOsd(device, config, credentials = device.credentials(password)) is VzResult.Confirmed

    suspend fun readManualResult(device: Device, password: String?): ManualResultParams? =
        (readManual(device, credentials = device.credentials(password)) as? VzResult.Confirmed)?.value

    suspend fun writeManualResult(device: Device, password: String?, config: ManualResultParams): Boolean =
        writeManual(device, config, credentials = device.credentials(password)) is VzResult.Confirmed

    private fun Device.credentials(password: String?): VzCredentials? =
        password?.let { VzCredentials(username.orEmpty(), it) }

    // Friendly aliases used by screens that spell out "result".
    suspend fun readManualResult(
        device: Device,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<ManualResultParams> = readManual(device, channel, credentials)

    suspend fun writeManualResult(
        device: Device,
        params: ManualResultParams,
        channel: Int = 0,
        credentials: VzCredentials? = null,
    ): VzResult<ManualResultParams> = writeManual(device, params, channel, credentials)

    private suspend fun <T : Any> readAvs(
        device: Device,
        type: String,
        channel: Int,
        credentials: VzCredentials?,
        parser: (String) -> T?,
    ): VzResult<T> = performAvs(device, type, channel, credentials) { body ->
        val value = parser(body)
        when {
            explicitFailure(body) -> ParseOutcome.Rejected
            value != null -> ParseOutcome.Value(value)
            else -> ParseOutcome.Unknown
        }
    }

    private suspend fun <T : Any> writeAvs(
        device: Device,
        type: String,
        channel: Int,
        credentials: VzCredentials?,
        expected: T,
        requestBody: JsonObject,
        parser: (String) -> ParseOutcome<T>,
    ): VzResult<T> = performAvs(
        device = device,
        type = type,
        channel = channel,
        credentials = credentials,
        body = requestBody.toString(),
        fallbackValue = expected,
    ) { responseBody ->
        when {
            explicitFailure(responseBody) -> ParseOutcome.Rejected
            else -> parser(responseBody)
        }
    }

    private suspend fun <T : Any> performGet(
        device: Device,
        pathAndQuery: String,
        credentials: VzCredentials?,
        fallbackValue: T? = null,
        parser: (String) -> ParseOutcome<T>,
    ): VzResult<T> {
        val url = try {
            baseUrl(device).newBuilder().encodedPath(pathAndQuery.substringBefore('?'))
                .encodedQuery(pathAndQuery.substringAfter('?', ""))
                .build()
        } catch (_: Exception) {
            return VzResult.Failed("设备地址无效")
        }
        return exchange(device, credentials, Request.Builder().url(url).get().build(), fallbackValue, parser)
    }

    private suspend fun <T : Any> performAvs(
        device: Device,
        type: String,
        channel: Int,
        credentials: VzCredentials?,
        body: String = buildJsonObject {
            put("type", type)
        }.toString(),
        fallbackValue: T? = null,
        parser: (String) -> ParseOutcome<T>,
    ): VzResult<T> {
        val url = try {
            baseUrl(device).newBuilder()
                .encodedPath("/avsjson.php")
                .addQueryParameter("channel", channel.toString())
                .build()
        } catch (_: Exception) {
            return VzResult.Failed("设备地址无效")
        }
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .build()
        return exchange(device, credentials, request, fallbackValue, parser)
    }

    private suspend fun <T : Any> exchange(
        device: Device,
        credentials: VzCredentials?,
        request: Request,
        fallbackValue: T?,
        parser: (String) -> ParseOutcome<T>,
    ): VzResult<T> = withContext(Dispatchers.IO) {
        if (credentials != null) {
            credentialHostRejection(request.url)?.let { return@withContext VzResult.Failed(it) }
        }
        var currentRequest = authenticated(request, credentials)
        var response: Response? = null
        var reloggedIn = false
        try {
            response = client.newCall(currentRequest).await()
            if ((response.code == 401 || response.code == 403) && credentials != null) {
                val first = response
                response = null
                first.close()
                if (!login(device, credentials)) return@withContext VzResult.Failed("设备登录失败")
                reloggedIn = true
                currentRequest = authenticated(request, credentials)
                response = client.newCall(currentRequest).await()
            }
            if (!response.isSuccessful) {
                return@withContext VzResult.Failed("设备返回 HTTP " + response.code)
            }
            var body = response.body?.string().orEmpty()
            // 真机实测（10.0.0.89 / VZ_C 9.1.3.2021111502）：未登录访问任何 /vb.htm 或 /avsjson.php
            // 都返回 HTTP 200 + 一段 "TimeOut / PleaseRelogging" HTML，而不是 401/403。只按状态码
            // 判定永远不会触发登录，导致「检测设备能力」把在线设备误报成「未确认配置能力」。
            if (credentials != null && !reloggedIn && isSessionTimeout(body)) {
                response.close()
                response = null
                if (!login(device, credentials)) return@withContext VzResult.Failed("设备登录失败")
                reloggedIn = true
                currentRequest = authenticated(request, credentials)
                response = client.newCall(currentRequest).await()
                if (!response.isSuccessful) {
                    return@withContext VzResult.Failed("设备返回 HTTP " + response.code)
                }
                body = response.body?.string().orEmpty()
                if (isSessionTimeout(body)) return@withContext VzResult.Failed("设备登录后仍未确认会话")
            }
            if (explicitFailure(body)) return@withContext VzResult.Failed("设备拒绝了操作")
            when (val parsed = parser(body)) {
                is ParseOutcome.Value -> VzResult.Confirmed(parsed.value)
                is ParseOutcome.Acknowledged -> {
                    val value = fallbackValue
                    if (value != null) VzResult.Confirmed(value) else VzResult.SentUnverified()
                }
                is ParseOutcome.Rejected -> VzResult.Failed("设备响应与请求不一致")
                ParseOutcome.Unknown -> VzResult.SentUnverified(fallbackValue)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SocketTimeoutException) {
            VzResult.Failed("设备响应超时")
        } catch (_: UnknownHostException) {
            VzResult.Failed("无法解析设备地址")
        } catch (_: IOException) {
            VzResult.Failed("无法连接设备，请检查地址和网络")
        } catch (_: Exception) {
            VzResult.Failed("设备响应格式无法识别")
        } finally {
            response?.close()
        }
    }

    private suspend fun login(device: Device, credentials: VzCredentials): Boolean {
        val url = try {
            baseUrl(device).newBuilder().encodedPath("/login.php").build()
        } catch (_: Exception) {
            return false
        }
        val encoded = VzLoginEncoder.encode(credentials.username, credentials.password)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(credentials.username, credentials.password))
            .header("Accept", "*/*")
            .post(encoded.toRequestBody(formMediaType))
            .build()
        return try {
            client.newCall(request).await().use { response ->
                if (response.code != 200) return false
                val text = response.body?.string().orEmpty()
                // 真机实测：成功回 "OK"，失败回 "FAILED"；不能用 Set-Cookie 判定。
                text.trim() == "OK"
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    private fun authenticated(request: Request, credentials: VzCredentials?): Request {
        if (credentials == null || credentials.username.isBlank()) return request
        val value = Credentials.basic(credentials.username, credentials.password)
        return request.newBuilder().header("Authorization", value).build()
    }

    private fun credentialHostRejection(url: HttpUrl): String? = rejectCredentialHost(url)

    private fun baseUrl(device: Device): HttpUrl {
        val host = device.host.trim()
        if (host.contains("://")) {
            return host.toHttpUrlOrNull()?.newBuilder()?.port(device.httpPort)?.build()
                ?: throw IllegalArgumentException("bad host")
        }
        return HttpUrl.Builder().scheme("http").host(host).port(device.httpPort).build()
    }

    private sealed interface ParseOutcome<out T> {
        data class Value<T>(val value: T) : ParseOutcome<T>
        data object Acknowledged : ParseOutcome<Nothing>
        data object Rejected : ParseOutcome<Nothing>
        data object Unknown : ParseOutcome<Nothing>
    }

    private fun parseNetwork(body: String): NetworkConfig? {
        val values = flattenedValues(body)
        fun first(vararg names: String): String? = names.firstNotNullOfOrNull { values[normalizeKey(it)] }
        val ip = first("netip", "getnetip", "ip", "ipaddress", "ip_address")
        val mask = first("netmask", "getnetmask", "mask", "subnetmask", "subnet_mask")
        val gateway = first("gateway", "getgateway", "gw", "defaultgateway", "default_gateway")
        val dns = first("dnsip", "getdnsip", "dns", "dnsserver", "dns_server") ?: ""
        val port = first("httpport", "port", "http_port")?.toIntOrNull()
            ?: 80.coerceAtLeast(1)
        if (ip == null || mask == null || gateway == null) return null
        return NetworkConfig(ip = ip, netmask = mask, gateway = gateway, dns = dns, httpPort = port)
    }

    private fun parseFirmware(body: String): FirmwareVersion? {
        val direct = Regex("(?i)(?:softwareversion|software_version|firmware|version)\\s*[:=]\\s*(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)")
            .find(body)?.groupValues
        if (direct != null) return FirmwareVersion(direct[1].toInt(), direct[2].toInt(), direct[3].toInt(), direct[4].toInt())
        val values = flattenedValues(body)
        val version = listOf("softwareversion", "software_version", "firmware", "firmwareversion", "version")
            .firstNotNullOfOrNull { values[normalizeKey(it)] }
        val match = Regex("(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)").find(version.orEmpty())
        return match?.let { FirmwareVersion(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3].toInt(), it.groupValues[4].toInt()) }
    }

    private fun parseEncode(body: String): EncodeParams? {
        val values = LinkedHashMap(flattenedValues(body))
        // Some firmware echoes body.encode_param as a JSON string, exactly as the DLL
        // setter sends it. Merge those verified source fields without trusting UI labels.
        parseJsonObject(body)?.let { root ->
            flattenObjects(root).forEach { obj ->
                listOf("encode_param", "encodeparam").firstNotNullOfOrNull { obj[it] }?.let { value ->
                    val embedded = when (value) {
                        is JsonObject -> value
                        is JsonPrimitive -> if (value.isString) parseJsonObject(value.content) else null
                        else -> null
                    }
                    embedded?.let { values.putAll(flattenedValues(it.toString())) }
                }
            }
        }
        fun int(vararg names: String): Int? = names.firstNotNullOfOrNull { values[normalizeKey(it)]?.toIntOrNull() }
        fun text(vararg names: String): String? = names.firstNotNullOfOrNull { values[normalizeKey(it)] }
        val rateType = int("rate_type", "ratetype")
        val modeText = text("bitrate_mode", "bitratemode", "rate_mode", "ratemode", "mode")
        val mode = when (modeText?.lowercase()) {
            "cbr" -> BitrateMode.CBR
            "vbr" -> BitrateMode.VBR
            "0" -> BitrateMode.CBR
            "1" -> BitrateMode.VBR
            else -> when (rateType) {
                0 -> BitrateMode.CBR
                1 -> BitrateMode.VBR
                else -> null
            }
        }
        val width = int("width", "image_width", "imagewidth")
        val height = int("height", "image_height", "imageheight")
        val bitrate = int("bitrate", "bit_rate", "video_bitrate")
        val dataRate = int("data_rate", "datarate") ?: bitrate
        val resolution = int("resolution")
        val encodeTypeCode = int("encode_type", "encodetype")
        if (listOf(width, height, bitrate, dataRate, mode, resolution, encodeTypeCode).all { it == null } &&
            text("stream_id", "frame_rate", "codec") == null
        ) return null
        return EncodeParams(
            channel = int("channel"),
            streamIndex = int("stream_index", "streamindex", "stream", "stream_id"),
            width = width,
            height = height,
            resolution = resolution,
            frameRate = int("frame_rate", "framerate", "fps"),
            bitrate = bitrate,
            rateType = rateType,
            dataRate = dataRate,
            bitrateMode = mode,
            encodeType = text("encode_type", "encodetype", "codec"),
            encodeTypeCode = encodeTypeCode,
            imageQuality = int("image_quality", "imagequality", "quality"),
            videoQuality = int("video_quality", "videoquality"),
            rawJson = parseJsonObject(body)?.toString(),
        )
    }

    private fun parseOsd(body: String): OsdParams? {
        val values = flattenedValues(body)
        if (values.isEmpty()) return null
        val root = parseJsonObject(body)
        fun int(vararg names: String): Int? = names.firstNotNullOfOrNull { values[normalizeKey(it)]?.toIntOrNull() }
        fun bool(vararg names: String): Boolean? = names.firstNotNullOfOrNull { key -> values[normalizeKey(key)]?.toBooleanStrictOrNull() }
        fun text(vararg names: String): String? = names.firstNotNullOfOrNull { values[normalizeKey(it)] }
        val dateEnabled = root?.let { primitiveAtPath(it, "body", "osd_param", "date", "enable") }
            ?.booleanOrNull
        val textEnabled = root?.let { primitiveAtPath(it, "body", "osd_param", "text", "enable") }
            ?.booleanOrNull
        val timestamp = bool("timestamp_enabled", "time_enabled", "show_time") ?: dateEnabled
        val textOn = bool("text_enabled", "show_text") ?: textEnabled
        val x = int("logo_x", "logox", "text_x", "textx", "x")
        val y = int("logo_y", "logoy", "text_y", "texty", "y")
        val enabled = timestamp ?: bool("logo_enabled") ?: textOn ?: bool("enabled")
        if (x == null && y == null && enabled == null && text("overlay_text", "text", "date_format", "realtime_show") == null) return null
        return OsdParams(
            timestampEnabled = timestamp,
            logoEnabled = bool("logo_enabled", "show_logo"),
            textEnabled = textOn,
            logoX = int("logo_x", "logox"),
            logoY = int("logo_y", "logoy"),
            textX = int("text_x", "textx"),
            textY = int("text_y", "texty"),
            overlayText = text("overlay_text", "overlaytext", "content"),
            dateFormat = text("date_format", "dateformat", "time_format"),
            realtimeShow = bool("realtime_show", "realtimeshow"),
            distance = int("distance"),
            platePos = int("plate_pos", "platepos"),
            realtimeResult = bool("realtime_result", "realtimeresult"),
            virtualLoopArea = bool("virtualloop_area", "virtuallooparea"),
            textTimeout = int("timeout"),
            rawJson = root?.toString(),
        )
    }

    private fun parseManual(body: String): ManualResultParams? {
        val root = parseJsonObject(body) ?: return null
        val objects = flattenObjects(root)
        val resultsArray = objects.firstNotNullOfOrNull { obj ->
            listOf("manu_results", "manuresults", "manual_results", "results", "result").firstNotNullOfOrNull { key ->
                obj[key] as? JsonArray
            }
        } ?: return null
        val results = resultsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val values = flattenedValues(obj.toString())
            ManualPlateResult(
                plate = values["plate"] ?: values["platenumber"] ?: values["plate_number"].orEmpty(),
                plateColor = values["platecolor"] ?: values["plate_color"] ?: values["color"],
                plateType = values["platetype"] ?: values["plate_type"] ?: values["type"],
                direction = parseDirection(values["direction"]),
                src = values["src"],
                dst = values["dst"],
                time = values["time"]?.toIntOrNull(),
            )
        }
        val values = flattenedValues(body)
        val enabled = listOf("manu_enable", "manual_enable", "enabled", "enable")
            .firstNotNullOfOrNull { values[normalizeKey(it)]?.toBooleanStrictOrNull() }
        val mode = listOf("manu_mode", "manual_mode", "mode")
            .firstNotNullOfOrNull { values[normalizeKey(it)]?.toIntOrNull() }
        return ManualResultParams(enabled = enabled, mode = mode, results = results, rawJson = root.toString())
    }

    private fun compareEncode(actual: EncodeParams?, expected: EncodeParams, value: EncodeParams): ParseOutcome<EncodeParams> {
        if (actual == null) return ParseOutcome.Unknown
        var missing = false
        fun intMatches(actualValue: Int?, expectedValue: Int?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        val mismatch = !intMatches(actual.streamIndex, expected.streamIndex) ||
            !intMatches(actual.resolution, expected.resolution) ||
            !intMatches(actual.frameRate, expected.frameRate) ||
            !intMatches(actual.dataRate, expected.dataRate) ||
            !intMatches(actual.rateType, expected.rateType) ||
            !intMatches(actual.encodeTypeCode, expected.encodeTypeCode) ||
            !intMatches(actual.videoQuality, expected.videoQuality)
        return when {
            mismatch -> ParseOutcome.Rejected
            missing -> ParseOutcome.Unknown
            else -> ParseOutcome.Value(value)
        }
    }

    private fun compareOsd(actual: OsdParams?, expected: OsdParams, value: OsdParams): ParseOutcome<OsdParams> {
        if (actual == null) return ParseOutcome.Unknown
        var missing = false
        fun boolMatches(actualValue: Boolean?, expectedValue: Boolean?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        fun intMatches(actualValue: Int?, expectedValue: Int?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        fun textMatches(actualValue: String?, expectedValue: String?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        val mismatch = !boolMatches(actual.timestampEnabled, expected.timestampEnabled) ||
            !boolMatches(actual.logoEnabled, expected.logoEnabled) ||
            !boolMatches(actual.textEnabled, expected.textEnabled) ||
            !intMatches(actual.logoX, expected.logoX) ||
            !intMatches(actual.logoY, expected.logoY) ||
            !intMatches(actual.textX, expected.textX) ||
            !intMatches(actual.textY, expected.textY) ||
            !textMatches(actual.overlayText, expected.overlayText) ||
            !textMatches(actual.dateFormat, expected.dateFormat) ||
            !boolMatches(actual.realtimeShow, expected.realtimeShow) ||
            !intMatches(actual.distance, expected.distance) ||
            !intMatches(actual.platePos, expected.platePos) ||
            !boolMatches(actual.realtimeResult, expected.realtimeResult) ||
            !boolMatches(actual.virtualLoopArea, expected.virtualLoopArea) ||
            !intMatches(actual.textTimeout, expected.textTimeout)
        return when {
            mismatch -> ParseOutcome.Rejected
            missing -> ParseOutcome.Unknown
            else -> ParseOutcome.Value(value)
        }
    }

    private fun compareManual(actual: ManualResultParams?, expected: ManualResultParams, value: ManualResultParams): ParseOutcome<ManualResultParams> {
        if (actual == null) return ParseOutcome.Unknown
        var missing = false
        fun boolMatches(actualValue: Boolean?, expectedValue: Boolean?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        fun intMatches(actualValue: Int?, expectedValue: Int?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        fun textMatches(actualValue: String?, expectedValue: String?): Boolean {
            if (expectedValue == null) return true
            if (actualValue == null) {
                missing = true
                return true
            }
            return actualValue == expectedValue
        }
        var mismatch = !boolMatches(actual.enabled, expected.enabled) ||
            !intMatches(actual.mode, expected.mode) ||
            actual.results.size != expected.results.size
        if (!mismatch) {
            expected.results.forEachIndexed { index, expectedRow ->
                val actualRow = actual.results[index]
                mismatch = mismatch ||
                    !textMatches(actualRow.src, expectedRow.src) ||
                    !textMatches(actualRow.dst, expectedRow.dst) ||
                    !intMatches(actualRow.time, expectedRow.time) ||
                    !textMatches(actualRow.plateType, expectedRow.plateType)
            }
        }
        return when {
            mismatch -> ParseOutcome.Rejected
            missing -> ParseOutcome.Unknown
            else -> ParseOutcome.Value(value)
        }
    }

    private fun NetworkConfig.isCompleteForRead(): Boolean = ip.isNotBlank() && netmask.isNotBlank() && gateway.isNotBlank()

    private fun NetworkConfig.matches(other: NetworkConfig): Boolean =
        ip == other.ip && netmask == other.netmask && gateway == other.gateway && dns == other.dns && httpPort == other.httpPort

    /**
     * 真机实测：未登录时固件返回 200 + <HTML><HEAD><TITLE>TimeOut</TITLE>...PleaseRelogging.，
     * 既不是 401 也不是 403，必须靠正文识别才能触发补登录。
     */
    private fun isSessionTimeout(body: String): Boolean {
        val text = body.lowercase()
        return text.contains("timeout") || text.contains("pleaserelogging")
    }

    private fun explicitSuccess(body: String): Boolean {
        val trimmed = body.trim().trim('"')
        if (isSuccessText(trimmed)) return true
        val root = parseJsonObject(body)
        val statuses = if (root != null) {
            flattenObjects(root).flatMap { obj -> jsonStatusPrimitives(obj) }
        } else {
            flattenedValues(body).textStatusPrimitives()
        }
        if (statuses.any(::isFailurePrimitive)) return false
        if (statuses.any(::isSuccessPrimitive)) return true
        if (root == null) return false
        return flattenObjects(root).flatMap { obj -> jsonMessagePrimitives(obj) }
            .any { isSuccessText(it.content) }
    }

    private fun explicitFailure(body: String): Boolean {
        val trimmed = body.trim().lowercase()
        if (isFailureText(trimmed)) return true
        val root = parseJsonObject(body)
        val statuses = if (root != null) {
            flattenObjects(root).flatMap { obj -> jsonStatusPrimitives(obj) }
        } else {
            flattenedValues(body).textStatusPrimitives()
        }
        if (statuses.any(::isFailurePrimitive)) return true
        // An explicit success status wins over a descriptive message such as "done".
        if (statuses.any(::isSuccessPrimitive)) return false
        val messages = if (root != null) {
            flattenObjects(root).flatMap { obj -> jsonMessagePrimitives(obj) }
        } else {
            flattenedValues(body).textMessagePrimitives()
        }
        return messages.any { isFailureText(it.content) }
    }

    private fun jsonStatusPrimitives(value: JsonObject): List<JsonPrimitive> =
        listOf("success", "ok", "result", "ret", "code", "status", "errno", "error")
            .mapNotNull { key -> value.entries.firstOrNull { normalizeKey(it.key) == normalizeKey(key) }?.value as? JsonPrimitive }

    private fun Map<String, String>.textStatusPrimitives(): List<JsonPrimitive> =
        listOf("success", "ok", "result", "ret", "code", "status", "errno", "error")
            .mapNotNull { this[normalizeKey(it)]?.let(::JsonPrimitive) }

    private fun jsonMessagePrimitives(value: JsonObject): List<JsonPrimitive> =
        listOf("errmsg", "error_message", "message")
            .mapNotNull { key -> value.entries.firstOrNull { normalizeKey(it.key) == normalizeKey(key) }?.value as? JsonPrimitive }
            .filter { it.isString }

    private fun Map<String, String>.textMessagePrimitives(): List<JsonPrimitive> =
        listOf("errmsg", "error_message", "message")
            .mapNotNull { this[normalizeKey(it)]?.let(::JsonPrimitive) }

    private fun isSuccessPrimitive(value: JsonPrimitive): Boolean {
        if (value.booleanOrNull == true) return true
        if (isSuccessText(value.content)) return true
        val number = value.intOrNull
        return number == 0 || number == 200
    }

    private fun isFailurePrimitive(value: JsonPrimitive): Boolean {
        if (value.booleanOrNull == false) return true
        if (isFailureText(value.content)) return true
        val number = value.intOrNull
        return number != null && number != 0 && number != 200
    }

    private fun isSuccessText(value: String): Boolean =
        value.trim().lowercase() in setOf("ok", "success", "succeeded", "true")

    private fun isFailureText(value: String): Boolean {
        val text = value.trim().lowercase()
        return text in setOf(
            "fail", "failed", "error", "false", "denied", "unauthorized", "forbidden",
            "unsupported", "busy", "invalid", "失败", "错误", "拒绝", "不支持",
        )
    }

    private fun parseJsonObject(body: String): JsonObject? = try {
        json.parseToJsonElement(body.trim().removePrefix("\uFEFF").trim()) as? JsonObject
    } catch (_: Exception) {
        null
    }

    private fun flattenedValues(body: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val root = parseJsonObject(body)
        if (root != null) {
            flattenObjects(root).forEach { obj ->
                obj.forEach { (key, value) ->
                    val primitive = value as? JsonPrimitive ?: return@forEach
                    result[normalizeKey(key)] = primitive.content
                }
            }
            // Do not run the loose text parser over JSON: punctuation after a numeric
            // value would otherwise overwrite a correctly parsed field.
            return result
        }
        // Text responses are commonly key=value, key:value, or &-separated.
        val pattern = Regex("(?i)([a-z][a-z0-9_]*)\\s*[:=]\\s*(?:\"([^\"]*)\"|'([^']*)'|([^&;\\r\\n]+))")
        pattern.findAll(body).forEach { match ->
            val key = normalizeKey(match.groupValues[1])
            val value = match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }?.trim().orEmpty()
            if (value.isNotEmpty()) result[key] = value
        }
        // Small XML fallback used by a few firmware variants.
        Regex("(?is)<([a-z][a-z0-9_]*)>\\s*([^<]*?)\\s*</\\1>").findAll(body).forEach { match ->
            result[normalizeKey(match.groupValues[1])] = match.groupValues[2].trim()
        }
        return result
    }

    private fun flattenObjects(root: JsonObject): List<JsonObject> {
        val result = ArrayList<JsonObject>()
        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    result += element
                    element.values.forEach(::visit)
                }
                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }
        visit(root)
        return result
    }

    private fun normalizeKey(key: String): String = key.lowercase().replace("_", "").replace("-", "")

    private fun primitiveAtPath(root: JsonObject, vararg path: String): JsonPrimitive? {
        var element: JsonElement = root
        for (key in path) element = (element as? JsonObject)?.get(key) ?: return null
        return element as? JsonPrimitive
    }

    private fun Map<String, String>.rawObject(body: String): String? = parseJsonObject(body)?.toString()

    private fun parseDirection(value: String?): RuleDirection? = when (value?.trim()?.lowercase()) {
        null -> null
        "forward", "in", "enter", "入口", "0" -> RuleDirection.FORWARD
        "backward", "out", "exit", "出口", "1" -> RuleDirection.BACKWARD
        "both", "any", "all", "双向", "2" -> RuleDirection.BOTH
        else -> RuleDirection.ANY
    }

    /**
     * Width/height are friendly UI values, but the DLL only proves a numeric resolution
     * enum. Refuse edits until a firmware-specific enum mapping is available instead of
     * silently sending an unrelated field.
     */
    private fun encodeWriteIssue(params: EncodeParams): String? {
        if (params.width != null && !sameRawValue(params.rawJson, "width", params.width)) {
            return "设备分辨率枚举映射尚未验证，无法提交画面宽度修改"
        }
        if (params.height != null && !sameRawValue(params.rawJson, "height", params.height)) {
            return "设备分辨率枚举映射尚未验证，无法提交画面高度修改"
        }
        if (params.encodeType != null && params.encodeTypeCode == null) {
            return "设备编码类型枚举映射尚未验证，请先读取设备参数"
        }
        if (params.encodeType != null && params.encodeTypeCode != null) {
            val rawType = rawPrimitive(params.rawJson, "encode_type")
            if (rawType != null && rawType != params.encodeType && rawType != params.encodeTypeCode.toString()) {
                return "设备编码类型参数不一致"
            }
            if (rawType == null && params.encodeType != params.encodeTypeCode.toString()) {
                return "设备编码类型枚举映射尚未验证"
            }
        }
        if (params.rateType == null && params.bitrateMode != null) {
            return "设备码率类型枚举映射尚未验证，请先读取设备参数"
        }
        if (params.dataRate != null && params.bitrate != null && params.dataRate != params.bitrate) {
            return "设备码率参数不一致"
        }
        if (params.videoQuality != null && params.imageQuality != null && params.videoQuality != params.imageQuality) {
            return "设备画质参数不一致"
        }
        return null
    }

    /** Unproven UI-only OSD fields may only be preserved unchanged from a source read. */
    private fun osdWriteIssue(params: OsdParams): String? {
        val fields = listOf(
            "logo_enabled" to params.logoEnabled,
            "logo_x" to params.logoX,
            "logo_y" to params.logoY,
            "text_x" to params.textX,
            "text_y" to params.textY,
            "overlay_text" to params.overlayText,
        )
        return fields.firstOrNull { (key, value) -> value != null && !sameRawValue(params.rawJson, key, value) }
            ?.let { "设备 OSD 字段 ${it.first} 的修改尚未验证" }
    }

    /** The DLL setter proves src/dst/time/type only; never silently drop other row edits. */
    private fun manualWriteIssue(params: ManualResultParams): String? {
        val unsupported = params.results.any { row ->
            row.plate.isNotBlank() || row.plateColor != null || row.direction != null
        }
        return if (unsupported) "手动结果仅支持 src/dst/time/type，车牌、颜色和方向字段尚未验证" else null
    }

    private fun sameRawValue(rawJson: String?, key: String, value: Any): Boolean = when (value) {
        is Boolean -> rawPrimitive(rawJson, key)?.toBooleanStrictOrNull() == value
        is Int -> rawPrimitive(rawJson, key)?.toIntOrNull() == value
        is String -> rawPrimitive(rawJson, key) == value
        else -> false
    }

    private fun rawPrimitive(rawJson: String?, key: String): String? {
        val root = parseJsonObject(rawJson ?: return null) ?: return null
        return flattenObjects(root).firstNotNullOfOrNull { obj -> (obj[key] as? JsonPrimitive)?.content }
    }

    private fun encodeRequest(params: EncodeParams, channel: Int): JsonObject {
        val stream = params.streamIndex ?: channel
        val inner = buildJsonObject {
            encodeBase(params.rawJson).forEach { (key, value) -> put(key, value) }
            put("stream_id", stream)
            params.resolution?.let { put("resolution", it) }
            params.frameRate?.let { put("frame_rate", it) }
            if (params.encodeTypeCode != null) {
                put("encode_type", params.encodeTypeCode)
            } else {
                params.encodeType?.let { put("encode_type", it) }
            }
            if (params.rateType != null) {
                put("rate_type", params.rateType)
            } else {
                params.bitrateMode?.let { put("rate_type", if (it == BitrateMode.CBR) 0 else 1) }
            }
            (params.dataRate ?: params.bitrate)?.let { put("data_rate", it) }
            (params.videoQuality ?: params.imageQuality)?.let { put("video_quality", it) }
        }
        return buildJsonObject {
            put("type", AVS_SET_ENCODE_PARAM)
            put("body", buildJsonObject {
                put("default_stream", stream)
                // The DLL serializes the inner object into a JSON string.
                put("encode_param", inner.toString())
            })
        }
    }

    private fun osdRequest(params: OsdParams): JsonObject {
        val base = osdBase(params.rawJson)
        val date = nestedObject(base, "date")
        val text = nestedObject(base, "text")
        val osd = buildJsonObject {
            base.forEach { (key, value) -> put(key, value) }
            params.realtimeShow?.let { put("realtime_show", it) }
            params.distance?.let { put("distance", it) }
            params.platePos?.let { put("plate_pos", it) }
            params.realtimeResult?.let { put("realtime_result", it) }
            params.virtualLoopArea?.let { put("virtualloop_area", it) }
            if (params.timestampEnabled != null || params.dateFormat != null || date.isNotEmpty()) {
                put("date", buildJsonObject {
                    date.forEach { (key, value) -> put(key, value) }
                    params.timestampEnabled?.let { put("enable", it) }
                    params.dateFormat?.let { put("date_format", it) }
                })
            }
            if (params.textEnabled != null || params.textTimeout != null || text.isNotEmpty()) {
                put("text", buildJsonObject {
                    text.forEach { (key, value) -> put(key, value) }
                    params.textEnabled?.let { put("enable", it) }
                    params.textTimeout?.let { put("timeout", it) }
                })
            }
        }
        return buildJsonObject {
            put("type", AVS_SET_OSD_PARAM)
            put("body", buildJsonObject { put("osd_param", osd) })
        }
    }

    private fun manualRequest(params: ManualResultParams): JsonObject {
        val root = params.rawJson?.let(::parseJsonObject)
        val body = root?.get("body") as? JsonObject ?: buildJsonObject {
            root?.forEach { (key, value) -> put(key, value) }
        }
        val rawResults = (body["manu_results"] as? JsonArray).orEmpty()
        // Only these four result keys are proven by the DLL setter. An empty list is an
        // explicit clear; it must not replay unverified source fields as if they were edits.
        val results = buildJsonArray {
            params.results.forEachIndexed { index, result ->
                val base = rawResults.getOrNull(index) as? JsonObject
                add(buildJsonObject {
                    listOf("src", "dst", "time", "type").forEach { key ->
                        base?.get(key)?.let { put(key, it) }
                    }
                    result.src?.let { put("src", it) }
                    result.dst?.let { put("dst", it) }
                    result.time?.let { put("time", it) }
                    result.plateType?.let { type ->
                        val numericType = type.toIntOrNull()
                        if (numericType != null) put("type", numericType) else put("type", type)
                    }
                })
            }
        }
        return buildJsonObject {
            put("type", AVS_SET_MANU_RESULT_PARAM)
            put("body", buildJsonObject {
                body.forEach { (key, value) -> put(key, value) }
                params.enabled?.let { put("manu_enable", it) }
                params.mode?.let { put("manu_mode", it) }
                put("manu_results", results)
            })
        }
    }

    private fun encodeBase(rawJson: String?): JsonObject {
        val root = parseJsonObject(rawJson ?: return buildJsonObject {}) ?: return buildJsonObject {}
        flattenObjects(root).forEach { obj ->
            listOf("encode_param", "encodeparam").firstNotNullOfOrNull { obj[it] }?.let { value ->
                val direct = value as? JsonObject
                if (direct != null) return direct
                val parsed = (value as? JsonPrimitive)?.takeIf { it.isString }?.let {
                    parseJsonObject(it.content)
                }
                if (parsed != null) return parsed
            }
        }
        return if (root.containsKey("stream_id") || root.containsKey("frame_rate")) root else buildJsonObject {}
    }

    private fun osdBase(rawJson: String?): JsonObject {
        val root = parseJsonObject(rawJson ?: return buildJsonObject {}) ?: return buildJsonObject {}
        flattenObjects(root).forEach { obj ->
            (obj["osd_param"] as? JsonObject)?.let { return it }
        }
        return if (root.containsKey("date") || root.containsKey("realtime_show")) root else buildJsonObject {}
    }

    private fun nestedObject(base: JsonObject, key: String): JsonObject = base[key] as? JsonObject ?: buildJsonObject {}

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response)
            }
        })
        continuation.invokeOnCancellation { cancel() }
    }

    companion object {
        const val AVS_GET_ENCODE_PARAM = "AVS_GET_ENCODE_PARAM"
        const val AVS_SET_ENCODE_PARAM = "AVS_SET_ENCODE_PARAM"
        const val AVS_GET_OSD_PARAM = "AVS_GET_OSD_PARAM"
        const val AVS_SET_OSD_PARAM = "AVS_SET_OSD_PARAM"
        const val AVS_GET_MANU_RESULT_PARAM = "AVS_GET_MANU_RESULT_PARAM"
        const val AVS_SET_MANU_RESULT_PARAM = "AVS_SET_MANU_RESULT_PARAM"
    }
}
