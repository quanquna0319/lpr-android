package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class FirmwareHttpWhitelistClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: FirmwareHttpWhitelistClient

    private val credentials = VzCredentials("tester", "secret")
    private val json = Json { ignoreUnknownKeys = true }
    private val record = CameraWhitelistRecord(
        enableTime = "2026-01-02 03:04:05",
        overdueTime = "2026-12-31 23:59:59",
        enable = 1,
        segTimeStart = "00:00:00",
        segTimeEnd = "23:59:59",
        context = "车位A",
        plate = "示A12345",
        needAlarm = 0,
    )
    private val other = record.copy(context = "other", plate = "沪B67890")
    private val bodies = mutableListOf<JsonObject>()
    private val paths = mutableListOf<String>()
    private val rawBodies = mutableListOf<String>()
    private var dbState = 200
    private var stateFieldName = "state_code"
    private var records: List<CameraWhitelistRecord> = listOf(record, other)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        server.dispatcher = testDispatcher()
        client = clientFor(server)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun testDispatcher(): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
            "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200).setBody(HW_INFO)

            "/login.php" -> MockResponse()
                .setResponseCode(200)
                .setBody("OK")
                .addHeader("Set-Cookie", "sessionID=abc; Path=/")

            "/dbopr.php" -> {
                val raw = request.body.readUtf8()
                synchronized(paths) {
                    paths += request.path.orEmpty()
                    rawBodies += raw
                }
                val envelope = json.parseToJsonElement(raw).jsonObject
                synchronized(bodies) { bodies += envelope }
                when (envelope["operator_type"]?.jsonPrimitive?.content) {
                    "select_count_by_plate" -> success(
                        buildJsonObject {
                            put(stateFieldName, dbState)
                            put("total_count", records.size)
                        },
                    )
                    "select_fuzzy" -> success(
                        buildJsonObject {
                            put(stateFieldName, dbState)
                            put("total_count", records.size)
                            putJsonArray("dldb_rec") {
                                records.forEach { add(it.toJsonObject()) }
                            }
                        },
                    )
                    "replace_white_list" -> {
                        records = envelope["white_list_rec"]!!.jsonArray.map { value ->
                            CameraWhitelistRecord.fromJsonObject(value.jsonObject)
                        }
                        success(buildJsonObject { put(stateFieldName, dbState) })
                    }
                    "delete_white_list" -> {
                        val plates = envelope["plates"]!!.jsonArray
                            .map { it.jsonPrimitive.content.trim().lowercase() }
                            .toSet()
                        records = records.filterNot { it.plate.trim().lowercase() in plates }
                        success(buildJsonObject { put(stateFieldName, dbState) })
                    }
                    else -> success(buildJsonObject { put(stateFieldName, dbState) })
                }
            }

            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun success(body: JsonObject): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body.toString())

    private fun clientFor(target: MockWebServer): FirmwareHttpWhitelistClient = FirmwareHttpWhitelistClient(
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.SECONDS)
            .build(),
    )

    private fun deviceFor(target: MockWebServer): Device = Device(
        name = "test",
        host = target.url("/").host,
        httpPort = target.url("/").port,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun device(): Device = deviceFor(server)

    private fun recordedPaths(): List<String> = synchronized(paths) { paths.toList() }

    private fun recordedBodies(): List<JsonObject> = synchronized(bodies) { bodies.toList() }

    private fun recordedRawBodies(): List<String> = synchronized(rawBodies) { rawBodies.toList() }

    @Test
    fun readAllUsesFirmwareDboprEnvelopeWithExactPathAndBody() = runTest {
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val list = (result as VzResult.Confirmed).value
        assertEquals(2, list.size)
        assertTrue(list.any { it.plate == record.plate })
        assertEquals(
            listOf("/dbopr.php", "/dbopr.php"),
            recordedPaths(),
        )
        assertEquals(
            """{"cmd":"white_list_operator","id":"999999","operator_type":"select_count_by_plate","plate":""}""",
            recordedRawBodies()[0],
        )
        assertEquals(
            """{"cmd":"white_list_operator","id":"999999","operator_type":"select_fuzzy","plate":"","start_pos":0,"select_count":2}""",
            recordedRawBodies()[1],
        )
    }

    @Test
    fun replaceAllSendsNewOperatorWithExactBodyAndVerifiesReadback() = runTest {
        val result = client.replaceAll(device(), credentials, listOf(record))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val replace = recordedBodies().first { it["operator_type"]?.jsonPrimitive?.content == "replace_white_list" }
        val sent = replace["white_list_rec"]!!.jsonArray.single().jsonObject
        assertEquals(record.plate, sent["plate"]?.jsonPrimitive?.content)
        assertEquals(
            """{"cmd":"white_list_operator","id":"999999","operator_type":"replace_white_list","white_list_rec":[{"enable_time":"2026-01-02 03:04:05","overdue_time":"2026-12-31 23:59:59","enable":1,"seg_time_start":"00:00:00","seg_time_end":"23:59:59","context":"车位A","plate":"示A12345","need_alarm":0}]}""",
            recordedRawBodies()[0],
        )
        assertTrue(recordedBodies().none { it["operator_type"]?.jsonPrimitive?.content == "update_or_add" })
        assertEquals(1, recordedBodies().count { it["operator_type"]?.jsonPrimitive?.content == "select_fuzzy" })
    }

    @Test
    fun deletePlatesSendsNewOperatorWithExactBodyAndVerifiesReadback() = runTest {
        records = listOf(other)
        val result = client.deletePlates(device(), credentials, listOf(record.plate))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val delete = recordedBodies().first { it["operator_type"]?.jsonPrimitive?.content == "delete_white_list" }
        assertEquals(record.plate, delete["plates"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(
            """{"cmd":"white_list_operator","id":"999999","operator_type":"delete_white_list","plates":["示A12345"]}""",
            recordedRawBodies()[2],
        )
        assertTrue(recordedBodies().none { it["operator_type"]?.jsonPrimitive?.content == "delete" })
        assertEquals(2, recordedBodies().count { it["operator_type"]?.jsonPrimitive?.content == "select_fuzzy" })
    }

    @Test
    fun responseWithStateFieldInsteadOfStateCodeIsAccepted() = runTest {
        stateFieldName = "state"
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(2, (result as VzResult.Confirmed).value.size)
    }

    @Test
    fun nonSuccessStateFieldIsReportedAsFailure() = runTest {
        stateFieldName = "state"
        dbState = 500
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Failed)
        val message = (result as VzResult.Failed).message
        assertTrue(message, message.contains("state=500"))
    }

    @Test
    fun nonSuccessStateCodeIsReportedAsFailure() = runTest {
        dbState = 500
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Failed)
        val message = (result as VzResult.Failed).message
        assertTrue(message, message.contains("state=500") || message.contains("设备白名单"))
    }

    @Test
    fun aliasWriteOperatorIsUsedWhenWebUiOperatorIsRejected() = runTest {
        val seen = mutableListOf<String>()
        val aliasServer = rejectingServer("replace_white_list", seen)
        try {
            val result = clientFor(aliasServer).replaceAll(deviceFor(aliasServer), credentials, listOf(record))

            assertTrue(result.toString(), result is VzResult.Confirmed)
            assertEquals(
                listOf("replace_white_list", "update_or_add", "select_count_by_plate", "select_fuzzy"),
                synchronized(seen) { seen.take(4) },
            )
        } finally {
            aliasServer.shutdown()
        }
    }

    @Test
    fun aliasDeleteOperatorIsUsedWhenWebUiOperatorIsRejected() = runTest {
        val seen = mutableListOf<String>()
        val aliasServer = rejectingServer("delete_white_list", seen)
        try {
            val result = clientFor(aliasServer).deletePlates(deviceFor(aliasServer), credentials, listOf(record.plate))

            assertTrue(result.toString(), result is VzResult.Confirmed)
            val snapshot = synchronized(seen) { seen.toList() }
            assertTrue(snapshot.toString(), snapshot.contains("delete_white_list"))
            assertTrue(snapshot.toString(), snapshot.contains("delete"))
        } finally {
            aliasServer.shutdown()
        }
    }

    @Test
    fun unsupportedDboprEndpointIsReportedAsHttp404() = runTest {
        val missing = MockWebServer()
        missing.start()
        missing.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200).setBody(HW_INFO)
                "/login.php" -> MockResponse().setResponseCode(200).setBody("OK")
                    .addHeader("Set-Cookie", "sessionID=abc; Path=/")
                else -> MockResponse().setResponseCode(404)
            }
        }
        try {
            val result = clientFor(missing).readAll(deviceFor(missing), credentials)

            assertTrue(result.toString(), result is VzResult.Failed)
            val message = (result as VzResult.Failed).message
            assertTrue(message, message.contains("不支持 /dbopr.php 端点"))
        } finally {
            missing.shutdown()
        }
    }

    private fun rejectingServer(rejected: String, seen: MutableList<String>): MockWebServer {
        val target = MockWebServer()
        target.start()
        val localRecords = mutableListOf(record, other)
        target.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200).setBody(HW_INFO)

                "/login.php" -> MockResponse().setResponseCode(200).setBody("OK")
                    .addHeader("Set-Cookie", "sessionID=abc; Path=/")

                "/dbopr.php" -> {
                    val envelope = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    val operator = envelope["operator_type"]?.jsonPrimitive?.content.orEmpty()
                    synchronized(seen) { seen += operator }
                    when {
                        operator == rejected -> success(
                            buildJsonObject {
                                put("state_code", 400)
                                put("message", "operator_type not support")
                            },
                        )
                        operator == "select_count_by_plate" -> success(
                            buildJsonObject {
                                put("state_code", 200)
                                put("total_count", localRecords.size)
                            },
                        )
                        operator == "select_fuzzy" -> success(
                            buildJsonObject {
                                put("state_code", 200)
                                put("total_count", localRecords.size)
                                putJsonArray("dldb_rec") {
                                    localRecords.forEach { add(it.toJsonObject()) }
                                }
                            },
                        )
                        operator == "update_or_add" || operator == "replace_white_list" -> {
                            localRecords.clear()
                            localRecords.addAll(
                                envelope["white_list_rec"]!!.jsonArray.map { value ->
                                    CameraWhitelistRecord.fromJsonObject(value.jsonObject)
                                },
                            )
                            success(buildJsonObject { put("state_code", 200) })
                        }
                        operator == "delete" || operator == "delete_white_list" -> {
                            val plates = envelope["plates"]!!.jsonArray
                                .map { it.jsonPrimitive.content.trim().lowercase() }
                                .toSet()
                            localRecords.removeAll { it.plate.trim().lowercase() in plates }
                            success(buildJsonObject { put("state_code", 200) })
                        }
                        else -> success(buildJsonObject { put("state_code", 200) })
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }
        return target
    }

    @Test
    fun fallbackClientUsesSecondTransportWhenFirstFails() = runTest {
        val first = object : WhitelistClient {
            override suspend fun readAll(d: Device, c: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
                VzResult.Failed("first down")
            override suspend fun replaceAll(
                d: Device,
                c: VzCredentials,
                r: List<CameraWhitelistRecord>,
            ): VzResult<Unit> = VzResult.Failed("first down")
            override suspend fun deletePlates(
                d: Device,
                c: VzCredentials,
                p: List<String>,
            ): VzResult<Unit> = VzResult.Failed("first down")
        }
        val second = object : WhitelistClient {
            override suspend fun readAll(d: Device, c: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
                VzResult.Confirmed(listOf(record))
            override suspend fun replaceAll(
                d: Device,
                c: VzCredentials,
                r: List<CameraWhitelistRecord>,
            ): VzResult<Unit> = VzResult.Confirmed(Unit)
            override suspend fun deletePlates(
                d: Device,
                c: VzCredentials,
                p: List<String>,
            ): VzResult<Unit> = VzResult.Confirmed(Unit)
        }
        val fallback = FallbackWhitelistClient(first, second)
        val result = fallback.readAll(device(), credentials)
        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(record.plate, (result as VzResult.Confirmed).value.single().plate)
    }

    @Test
    fun emptyDboprBodyIsReportedAsFirmwareSwitchingToBus() = runTest {
        val empty = MockWebServer()
        empty.start()
        empty.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200).setBody(HW_INFO)
                "/login.php" -> MockResponse().setResponseCode(200).setBody("OK")
                    .addHeader("Set-Cookie", "sessionID=abc; Path=/")
                else -> MockResponse().setResponseCode(200).setBody("")
            }
        }
        try {
            val result = clientFor(empty).readAll(deviceFor(empty), credentials)

            assertTrue(result.toString(), result is VzResult.Failed)
            val message = (result as VzResult.Failed).message
            assertTrue(message, message.contains("固件不返回结构化错误"))
            assertTrue(message, message.contains("已切换到私有 BUS 通道"))
        } finally {
            empty.shutdown()
        }
    }

    @Test(timeout = 20_000L)
    fun dboprTimeoutIsRememberedAndReportsRealCause() = runTest {
        val slow = MockWebServer()
        slow.start()
        slow.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200).setBody(HW_INFO)

                "/login.php" -> MockResponse().setResponseCode(200).setBody("OK")
                    .addHeader("Set-Cookie", "sessionID=abc; Path=/")

                "/dbopr.php" -> MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
                else -> MockResponse().setResponseCode(404)
            }
        }
        try {
            val timeoutClient = OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .callTimeout(2, TimeUnit.SECONDS)
                .build()
            val sut = FirmwareHttpWhitelistClient(timeoutClient, dboprClient = timeoutClient)
            val dev = deviceFor(slow)

            val first = sut.readAll(dev, credentials)
            assertTrue(first.toString(), first is VzResult.Failed)
            val firstMessage = (first as VzResult.Failed).message
            assertTrue(firstMessage, firstMessage.contains("5 秒内未收到设备响应"))
            assertTrue(firstMessage, firstMessage.contains("SocketTimeoutException"))

            val second = sut.readAll(dev, credentials)
            assertTrue(second.toString(), second is VzResult.Failed)
            val secondMessage = (second as VzResult.Failed).message
            assertTrue(secondMessage, secondMessage.contains("此前无响应"))
            assertTrue(secondMessage, secondMessage.contains("SocketTimeoutException"))
        } finally {
            slow.shutdown()
        }
    }

    private companion object {
        const val HW_INFO = "OK gethwinfo=00:11:22:33:44:55^12345678-9abcdef0^01^CAM^12.1.2.53^2023-10-25^202310250"
    }
}
