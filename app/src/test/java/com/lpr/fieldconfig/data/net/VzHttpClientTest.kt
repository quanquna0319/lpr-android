package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import com.lpr.fieldconfig.domain.BitrateMode
import com.lpr.fieldconfig.domain.EncodeParams
import com.lpr.fieldconfig.domain.FirmwareVersion
import com.lpr.fieldconfig.domain.ManualPlateResult
import com.lpr.fieldconfig.domain.ManualResultParams
import com.lpr.fieldconfig.domain.NetworkConfig
import com.lpr.fieldconfig.domain.OsdParams
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class VzHttpClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: VzHttpClient

    private val network = NetworkConfig(
        ip = "192.0.2.20",
        netmask = "255.255.255.0",
        gateway = "192.0.2.1",
        dns = "192.0.2.53",
        httpPort = 8080,
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = VzHttpClient()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun device(): Device = Device(
        name = "Mock Vz device",
        host = server.url("/").host,
        httpPort = server.url("/").port,
    )

    private fun respond(body: String, code: Int = 200) {
        server.enqueue(
            MockResponse()
                .setResponseCode(code)
                .setHeader("Content-Type", "application/json")
                .setBody(body),
        )
    }

    @Test
    fun readNetworkParsesNestedJsonAndUsesVerifiedGetEndpoint() = runTest {
        respond(
            """{"data":{"netip":"192.0.2.20","netmask":"255.255.255.0","gateway":"192.0.2.1","dnsip":"192.0.2.53","httpport":8080}}""",
        )
        val result = client.readNetwork(device())
        assertTrue(result.toString(), result is VzResult.Confirmed)
        assertEquals(network, (result as VzResult.Confirmed).value)

        val request = server.takeRequest(1, TimeUnit.SECONDS)
        assertNotNull(request)
        assertEquals("GET", request!!.method)
        assertEquals("/vb.htm?getnetip&getnetmask&getgateway&getdnsip", request.path)
    }

    @Test
    fun readNetworkParsesKeyValueTextAndDefaultsMissingDnsAndPort() = runTest {
        respond("netip=192.0.2.30&netmask=255.255.255.0&gateway=192.0.2.1")
        val result = client.readNetwork(device())
        assertTrue(result is VzResult.Confirmed)
        val value = (result as VzResult.Confirmed).value
        assertEquals("192.0.2.30", value.ip)
        assertEquals("", value.dns)
        assertEquals(80, value.httpPort)
    }

    @Test
    fun writeNetworkUsesExactQueryAndConfirmsOnlyMatchingReadback() = runTest {
        respond(
            """{"result":"ok","netip":"192.0.2.20","netmask":"255.255.255.0","gateway":"192.0.2.1","dnsip":"192.0.2.53","httpport":8080}""",
        )
        val result = client.writeNetwork(device(), network)
        assertTrue(result is VzResult.Confirmed)
        assertEquals(network, (result as VzResult.Confirmed).value)
        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("GET", request.method)
        assertEquals(
            "/vb.htm?netip=192.0.2.20&netmask=255.255.255.0&gateway=192.0.2.1&dnsip=192.0.2.53&httpport=8080",
            request.path,
        )
    }

    @Test
    fun writeNetworkClassifiesBareAckFailureAndMismatch() = runTest {
        respond("OK")
        assertTrue(client.writeNetwork(device(), network) is VzResult.Confirmed)

        respond("not a protocol response")
        val unverified = client.writeNetwork(device(), network)
        assertTrue(unverified is VzResult.SentUnverified)
        assertEquals(network, (unverified as VzResult.SentUnverified).value)

        respond("""{"success":false,"message":"denied"}""")
        assertTrue(client.writeNetwork(device(), network) is VzResult.Failed)

        respond("""{"netip":"192.0.2.99","netmask":"255.255.255.0","gateway":"192.0.2.1","dnsip":"192.0.2.53","httpport":8080}""")
        val mismatch = client.writeNetwork(device(), network)
        assertTrue(mismatch is VzResult.Failed)
        assertEquals("设备响应与请求不一致", (mismatch as VzResult.Failed).message)
    }

    @Test
    fun firmwareParsesTextJsonAndXmlAndProbeIsReachable() = runTest {
        respond("softwareversion:1.2.3.53")
        assertEquals(FirmwareVersion(1, 2, 3, 53), (client.readFirmware(device()) as VzResult.Confirmed).value)
        assertEquals("/vb.htm?paratest=softwareversion", server.takeRequest().path)

        respond("""{"firmware":"2.4.6.8"}""")
        assertEquals(FirmwareVersion(2, 4, 6, 8), (client.probe(device()) as VzResult.Confirmed).value.firmware)

        respond("<response><software_version>3.5.7.9</software_version></response>")
        assertEquals(FirmwareVersion(3, 5, 7, 9), (client.readFirmware(device()) as VzResult.Confirmed).value)
    }

    @Test
    fun restartRequiresRecognitionBeforeConfirming() = runTest {
        respond("")
        val unverified = client.restart(device())
        assertTrue(unverified is VzResult.SentUnverified)
        assertEquals("/vb.htm?ipcamrestartcmd", server.takeRequest().path)

        respond("""{"ret":0}""")
        assertTrue(client.restart(device()) is VzResult.Confirmed)

        respond("""{"ret":-1,"errmsg":"busy"}""")
        assertTrue(client.restart(device()) is VzResult.Failed)
    }

    @Test
    fun avsEncodeWriteHasVerifiedRequestShapeAndRequiresCompleteReadback() = runTest {
        respond(
            """{"body":{"encode_param":"{\"stream_id\":1,\"resolution\":2,\"frame_rate\":25,\"rate_type\":0,\"data_rate\":2048,\"encode_type\":1,\"video_quality\":80}"}}""",
        )
        val params = EncodeParams(
            channel = 0,
            streamIndex = 1,
            resolution = 2,
            frameRate = 25,
            dataRate = 2048,
            rateType = 0,
            bitrateMode = BitrateMode.CBR,
            encodeType = "1",
            encodeTypeCode = 1,
            imageQuality = 80,
            videoQuality = 80,
        )
        val result = client.writeEncode(device(), params)
        assertTrue(result is VzResult.Confirmed)
        assertEquals(params, (result as VzResult.Confirmed).value)

        val request = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/avsjson.php?channel=0", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("AVS_SET_ENCODE_PARAM", body["type"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("channel"))
        val envelope = body["body"]!!.jsonObject
        assertEquals("1", envelope["default_stream"]!!.jsonPrimitive.content)
        val encoded = envelope["encode_param"]!!.jsonPrimitive
        assertTrue(encoded.isString)
        val payload = Json.parseToJsonElement(encoded.content).jsonObject
        assertEquals("1", payload["stream_id"]!!.jsonPrimitive.content)
        assertEquals("2", payload["resolution"]!!.jsonPrimitive.content)
        assertEquals("25", payload["frame_rate"]!!.jsonPrimitive.content)
        assertEquals("0", payload["rate_type"]!!.jsonPrimitive.content)
        assertEquals("2048", payload["data_rate"]!!.jsonPrimitive.content)
        assertEquals("1", payload["encode_type"]!!.jsonPrimitive.content)
        assertEquals("80", payload["video_quality"]!!.jsonPrimitive.content)
        assertFalse(payload.containsKey("width"))
        assertFalse(payload.containsKey("height"))
        assertFalse(payload.containsKey("bitrate_mode"))
        assertFalse(payload.containsKey("image_quality"))
    }

    @Test
    fun avsWritesRequireEverySubmittedFieldInReadback() = runTest {
        respond("""{"body":{"encode_param":"{\"stream_id\":1,\"frame_rate\":25}"}}""")
        val encode = EncodeParams(streamIndex = 1, resolution = 2, frameRate = 25)
        val partialEncode = client.writeEncode(device(), encode)
        assertTrue(partialEncode is VzResult.SentUnverified)
        assertEquals(encode, (partialEncode as VzResult.SentUnverified).value)

        respond("""{"body":{"encode_param":"{\"stream_id\":1,\"resolution\":2,\"frame_rate\":30}"}}""")
        assertTrue(client.writeEncode(device(), encode) is VzResult.Failed)

        respond("""{"body":{"osd_param":{"date":{"enable":true}}}}""")
        val osd = OsdParams(timestampEnabled = true, textEnabled = false)
        val partialOsd = client.writeOsd(device(), osd)
        assertTrue(partialOsd is VzResult.SentUnverified)
        assertEquals(osd, (partialOsd as VzResult.SentUnverified).value)

        respond("""{"body":{"osd_param":{"date":{"enable":false},"text":{"enable":false}}}}""")
        assertTrue(client.writeOsd(device(), osd) is VzResult.Failed)

        respond("""{"body":{"manu_enable":true,"manu_mode":1,"manu_results":[{"src":"a","time":1,"type":"1"}]}}""")
        val manual = ManualResultParams(
            enabled = true,
            mode = 1,
            results = listOf(ManualPlateResult(plate = "", src = "a", dst = "b", time = 1, plateType = "1")),
        )
        val partialManual = client.writeManual(device(), manual)
        assertTrue(partialManual is VzResult.SentUnverified)
        assertEquals(manual, (partialManual as VzResult.SentUnverified).value)

        respond("""{"body":{"manu_enable":true,"manu_mode":1,"manu_results":[{"src":"x","dst":"b","time":1,"type":"1"}]}}""")
        assertTrue(client.writeManual(device(), manual) is VzResult.Failed)

        respond("""{"success":true}""")
        val acknowledgedOnly = client.writeEncode(device(), EncodeParams(streamIndex = 1, frameRate = 25))
        assertTrue(acknowledgedOnly is VzResult.SentUnverified)
    }

    @Test
    fun avsWritePreflightRejectsUnprovenEditsWithoutSending() = runTest {
        val encode = client.writeEncode(device(), EncodeParams(width = 1280, height = 720, resolution = 2))
        assertTrue(encode is VzResult.Failed)
        assertTrue((encode as VzResult.Failed).message.contains("分辨率"))

        val codec = client.writeEncode(device(), EncodeParams(encodeType = "H264"))
        assertTrue(codec is VzResult.Failed)
        assertTrue((codec as VzResult.Failed).message.contains("编码类型"))

        val rateMode = client.writeEncode(device(), EncodeParams(bitrateMode = BitrateMode.CBR))
        assertTrue(rateMode is VzResult.Failed)
        assertTrue((rateMode as VzResult.Failed).message.contains("码率类型"))

        val manual = client.writeManual(
            device(),
            ManualResultParams(results = listOf(ManualPlateResult(plate = "示A12345"))),
        )
        assertTrue(manual is VzResult.Failed)
        assertTrue((manual as VzResult.Failed).message.contains("手动结果"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun avsOsdPreservesUnchangedSourceOnlyFieldsAndChecksThem() = runTest {
        respond("""{"body":{"osd_param":{"logo_x":10,"logo_y":20}}}""")
        val params = OsdParams(
            logoX = 10,
            logoY = 20,
            rawJson = """{"body":{"osd_param":{"logo_x":10,"logo_y":20}}}""",
        )
        val result = client.writeOsd(device(), params)
        assertTrue(result is VzResult.Confirmed)
        assertEquals(params, (result as VzResult.Confirmed).value)
        val request = server.takeRequest()!!
        val osd = Json.parseToJsonElement(request.body.readUtf8()).jsonObject["body"]!!.jsonObject["osd_param"]!!.jsonObject
        assertEquals("10", osd["logo_x"]!!.jsonPrimitive.content)
        assertEquals("20", osd["logo_y"]!!.jsonPrimitive.content)

        respond("""{"body":{"osd_param":{"logo_x":99,"logo_y":20}}}""")
        assertTrue(client.writeOsd(device(), params) is VzResult.Failed)
    }

    @Test
    fun avsReadParsesEmbeddedEncodeAndVerifiedOsdResponses() = runTest {
        respond(
            """{"body":{"encode_param":"{\"stream_id\":1,\"resolution\":2,\"frame_rate\":25,\"rate_type\":0,\"data_rate\":2048,\"encode_type\":1,\"video_quality\":80}"}}""",
        )
        val encode = client.readEncode(device()) as VzResult.Confirmed
        assertEquals(1, encode.value.streamIndex)
        assertEquals(2, encode.value.resolution)
        assertEquals(25, encode.value.frameRate)
        assertEquals(2048, encode.value.dataRate)
        assertEquals(0, encode.value.rateType)
        assertEquals(1, encode.value.encodeTypeCode)
        assertEquals(80, encode.value.videoQuality)
        assertEquals(BitrateMode.CBR, encode.value.bitrateMode)
        assertNotNull(encode.value.rawJson)
        val getRequest = server.takeRequest()
        assertEquals("/avsjson.php?channel=0", getRequest.path)
        val getBody = Json.parseToJsonElement(getRequest.body.readUtf8()).jsonObject
        assertEquals("AVS_GET_ENCODE_PARAM", getBody["type"]!!.jsonPrimitive.content)
        assertFalse(getBody.containsKey("channel"))

        respond(
            """{"body":{"osd_param":{"realtime_show":true,"distance":100,"plate_pos":1,"realtime_result":false,"virtualloop_area":true,"date":{"enable":true,"date_format":"YYYY-MM-DD"},"text":{"enable":false,"timeout":5}}}}""",
        )
        val osd = client.readOsd(device()) as VzResult.Confirmed
        assertEquals(true, osd.value.timestampEnabled)
        assertEquals("YYYY-MM-DD", osd.value.dateFormat)
        assertEquals(false, osd.value.textEnabled)
        assertEquals(5, osd.value.textTimeout)
        assertEquals(true, osd.value.realtimeShow)
        assertEquals(100, osd.value.distance)
        assertEquals(1, osd.value.platePos)
        assertEquals(false, osd.value.realtimeResult)
        assertEquals(true, osd.value.virtualLoopArea)
    }

    @Test
    fun avsOsdAndManualWritesUseVerifiedBodyShapes() = runTest {
        respond(
            """{"body":{"osd_param":{"realtime_show":true,"distance":100,"plate_pos":1,"realtime_result":false,"virtualloop_area":true,"date":{"enable":true,"date_format":"YYYY-MM-DD"},"text":{"enable":true,"timeout":5}}}}""",
        )
        val osd = OsdParams(
            timestampEnabled = true,
            textEnabled = true,
            textTimeout = 5,
            dateFormat = "YYYY-MM-DD",
            realtimeShow = true,
            distance = 100,
            platePos = 1,
            realtimeResult = false,
            virtualLoopArea = true,
        )
        assertTrue(client.writeOsd(device(), osd) is VzResult.Confirmed)
        val osdRequest = server.takeRequest(1, TimeUnit.SECONDS)!!
        val osdBody = Json.parseToJsonElement(osdRequest.body.readUtf8()).jsonObject
        assertEquals("AVS_SET_OSD_PARAM", osdBody["type"]!!.jsonPrimitive.content)
        val osdParam = osdBody["body"]!!.jsonObject["osd_param"]!!.jsonObject
        assertEquals("true", osdParam["realtime_show"]!!.jsonPrimitive.content)
        assertEquals("100", osdParam["distance"]!!.jsonPrimitive.content)
        assertEquals("1", osdParam["plate_pos"]!!.jsonPrimitive.content)
        assertEquals("false", osdParam["realtime_result"]!!.jsonPrimitive.content)
        assertEquals("true", osdParam["virtualloop_area"]!!.jsonPrimitive.content)
        assertEquals("true", osdParam["date"]!!.jsonObject["enable"]!!.jsonPrimitive.content)
        assertEquals("YYYY-MM-DD", osdParam["date"]!!.jsonObject["date_format"]!!.jsonPrimitive.content)
        assertEquals("true", osdParam["text"]!!.jsonObject["enable"]!!.jsonPrimitive.content)
        assertEquals("5", osdParam["text"]!!.jsonObject["timeout"]!!.jsonPrimitive.content)

        respond(
            """{"body":{"manu_enable":true,"manu_mode":1,"manu_results":[{"src":"2026-01-01 10:00:00","dst":"2026-01-01 10:00:01","time":1,"type":"1"}]}}""",
        )
        val manual = ManualResultParams(
            enabled = true,
            mode = 1,
            rawJson = """{"body":{"manu_results":[{"src":"2026-01-01 10:00:00","dst":"2026-01-01 10:00:01","time":1,"type":"1","plate":"示A12345","color":"blue","direction":"forward"}]}}""",
            results = listOf(
                ManualPlateResult(
                    plate = "",
                    plateType = "1",
                    src = "2026-01-01 10:00:00",
                    dst = "2026-01-01 10:00:01",
                    time = 1,
                ),
            ),
        )
        assertTrue(client.writeManual(device(), manual) is VzResult.Confirmed)
        val manualRequest = server.takeRequest(1, TimeUnit.SECONDS)!!
        val manualBody = Json.parseToJsonElement(manualRequest.body.readUtf8()).jsonObject
        assertEquals("AVS_SET_MANU_RESULT_PARAM", manualBody["type"]!!.jsonPrimitive.content)
        val manualPayload = manualBody["body"]!!.jsonObject
        assertEquals("true", manualPayload["manu_enable"]!!.jsonPrimitive.content)
        assertEquals("1", manualPayload["manu_mode"]!!.jsonPrimitive.content)
        val result = manualPayload["manu_results"]!!.jsonArray.single().jsonObject
        assertEquals("2026-01-01 10:00:00", result["src"]!!.jsonPrimitive.content)
        assertEquals("2026-01-01 10:00:01", result["dst"]!!.jsonPrimitive.content)
        assertEquals("1", result["time"]!!.jsonPrimitive.content)
        assertEquals("1", result["type"]!!.jsonPrimitive.content)
        assertFalse(result.containsKey("plate"))
        assertFalse(result.containsKey("color"))
        assertFalse(result.containsKey("direction"))
    }

    @Test
    fun avsManualClearUsesEmptyVerifiedArrayAndRequiresEmptyReadback() = runTest {
        respond("""{"body":{"manu_results":[]}}""")
        val result = client.writeManual(device(), ManualResultParams())
        assertTrue(result is VzResult.Confirmed)
        assertEquals(ManualResultParams(), (result as VzResult.Confirmed).value)
        val request = server.takeRequest()!!
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertTrue(body["body"]!!.jsonObject["manu_results"]!!.jsonArray.isEmpty())

        respond("""{"body":{"manu_results":[{"src":"a","dst":"b","time":1,"type":"1"}]}}""")
        assertTrue(client.writeManual(device(), ManualResultParams()) is VzResult.Failed)
    }

    @Test
    fun avsManualReadAcceptsSourceOnlyResultRows() = runTest {
        respond(
            """{"body":{"manu_enable":true,"manu_mode":1,"manu_results":[{"src":"2026-01-01 10:00:00","dst":"2026-01-01 10:00:01","time":1,"type":"2","color":"blue"}]}}""",
        )
        val manual = client.readManual(device()) as VzResult.Confirmed
        assertEquals(true, manual.value.enabled)
        assertEquals(1, manual.value.mode)
        val row = manual.value.results.single()
        assertEquals("", row.plate)
        assertEquals("2026-01-01 10:00:00", row.src)
        assertEquals("2026-01-01 10:00:01", row.dst)
        assertEquals(1, row.time)
        assertEquals("2", row.plateType)
        assertEquals("blue", row.plateColor)
    }

    @Test
    fun basicAuthIsSentAndCookieLoginRetriesWithoutLeakingCredentialsToResult() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Set-Cookie", "session=abc123; Path=/")
                .setBody("OK"),
        )
        respond("""{"softwareversion":"1.2.3.53"}""")

        val credentials = VzCredentials("admin", "s3cr3t")
        assertFalse(credentials.toString().contains("s3cr3t"))
        val result = client.readFirmware(device(), credentials)
        assertTrue(result is VzResult.Confirmed)

        val initial = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals(Credentials.basic("admin", "s3cr3t"), initial.getHeader("Authorization"))
        val login = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("/login.php", login.path)
        assertEquals("POST", login.method)
        val loginBody = login.body.readUtf8()
        assertFalse(loginBody.contains("s3cr3t"))
        assertTrue(loginBody.isNotBlank())
        assertTrue(login.getHeader("Content-Type")!!.startsWith("application/x-www-form-urlencoded"))
        assertEquals(Credentials.basic("admin", "s3cr3t"), login.getHeader("Authorization"))
        val retry = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals(Credentials.basic("admin", "s3cr3t"), retry.getHeader("Authorization"))
        assertEquals("session=abc123", retry.getHeader("Cookie"))
    }

    @Test
    fun credentialedRequestsRejectPublicAddressesBeforeNetworkAccess() = runTest {
        val publicDevice = Device(name = "Public", host = "8.8.8.8", httpPort = 80)
        val result = client.readFirmware(publicDevice, VzCredentials("admin", "s3cr3t"))
        assertTrue(result is VzResult.Failed)
        assertTrue((result as VzResult.Failed).message.contains("公网"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun httpErrorsAndInvalidAddressesReturnSafeFailures() = runTest {
        respond("server error", 500)
        val failure = client.readFirmware(device())
        assertTrue(failure is VzResult.Failed)
        assertEquals("设备返回 HTTP 500", (failure as VzResult.Failed).message)

        val invalid = client.readFirmware(Device(name = "bad", host = "http://[", httpPort = 80))
        assertTrue(invalid is VzResult.Failed)
        assertEquals("设备地址无效", (invalid as VzResult.Failed).message)
    }
}
