package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Focused NEW-schema tests against a real loopback BUS framing socket. */
class VzBusWhitelistNewFirmwareTest {
    private lateinit var httpServer: MockWebServer
    private lateinit var executor: ExecutorService
    private val busServers = mutableListOf<ServerSocket>()

    private val credentials = VzCredentials(username = "tester", password = "secret")
    private val signature = "firmware-signature"
    private val record = CameraWhitelistRecord(
        enableTime = "2026-01-02 03:04:05",
        overdueTime = "2026-12-31 23:59:59",
        enable = 1,
        segTimeStart = "00:00:00",
        segTimeEnd = "23:59:59",
        context = "parking space A",
        plate = "京A12345",
        needAlarm = 0,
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
        executor = Executors.newCachedThreadPool()
    }

    @After
    fun tearDown() {
        executor.shutdownNow()
        busServers.forEach { runCatching { it.close() } }
        httpServer.shutdown()
    }

    @Test(timeout = 2_000)
    fun newCountAndSelectUseTopLevelOperatorEnvelopes() = runTest {
        val requests = startBusServer(expectedRequests = 5) { request, index ->
            newResponder(index) { request, _ ->
                when (operatorTypeOf(request)) {
                    "select_count" -> newOk(request) { put("total_count", 1) }
                    "select_fuzzy" -> newOk(request) {
                        put("dldb_rec", buildJsonArray { add(record.toJsonObject()) })
                    }
                    else -> error("Unexpected operator_type: $request")
                }
            }(request, index)
        }
        val result = client(BusWhitelistSchema.NEW).readAll(device(), credentials)

        val actual = confirmed(result).single()
        assertTrue(record.sameContent(actual))
        val busRequests = requests.get(2, TimeUnit.SECONDS)
        assertEquals(5, busRequests.size)
        assertEquals("get_ems", operationOf(busRequests[1]))
        assertEquals(
            hmacBase64("123456789", signature),
            busRequests[2].getValue("authentication").jsonPrimitive.content,
        )
        val count = busRequests[3]
        assertEquals(
            buildJsonObject {
                put("cmd", "white_list_operator")
                put("id", "999999")
                put("operator_type", "select_count")
            },
            count,
        )
        val select = busRequests[4]
        assertEquals("white_list_operator", operationOf(select))
        assertEquals("select_fuzzy", operatorTypeOf(select))
        assertEquals("1321", select.getValue("id").jsonPrimitive.content)
        assertEquals(JsonPrimitive(""), select.getValue("plate"))
        assertEquals(JsonPrimitive(0), select.getValue("start_pos"))
        assertEquals(JsonPrimitive(1), select.getValue("select_count"))
        assertNoLegacyFields(count)
        assertNoLegacyFields(select)
    }

    @Test(timeout = 2_000)
    fun newReplaceSendsDldbRecAtTopLevelAndConfirmsOnlyAfterReadback() = runTest {
        var stored: CameraWhitelistRecord? = null
        val requests = startBusServer(expectedRequests = 6) { request, index ->
            newResponder(index) { req, _ ->
                when (operatorTypeOf(req)) {
                    "select_count" -> newOk(req) { put("total_count", if (stored == null) 0 else 1) }
                    "select_fuzzy" -> newOk(req) {
                        val rows = stored?.let { listOf(it) }.orEmpty()
                        put("dldb_rec", buildJsonArray { rows.forEach { add(it.toJsonObject()) } })
                    }
                    "update_or_add" -> {
                        val rows = req.getValue("dldb_rec").jsonArray
                        stored = CameraWhitelistRecord.fromJsonObject(rows.single().jsonObject)
                        newOk(req)
                    }
                    else -> error("Unexpected operator_type: $req")
                }
            }(request, index)
        }
        val result = client(BusWhitelistSchema.NEW).replaceAll(device(), credentials, listOf(record))

        assertTrue(result.toString(), result is VzResult.Confirmed<*>)
        val busRequests = requests.get(2, TimeUnit.SECONDS)
        assertEquals(6, busRequests.size)
        val write = busRequests[3]
        assertEquals("update_or_add", operatorTypeOf(write))
        assertEquals(record.toJsonObject(), write.getValue("dldb_rec").jsonArray.single().jsonObject)
        assertNull(write["body"])
        assertNoLegacyFields(write)
        assertEquals(6, busRequests.count { it["module"] == null })
    }

    @Test(timeout = 2_000)
    fun newDeleteUsesSingularPlateKeyAndConfirmsOnlyAfterReadback() = runTest {
        var stored: CameraWhitelistRecord? = record
        val requests = startBusServer(expectedRequests = 8) { request, index ->
            newResponder(index) { req, _ ->
                when (operatorTypeOf(req)) {
                    "select_count" -> newOk(req) { put("total_count", if (stored == null) 0 else 1) }
                    "select_fuzzy" -> newOk(req) {
                        val rows = stored?.let { listOf(it) }.orEmpty()
                        put("dldb_rec", buildJsonArray { rows.forEach { add(it.toJsonObject()) } })
                    }
                    "delete" -> {
                        val plates = req.getValue("plate").jsonArray.map { it.jsonPrimitive.content }
                        if (plates.any { it.equals(record.plate, ignoreCase = true) }) stored = null
                        newOk(req)
                    }
                    else -> error("Unexpected operator_type: $req")
                }
            }(request, index)
        }
        val result = client(BusWhitelistSchema.NEW).deletePlates(device(), credentials, listOf(record.plate))

        assertTrue(result.toString(), result is VzResult.Confirmed<*>)
        val busRequests = requests.get(2, TimeUnit.SECONDS)
        assertEquals(8, busRequests.size)
        val write = busRequests[5]
        assertEquals("delete", operatorTypeOf(write))
        assertEquals(JsonPrimitive(record.plate), write.getValue("plate").jsonArray.single())
        assertNull(write["plates"])
        assertNull(write["deleted"])
        assertNoLegacyFields(write)
    }

    @Test(timeout = 2_000)
    fun newParsingAcceptsStateCodeBodyTotalCountAndRawDldbRecString() = runTest {
        val rawRows = buildJsonArray { add(record.toJsonObject()) }.toString()
        val requests = startBusServer(expectedRequests = 5) { request, index ->
            newResponder(index) { req, _ ->
                when (operatorTypeOf(req)) {
                    "select_count" -> newOk(req) { put("body", buildJsonObject { put("total_count", 1) }) }
                    "select_fuzzy" -> newOk(req) {
                        put("body", buildJsonObject { put("dldb_rec", rawRows) })
                    }
                    else -> error("Unexpected operator_type: $req")
                }
            }(request, index)
        }
        val result = client(BusWhitelistSchema.NEW).readAll(device(), credentials)

        val actual = confirmed(result).single()
        assertTrue(record.sameContent(actual))
        assertEquals(5, requests.get(2, TimeUnit.SECONDS).size)
    }

    @Test(timeout = 2_000)
    fun readTimeoutReportsConcreteExceptionDetails() = runTest {
        startBusServer(expectedRequests = 4) { request, index ->
            if (index == 3) {
                Thread.sleep(400)
                null
            } else {
                newResponder(index)(request, index)
            }
        }
        val result = client(BusWhitelistSchema.NEW, readTimeoutMs = 120).readAll(device(), credentials)

        val failure = result as? VzResult.Failed ?: throw AssertionError("Expected Failed, got $result")
        assertTrue(failure.message, failure.message.contains("SocketTimeoutException"))
        assertTrue(failure.message, failure.message.contains("Read timed out"))
        assertFalse(failure.message.contains("无法连接设备私有 BUS"))
    }

    @Test(timeout = 2_000)
    fun legacyModePreservesOriginalEnvelopes() = runTest {
        val requests = startBusServer(expectedRequests = 4) { request, index ->
            legacyResponder(index)(request, index)
        }
        val result = client(BusWhitelistSchema.LEGACY).readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed<*>)
        val busRequests = requests.get(2, TimeUnit.SECONDS)
        assertEquals(4, busRequests.size)
        assertEquals(
            buildJsonObject {
                put("type", "get_white_list_count")
                put("id", 999999)
                put("module", "BUS_WHITE_LIST_REQUEST")
                put("body", buildJsonObject { put("plate", "") })
            },
            busRequests[2],
        )
        assertEquals(12345, busRequests[0].getValue("id").jsonPrimitive.int)
        assertEquals(1, busRequests[0].getValue("block_flag").jsonPrimitive.int)
        assertEquals(
            VzHash.loginAuth(credentials.username, signature),
            busRequests[1].getValue("authentication").jsonPrimitive.content,
        )
    }

    @Test(timeout = 2_000)
    fun autoFallsBackToLegacyOnWellFormedProtocolRejection() = runTest {
        val connections = startMultiConnectionBusServer(listOf(4, 4)) { connection, request, index ->
            if (connection == 0) {
                newResponder(index) { req, _ ->
                    when (operatorTypeOf(req)) {
                        "select_count" -> newOk(req) { put("state_code", 500) }
                        else -> error("Unexpected request in NEW attempt: $req")
                    }
                }(request, index)
            } else {
                legacyResponder(index)(request, index)
            }
        }
        val result = client(BusWhitelistSchema.AUTO).readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed<*>)
        val requests = connections.get(2, TimeUnit.SECONDS)
        assertEquals(2, requests.size)
        assertEquals(4, requests[0].size)
        assertEquals(4, requests[1].size)
        assertNull(requests[0][2]["module"])
        assertEquals("BUS_WHITE_LIST_REQUEST", requests[1][2].getValue("module").jsonPrimitive.content)
    }

    @Test(timeout = 2_000)
    fun autoDoesNotRetryDestructiveWriteAfterAmbiguousTimeout() = runTest {
        val requests = startBusServer(expectedRequests = 5) { request, index ->
            if (index == 4) {
                Thread.sleep(400)
                null
            } else {
                newResponder(index) { req, requestIndex ->
                    when (operatorTypeOf(req)) {
                        "select_count" -> newOk(req) { put("total_count", if (requestIndex == 2) 0 else 1) }
                        "select_fuzzy" -> newOk(req) { put("dldb_rec", buildJsonArray {}) }
                        "update_or_add" -> newOk(req)
                        else -> error("Unexpected operator_type: $req")
                    }
                }(request, index)
            }
        }
        val result = client(BusWhitelistSchema.AUTO, readTimeoutMs = 120)
            .replaceAll(device(), credentials, listOf(record))

        val failure = result as? VzResult.Failed ?: throw AssertionError("Expected Failed, got $result")
        assertTrue(failure.message, failure.message.contains("写入后读取超时"))
        val busRequests = requests.get(2, TimeUnit.SECONDS)
        assertEquals(5, busRequests.size)
        assertEquals("update_or_add", operatorTypeOf(busRequests[3]))
        assertEquals("select_count", operatorTypeOf(busRequests.last()))
    }

    @Test(timeout = 2_000)
    fun deleteIsNotConfirmedWhenReadbackStillContainsPlate() = runTest {
        val requests = startBusServer(expectedRequests = 8) { request, index ->
            newResponder(index) { req, _ ->
                when (operatorTypeOf(req)) {
                    "select_count" -> newOk(req) { put("total_count", 1) }
                    "select_fuzzy" -> newOk(req) {
                        put("dldb_rec", buildJsonArray { add(record.toJsonObject()) })
                    }
                    "delete" -> newOk(req)
                    else -> error("Unexpected operator_type: $req")
                }
            }(request, index)
        }
        val result = client(BusWhitelistSchema.NEW).deletePlates(device(), credentials, listOf(record.plate))

        val failure = result as? VzResult.Failed ?: throw AssertionError("Expected Failed, got $result")
        assertTrue(failure.message, failure.message.contains("仍包含指定车牌"))
        assertEquals(8, requests.get(2, TimeUnit.SECONDS).size)
    }

    private fun client(
        schema: BusWhitelistSchema,
        readTimeoutMs: Int = 600,
    ): VzPrivateWhitelistClient = VzPrivateWhitelistClient(
        baseClient = OkHttpClient.Builder()
            .connectTimeout(300, TimeUnit.MILLISECONDS)
            .readTimeout(800, TimeUnit.MILLISECONDS)
            .callTimeout(1, TimeUnit.SECONDS)
            .build(),
        schema = schema,
        busConnectTimeoutMs = 300,
        busReadTimeoutMs = readTimeoutMs,
    )

    private fun device(): Device = Device(
        name = "Loopback VZ device",
        host = "127.0.0.1",
        httpPort = httpServer.port,
        busPort = busServers.last().localPort,
    )

    /** Auth responder: start_login publishes no signature, so get_ems must be used on NEW. */
    private fun newResponder(
        requestIndex: Int,
        business: ((JsonObject, Int) -> JsonObject)? = null,
    ): (JsonObject, Int) -> JsonObject? = { request, _ ->
        when {
            requestIndex == 0 -> newOk(request) { put("device_sn", "test-sn") }
            operationOf(request) == "get_ems" -> newOk(request) {
                put("active_id", 1)
                put("signature", signature)
                put("ems", buildJsonArray {})
            }
            operationOf(request) == "login_authentication" -> newOk(request)
            business != null -> business(request, requestIndex)
            else -> error("Unexpected BUS request: $request")
        }
    }

    private fun legacyResponder(requestIndex: Int): (JsonObject, Int) -> JsonObject? = { request, _ ->
        when (requestIndex) {
            0 -> legacyOk(request) { put("module", "TCP_BUS_REQUEST"); put("active_id", 1); put("signature", signature) }
            1 -> legacyOk(request) { put("module", "TCP_BUS_REQUEST") }
            2 -> legacyOk(request) {
                put("module", "BUS_WHITE_LIST_REQUEST")
                put("body", buildJsonObject { put("total_count", 1) })
            }
            3 -> legacyOk(request) {
                put("module", "BUS_WHITE_LIST_REQUEST")
                put("body", buildJsonObject {
                    put("total_count", 1)
                    put("dldb_rec", buildJsonArray { add(record.toJsonObject()) })
                })
            }
            else -> error("Unexpected legacy BUS request: $request")
        }
    }

    private fun newOk(request: JsonObject, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("cmd", request["cmd"] ?: JsonPrimitive(""))
        put("id", request["id"] ?: JsonPrimitive(""))
        put("state_code", 200)
        operatorTypeOf(request)?.let { put("operator_type", it) }
        extra()
    }

    private fun legacyOk(request: JsonObject, extra: JsonObjectBuilder.() -> Unit = {}): JsonObject = buildJsonObject {
        put("type", request["type"] ?: JsonPrimitive(""))
        request["cmd"]?.let { put("cmd", it) }
        put("id", request["id"] ?: JsonPrimitive(""))
        put("state", 200)
        extra()
    }

    private fun operationOf(request: JsonObject): String =
        request["cmd"]?.jsonPrimitive?.contentOrNull ?: request["type"]?.jsonPrimitive?.contentOrNull
        ?: error("BUS request has no operation: $request")

    private fun operatorTypeOf(request: JsonObject): String? =
        request["operator_type"]?.jsonPrimitive?.contentOrNull

    private fun assertNoLegacyFields(request: JsonObject) {
        assertNull(request["module"])
        assertNull(request["block_flag"])
        assertNull(request["body"])
    }

    private fun confirmed(result: VzResult<*>): List<CameraWhitelistRecord> {
        assertTrue(result.toString(), result is VzResult.Confirmed<*>)
        @Suppress("UNCHECKED_CAST")
        return (result as VzResult.Confirmed<List<CameraWhitelistRecord>>).value
    }

    private fun hmacBase64(key: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(message.toByteArray(Charsets.UTF_8)))
    }

    private fun startBusServer(
        expectedRequests: Int,
        responder: (JsonObject, Int) -> JsonObject?,
    ): Future<List<JsonObject>> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 2_000
        busServers += server
        return executor.submit(Callable {
            val requests = mutableListOf<JsonObject>()
            server.use { listener ->
                listener.accept().use { socket ->
                    socket.soTimeout = 1_000
                    val input = DataInputStream(socket.getInputStream())
                    val output = DataOutputStream(socket.getOutputStream())
                    for (index in 0 until expectedRequests) {
                        val request = readRequest(input)
                        requests += request
                        val response = responder(request, index) ?: break
                        output.write(encodeFrame(response))
                        output.flush()
                    }
                }
            }
            requests.toList()
        })
    }

    private fun startMultiConnectionBusServer(
        expectedPerConnection: List<Int>,
        responder: (Int, JsonObject, Int) -> JsonObject?,
    ): Future<List<List<JsonObject>>> {
        val server = ServerSocket(0, expectedPerConnection.size, InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 2_000
        busServers += server
        return executor.submit(Callable {
            val connections = mutableListOf<List<JsonObject>>()
            server.use { listener ->
                expectedPerConnection.forEachIndexed { connectionIndex, expected ->
                    listener.accept().use { socket ->
                        socket.soTimeout = 1_000
                        val input = DataInputStream(socket.getInputStream())
                        val output = DataOutputStream(socket.getOutputStream())
                        val requests = mutableListOf<JsonObject>()
                        for (index in 0 until expected) {
                            val request = readRequest(input)
                            requests += request
                            val response = responder(connectionIndex, request, index) ?: break
                            output.write(encodeFrame(response))
                            output.flush()
                        }
                        connections += requests.toList()
                    }
                }
            }
            connections.toList()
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

    private fun encodeFrame(value: JsonObject): ByteArray {
        val payload = value.toString().toByteArray(Charsets.UTF_8)
        return byteArrayOf(
            0x56,
            0x5A,
            0,
            0,
            (payload.size ushr 24).toByte(),
            (payload.size ushr 16).toByte(),
            (payload.size ushr 8).toByte(),
            payload.size.toByte(),
        ) + payload
    }
}
