package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.AbstractList
import java.util.Base64
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class VzPrivateWhitelistClientIntegrationTest {
    private lateinit var httpServer: MockWebServer
    private lateinit var client: VzPrivateWhitelistClient
    private var busServer: ServerSocket? = null
    private lateinit var busExecutor: java.util.concurrent.ExecutorService

    private val credentials = VzCredentials(username = "tester", password = "secret")
    private val record = CameraWhitelistRecord(
        enableTime = "2026-01-02 03:04:05",
        overdueTime = "2026-12-31 23:59:59",
        enable = 1,
        segTimeStart = "00:00:00",
        segTimeEnd = "23:59:59",
        context = "车位, \"A\"\n第二行",
        plate = "示A12345",
        needAlarm = 0,
    )
    private val unrelatedRecord = record.copy(
        context = "unrelated record",
        plate = "沪B67890",
    )

    @Before
    fun setUp() {
        httpServer = MockWebServer()
        httpServer.start()
        httpServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("OK=loopback")
                    .addHeader("Set-Cookie", "session=loopback; Path=/")

                "/login.php" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("OK")
                    .addHeader("Set-Cookie", "session=loopback; Path=/")

                else -> MockResponse().setResponseCode(404).setBody("unexpected request")
            }
        }
        client = VzPrivateWhitelistClient(
            OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .callTimeout(3, TimeUnit.SECONDS)
                .build(),
            schema = BusWhitelistSchema.LEGACY,
        )
    }

    @After
    fun tearDown() {
        busServer?.close()
        if (::busExecutor.isInitialized) busExecutor.shutdownNow()
        httpServer.shutdown()
    }

    @Test(timeout = 20_000)
    fun readAllLogsInOverHttpAndSpeaksFramedProtocolOverLoopbackTcp() = runTest {
        val requests = startBusServer()
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val actual = (result as VzResult.Confirmed).value.single()
        assertTrue(record.sameContent(actual))
        assertEquals(record.toJsonObject(), actual.toJsonObject())

        val busRequests = requests.get(10, TimeUnit.SECONDS)
        assertEquals(4, busRequests.size)
        assertEquals(
            buildJsonObject {
                put("cmd", "start_login")
                put("id", "12345")
                put("module", "TCP_BUS_REQUEST")
                put("block_flag", 1)
            },
            busRequests[0],
        )
        assertEquals(
            buildJsonObject {
                put("cmd", "login_authentication")
                put("id", "132156")
                put("module", "TCP_BUS_REQUEST")
                put("block_flag", 1)
                put("authentication", VzHash.loginAuth(credentials.username, "test-signature"))
                put("encrypt_method", 12345)
            },
            busRequests[1],
        )
        assertEquals(
            buildJsonObject {
                put("type", "get_white_list_count")
                put("id", 999999)
                put("module", "BUS_WHITE_LIST_REQUEST")
                put("body", buildJsonObject { put("plate", "") })
            },
            busRequests[2],
        )
        assertEquals(
            buildJsonObject {
                put("type", "select_white_list")
                put("id", 1321)
                put("module", "BUS_WHITE_LIST_REQUEST")
                put("body", buildJsonObject {
                    put("plate", "")
                    put("start_pos", 0)
                    put("select_count", 1)
                })
            },
            busRequests[3],
        )

        assertEquals(2, httpServer.requestCount)
        val hardwareRequest = requireNotNull(httpServer.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("GET", hardwareRequest.method)
        assertEquals("/vb.htm?gethwinfo", hardwareRequest.path)

        val loginRequest = requireNotNull(httpServer.takeRequest(1, TimeUnit.SECONDS))
        assertEquals("POST", loginRequest.method)
        assertEquals("/login.php", loginRequest.path)
        assertEquals(Credentials.basic(credentials.username, credentials.password), loginRequest.getHeader("Authorization"))
        assertTrue(loginRequest.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
        assertTrue(loginRequest.getHeader("Cookie")!!.contains("session=loopback"))

        val loginBytes = Base64.getDecoder().decode(loginRequest.body.readUtf8())
        assertEquals(8 + "tester:secret".toByteArray(Charsets.UTF_8).size, loginBytes.size)
        val second = ByteBuffer.wrap(loginBytes).order(ByteOrder.LITTLE_ENDIAN).int
        val minute = ByteBuffer.wrap(loginBytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertTrue(second in 0..59)
        assertTrue(minute in 0..59)
    }

    @Test(timeout = 20_000)
    fun rejectsPublicIpv4BeforeAnyNetworkRequest() = runTest {
        val result = client.readAll(device(host = "8.8.8.8"), credentials)

        assertFailure(result, "公网 IPv4")
        assertEquals(0, httpServer.requestCount)
    }

    @Test(timeout = 20_000)
    fun rejectsIpv6HostBeforeAnyNetworkRequest() = runTest {
        val result = client.readAll(device(host = "[::1]"), credentials)

        assertFailure(result, "不支持 IPv6")
        assertEquals(0, httpServer.requestCount)
    }

    @Test(timeout = 20_000)
    fun acceptsDifferingResponseIdWhenOperationMatches() = runTest {
        // 现场固件（2026-12-03 实测）会用自身序列号回填 id，而不是回显请求 id。
        // 每个操作都是新建连接、单帧在途，操作类型已能区分响应，因此不应判失败。
        val requests = startBusServer { request, _ ->
            withResponseOverrides(request, id = JsonPrimitive(999999))
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val actual = (result as VzResult.Confirmed).value.single()
        assertTrue(record.sameContent(actual))
        assertEquals(record.toJsonObject(), actual.toJsonObject())
        assertEquals(4, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun acceptsStateCodeInsteadOfState() = runTest {
        val requests = startBusServer { request, _ ->
            withResponseOverrides(request, stateKey = "state_code")
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(4, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun mismatchedResponseModuleIsNotValidatedByCurrentMatcher() = runTest {
        val requests = startBusServer(expectedRequests = 1) { request, _ ->
            withResponseOverrides(request, module = "UNEXPECTED_MODULE")
        }

        val result = client.readAll(device(), credentials)

        // request() 现在按 cmd/type 与 operator_type 匹配响应，不再校验 module；
        // 单帧假服务器在下一帧读到 EOF，因此断言 I/O 失败而非模块不匹配。
        // 注意：EOF 在不同平台的异常文案不同（Windows 上是
        // SocketException: 你的主机中的软件中止了一个已建立的连接），因此只断言统一的 I/O 前缀。
        assertFailure(result, "设备私有 BUS I/O 失败")
        assertEquals(1, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun acceptsResponsesWithoutOptionalModuleField() = runTest {
        val requests = startBusServer(expectedRequests = 4) { request, _ ->
            JsonObject(responseFor(request).filterKeys { it != "module" })
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(4, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun zeroCountStillSelectsAndConfirmsEmptyList() = runTest {
        val requests = startBusServer { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = 0)
                "select_white_list" -> selectResponse(request, total = 0, records = emptyList())
                else -> responseFor(request)
            }
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertTrue((result as VzResult.Confirmed).value.isEmpty())
        val busRequests = requests.get(10, TimeUnit.SECONDS)
        assertEquals(
            listOf("start_login", "login_authentication", "get_white_list_count", "select_white_list"),
            busRequests.map { operationOf(it) },
        )
        val selectBody = busRequests[3].getValue("body").jsonObject
        assertEquals(0, selectBody.getValue("start_pos").jsonPrimitive.content.toInt())
        assertEquals(100, selectBody.getValue("select_count").jsonPrimitive.content.toInt())
    }

    @Test(timeout = 20_000)
    fun zeroCountRejectsNonEmptySelect() = runTest {
        val requests = startBusServer { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = 0)
                "select_white_list" -> selectResponse(request, total = 1, records = listOf(record))
                else -> responseFor(request)
            }
        }

        val result = client.readAll(device(), credentials)

        assertFailure(result, "数量发生变化")
        assertEquals(4, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun deletePlatesReadsBeforeAndAfterAndPreservesUnrelatedRecords() = runTest {
        var afterDelete = false
        val requests = startBusServer(expectedRequests = 7) { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = if (afterDelete) 1 else 2)
                "select_white_list" -> selectResponse(
                    request = request,
                    total = if (afterDelete) 1 else 2,
                    records = if (afterDelete) listOf(unrelatedRecord) else listOf(record, unrelatedRecord),
                )

                "delete_white_list" -> {
                    afterDelete = true
                    deleteResponse(request, deleted = 1)
                }

                else -> responseFor(request)
            }
        }
        val requestedPlate = record.plate.lowercase(Locale.ROOT)

        val result = client.deletePlates(device(), credentials, listOf(requestedPlate))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val busRequests = requests.get(10, TimeUnit.SECONDS)
        assertEquals(
            listOf(
                "start_login",
                "login_authentication",
                "get_white_list_count",
                "select_white_list",
                "delete_white_list",
                "get_white_list_count",
                "select_white_list",
            ),
            busRequests.map { operationOf(it) },
        )
        val deleteBody = busRequests[4].getValue("body").jsonObject
        assertEquals(requestedPlate, deleteBody.getValue("plates").jsonArray.single().jsonPrimitive.content)
    }

    @Test(timeout = 20_000)
    fun deletePlatesFailsWhenUnrelatedRecordChanges() = runTest {
        var afterDelete = false
        val requests = startBusServer(expectedRequests = 7) { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = if (afterDelete) 1 else 2)
                "select_white_list" -> selectResponse(
                    request = request,
                    total = if (afterDelete) 1 else 2,
                    records = if (afterDelete) {
                        listOf(unrelatedRecord.copy(context = "changed by someone else"))
                    } else {
                        listOf(record, unrelatedRecord)
                    },
                )

                "delete_white_list" -> {
                    afterDelete = true
                    deleteResponse(request, deleted = 1)
                }

                else -> responseFor(request)
            }
        }

        val result = client.deletePlates(device(), credentials, listOf(record.plate))

        assertFailure(result, "无关白名单记录发生变化")
        assertEquals(7, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun deletePlatesFailsWhenRequestedPlateRemains() = runTest {
        val requests = startBusServer(expectedRequests = 7) { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = 2)
                "select_white_list" -> selectResponse(request, total = 2, listOf(record, unrelatedRecord))
                "delete_white_list" -> deleteResponse(request, deleted = 1)
                else -> responseFor(request)
            }
        }

        val result = client.deletePlates(device(), credentials, listOf(record.plate))

        assertFailure(result, "仍包含指定车牌")
        assertEquals(7, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun deletePlatesValidatesDeletedCountWhenPresent() = runTest {
        val requests = startBusServer(expectedRequests = 5) { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = 1)
                "select_white_list" -> selectResponse(request, total = 1, records = listOf(record))
                "delete_white_list" -> deleteResponse(request, deleted = 0)
                else -> responseFor(request)
            }
        }

        val result = client.deletePlates(device(), credentials, listOf(record.plate))

        assertFailure(result, "deleted 数量")
        assertEquals(5, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun replaceAllRejectsCaseInsensitiveDuplicatePlates() = runTest {
        val requests = startBusServer(expectedRequests = 2)
        val duplicate = record.copy(plate = record.plate.lowercase(Locale.ROOT))

        val result = client.replaceAll(device(), credentials, listOf(record, duplicate))

        assertFailure(result, "重复车牌")
        assertEquals(2, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun acceptsNumericActiveIdFromStartLogin() = runTest {
        // 固件模板里 active_id 是数字（tcp_rx_app @0x8bbe1），不能用字符串读取。
        val requests = startBusServer { request, _ ->
            if (operationOf(request) == "start_login") {
                JsonObject(responseFor(request).toMutableMap().apply { put("active_id", JsonPrimitive(0)) })
            } else {
                responseFor(request)
            }
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(4, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 20_000)
    fun skipsAuthenticationWhenDeviceSendsNoChallenge() = runTest {
        // 固件鉴权级别含 "none encrypt"：start_login 只回状态码时直接进入业务请求。
        val requests = startBusServer(expectedRequests = 3) { request, _ ->
            if (operationOf(request) == "start_login") {
                JsonObject(responseFor(request).filterKeys { it != "signature" })
            } else {
                responseFor(request)
            }
        }

        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val sent = requests.get(10, TimeUnit.SECONDS)
        assertEquals(3, sent.size)
        assertTrue(sent.none { operationOf(it) == "login_authentication" })
    }

    @Test(timeout = 20_000)
    fun replaceAllVerifiesReadbackCaseInsensitivelyWithoutRewritingRequestedPlate() = runTest {
        val lowercaseRecord = record.copy(plate = record.plate.lowercase(Locale.ROOT))
        val requests = startBusServer(expectedRequests = 5) { request, _ ->
            when (operationOf(request)) {
                "get_white_list_count" -> countResponse(request, total = 1)
                "select_white_list" -> selectResponse(request, total = 1, records = listOf(lowercaseRecord))
                else -> responseFor(request)
            }
        }

        val result = client.replaceAll(device(), credentials, listOf(record))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val busRequests = requests.get(10, TimeUnit.SECONDS)
        val sentRecord = busRequests[2].getValue("body").jsonObject
            .getValue("dldb_rec").jsonArray.single().jsonObject
        assertEquals(record.plate, sentRecord.getValue("plate").jsonPrimitive.content)
    }

    @Test(timeout = 20_000)
    fun cancellationFromOperationIsRethrown() = runTest {
        val requests = startBusServer(expectedRequests = 2)
        val cancelledRecords = object : AbstractList<CameraWhitelistRecord>() {
            override val size: Int get() = 0
            override fun get(index: Int): CameraWhitelistRecord = throw IndexOutOfBoundsException("$index")
            override fun iterator(): MutableIterator<CameraWhitelistRecord> = throw CancellationException("test cancellation")
        }

        val thrown = try {
            client.replaceAll(device(), credentials, cancelledRecords)
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue("Expected CancellationException, got $thrown", thrown is CancellationException)
        assertEquals(2, requests.get(10, TimeUnit.SECONDS).size)
    }

    @Test
    fun sameContentComparesPlatesCaseInsensitivelyWithoutMutatingDisplayCase() {
        val lowercaseRecord = record.copy(plate = record.plate.lowercase(Locale.ROOT))

        assertTrue(record.sameContent(lowercaseRecord))
        assertEquals(record.plate, record.toJsonObject().getValue("plate").jsonPrimitive.content)
        assertEquals(lowercaseRecord.plate, lowercaseRecord.toJsonObject().getValue("plate").jsonPrimitive.content)
    }

    private fun startBusServer(
        expectedRequests: Int = 4,
        responder: ((JsonObject, Int) -> JsonObject)? = null,
    ): Future<List<JsonObject>> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5_000
        busServer = server
        busExecutor = Executors.newSingleThreadExecutor()
        return busExecutor.submit(Callable {
            val requests = mutableListOf<JsonObject>()
            server.use {
                server.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    repeat(expectedRequests) { index ->
                        val request = readRequest(input)
                        requests += request
                        val response = responder?.invoke(request, index) ?: responseFor(request)
                        output.write(encodeFrame(response))
                        output.flush()
                    }
                }
            }
            requests.toList()
        })
    }

    private fun readRequest(input: DataInputStream): JsonObject {
        assertEquals(0x565A0000, input.readInt())
        val length = input.readInt()
        assertTrue("BUS request length outside protocol limit: $length", length in 0..0x7D000)
        val payload = ByteArray(length)
        input.readFully(payload)
        return Json.parseToJsonElement(payload.toString(Charsets.UTF_8)).jsonObject
    }

    private fun responseFor(request: JsonObject): JsonObject = when (operationOf(request)) {
        "start_login" -> buildJsonObject {
            put("cmd", "start_login")
            put("id", request.getValue("id"))
            put("module", request.getValue("module"))
            put("state", 200)
            put("active_id", "test-session")
            put("signature", "test-signature")
        }

        "login_authentication" -> buildJsonObject {
            put("cmd", "login_authentication")
            put("id", request.getValue("id"))
            put("module", request.getValue("module"))
            put("state", 200)
        }

        "get_white_list_count" -> countResponse(request, total = 1)
        "select_white_list" -> selectResponse(request, total = 1, records = listOf(record))
        "replace_white_list", "delete_white_list" -> buildJsonObject {
            put("type", operationOf(request))
            put("id", request.getValue("id"))
            put("module", request.getValue("module"))
            put("state", 200)
        }

        else -> error("Unexpected BUS request: $request")
    }

    private fun countResponse(request: JsonObject, total: Int): JsonObject = buildJsonObject {
        put("type", "get_white_list_count")
        put("id", request.getValue("id"))
        put("module", request.getValue("module"))
        put("state", 200)
        put("body", buildJsonObject { put("total_count", total) })
    }

    private fun selectResponse(
        request: JsonObject,
        total: Int,
        records: List<CameraWhitelistRecord>,
    ): JsonObject = buildJsonObject {
        put("type", "select_white_list")
        put("id", request.getValue("id"))
        put("module", request.getValue("module"))
        put("state", 200)
        put("body", buildJsonObject {
            put("total_count", total)
            put("dldb_rec", buildJsonArray { records.forEach { add(it.toJsonObject()) } })
        })
    }

    private fun deleteResponse(request: JsonObject, deleted: Int? = null): JsonObject = buildJsonObject {
        put("type", "delete_white_list")
        put("id", request.getValue("id"))
        put("module", request.getValue("module"))
        put("state", 200)
        if (deleted != null) put("body", buildJsonObject { put("deleted", deleted) })
    }

    private fun withResponseOverrides(
        request: JsonObject,
        id: JsonElement? = null,
        module: String? = null,
        stateKey: String? = null,
    ): JsonObject = buildJsonObject {
        responseFor(request).forEach { (key, value) ->
            when {
                key == "id" && id != null -> put(key, id)
                key == "module" && module != null -> put(key, module)
                key == "state" && stateKey != null -> put(stateKey, value)
                else -> put(key, value)
            }
        }
    }

    private fun operationOf(request: JsonObject): String = request["type"]?.jsonPrimitive?.contentOrNull
        ?: request["cmd"]?.jsonPrimitive?.contentOrNull
        ?: error("BUS request has no operation: $request")

    private fun assertFailure(result: VzResult<*>, messagePart: String) {
        val failure = result as? VzResult.Failed ?: throw AssertionError("Expected Failed, got $result")
        assertTrue("Expected failure containing '$messagePart', got '${failure.message}'", failure.message.contains(messagePart))
    }

    private fun encodeFrame(payload: ByteArray): ByteArray = byteArrayOf(
        0x56,
        0x5A,
        0,
        0,
        (payload.size ushr 24).toByte(),
        (payload.size ushr 16).toByte(),
        (payload.size ushr 8).toByte(),
        payload.size.toByte(),
    ) + payload

    private fun encodeFrame(value: JsonObject): ByteArray =
        encodeFrame(value.toString().toByteArray(Charsets.UTF_8))

    private fun device(host: String = "127.0.0.1"): Device = Device(
        name = "Loopback VZ device",
        host = host,
        httpPort = httpServer.port,
        busPort = busServer?.localPort ?: 8131,
    )
}