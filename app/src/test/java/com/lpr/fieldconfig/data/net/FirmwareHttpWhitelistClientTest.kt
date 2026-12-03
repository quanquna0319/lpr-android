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
    private var dbState = 200
    private var records: List<CameraWhitelistRecord> = listOf(record, other)
    private var nextId = 1

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("OK gethwinfo=00:11:22:33:44:55^12345678-9abcdef0^01^CAM^12.1.2.53^2023-10-25^202310250")

                "/login.php" -> MockResponse()
                    .setResponseCode(200)
                    .setBody("OK")
                    .addHeader("Set-Cookie", "sessionID=abc; Path=/")

                "/dbopr.php" -> {
                    val envelope = json.parseToJsonElement(request.body.readUtf8()).jsonObject
                    synchronized(bodies) { bodies += envelope }
                    when (envelope["operator_type"]?.jsonPrimitive?.content) {
                        "select_count_by_plate" -> success(
                            buildJsonObject {
                                put("state_code", dbState)
                                put("total_count", records.size)
                            },
                        )
                        "select_fuzzy" -> success(
                            buildJsonObject {
                                put("state_code", dbState)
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
                            success(buildJsonObject { put("state_code", dbState) })
                        }
                        "delete_white_list" -> {
                            val plates = envelope["plates"]!!.jsonArray.map { it.jsonPrimitive.content.toCanonicalPlate() }.toSet()
                            records = records.filterNot { it.plate.toCanonicalPlate() in plates }
                            success(buildJsonObject { put("state_code", dbState) })
                        }
                        else -> success(buildJsonObject { put("state_code", dbState) })
                    }
                }

                else -> MockResponse().setResponseCode(404)
            }
        }
        client = FirmwareHttpWhitelistClient(
            OkHttpClient.Builder()
                .connectTimeout(2, TimeUnit.SECONDS)
                .readTimeout(2, TimeUnit.SECONDS)
                .callTimeout(3, TimeUnit.SECONDS)
                .build(),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun String.toCanonicalPlate(): String = trim().lowercase()

    private fun CameraWhitelistRecord.Companion.fromJsonObject(value: JsonObject): CameraWhitelistRecord =
        CameraWhitelistRecord(
            enableTime = value["enable_time"]!!.jsonPrimitive.content,
            overdueTime = value["overdue_time"]!!.jsonPrimitive.content,
            enable = value["enable"]!!.jsonPrimitive.content.toInt(),
            segTimeStart = value["seg_time_start"]!!.jsonPrimitive.content,
            segTimeEnd = value["seg_time_end"]!!.jsonPrimitive.content,
            context = value["context"]!!.jsonPrimitive.content,
            plate = value["plate"]!!.jsonPrimitive.content,
            needAlarm = value["need_alarm"]!!.jsonPrimitive.content.toInt(),
        )

    @Test
    fun readAllUsesFirmwareDboprEnvelope() = runTest {
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val list = (result as VzResult.Confirmed).value
        assertEquals(2, list.size)
        assertTrue(list.any { it.plate == record.plate })
        val select = bodies.first { it["operator_type"]?.jsonPrimitive?.content == "select_fuzzy" }
        assertEquals("white_list_operator", select["cmd"]?.jsonPrimitive?.content)
        assertEquals("999999", select["id"]?.jsonPrimitive?.content)
        assertEquals("", select["plate"]?.jsonPrimitive?.content)
        assertEquals(2, select["select_count"]?.jsonPrimitive?.content?.toIntOrNull())
    }

    @Test
    fun replaceAllSendsRecordsAndVerifiesReadback() = runTest {
        val result = client.replaceAll(device(), credentials, listOf(record))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val replace = bodies.first { it["operator_type"]?.jsonPrimitive?.content == "replace_white_list" }
        val sent = replace["white_list_rec"]!!.jsonArray.single().jsonObject
        assertEquals(record.plate, sent["plate"]?.jsonPrimitive?.content)
        assertEquals(1, bodies.count { it["operator_type"]?.jsonPrimitive?.content == "select_fuzzy" })
    }

    @Test
    fun deletePlatesSendsPlatesAndVerifiesReadback() = runTest {
        records = listOf(other)
        val result = client.deletePlates(device(), credentials, listOf(record.plate))

        assertTrue(result.toString(), result is VzResult.Confirmed)
        val delete = bodies.first { it["operator_type"]?.jsonPrimitive?.content == "delete_white_list" }
        assertEquals(record.plate, delete["plates"]!!.jsonArray.single().jsonPrimitive.content)
        assertEquals(2, bodies.count { it["operator_type"]?.jsonPrimitive?.content == "select_fuzzy" })
    }

    @Test
    fun nonSuccessStateIsReportedAsFailure() = runTest {
        dbState = 500
        val result = client.readAll(device(), credentials)

        assertTrue(result.toString(), result is VzResult.Failed)
        assertTrue((result as VzResult.Failed).message, (result as VzResult.Failed).message.contains("state=500") || (result as VzResult.Failed).message.contains("设备白名单"))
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

    @Test(timeout = 20_000)
    fun dboprTimeoutIsRememberedSoTheNextAttemptFailsFast() = runTest {
        val slow = MockWebServer()
        slow.start()
        slow.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/vb.htm?gethwinfo" -> MockResponse().setResponseCode(200)
                    .setBody("OK gethwinfo=00:11:22:33:44:55^12345678-9abcdef0^01^CAM^12.1.2.53^2023-10-25^202310250")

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
            val dev = Device(
                name = "slow",
                host = slow.url("/").host,
                httpPort = slow.url("/").port,
                createdAt = 1L,
                updatedAt = 1L,
            )

            val first = sut.readAll(dev, credentials)
            assertTrue(first.toString(), first is VzResult.Failed)
            assertTrue((first as VzResult.Failed).message, first.message.contains("无响应"))

            val second = sut.readAll(dev, credentials)
            assertTrue(second.toString(), second is VzResult.Failed)
            assertTrue((second as VzResult.Failed).message, second.message.contains("此前无响应"))
        } finally {
            slow.shutdown()
        }
    }

    private fun success(body: JsonObject): MockResponse = MockResponse()
        .setResponseCode(200)
        .setBody(body.toString())

    private fun device(): Device = Device(
        name = "test",
        host = server.url("/").host,
        httpPort = server.url("/").port,
        createdAt = 1L,
        updatedAt = 1L,
    )
}
