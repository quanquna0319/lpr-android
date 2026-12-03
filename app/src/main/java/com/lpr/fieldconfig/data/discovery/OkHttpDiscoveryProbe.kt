package com.lpr.fieldconfig.data.discovery

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Two-step HTTP fingerprint. The hardware-info gate is the only confirmed signal; a firmware
 * string is read afterwards for display and never substitutes for that gate.
 * No credentials, cookies, redirects, DNS hostnames or writes are used.
 */
class OkHttpDiscoveryProbe : HttpDiscoveryProbe {
    override suspend fun probe(host: String, port: Int, config: DiscoveryConfig): HttpProbeResult = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .build()

        suspend fun get(path: String): Triple<Int?, String?, Boolean> {
            val url = "http://$host:$port$path".toHttpUrlOrNull()
                ?: return Triple(null, null, false)
            val call = client.newCall(Request.Builder().url(url).get().build())
            coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion {
                if (it is CancellationException) call.cancel()
            }
            val response = try {
                call.execute()
            } catch (t: CancellationException) {
                throw t
            } catch (t: Exception) {
                return Triple(null, null, false)
            }
            return response.use { resp ->
                Triple(resp.code, resp.body?.string().orEmpty(), resp.headers("Set-Cookie").isNotEmpty())
            }
        }

        val hardware = get("/vb.htm?gethwinfo")
        val hardwareOk = hardware.first == 200 &&
            hardware.second?.startsWith("OK=", ignoreCase = true) == true &&
            hardware.third
        if (!hardwareOk) {
            return@withContext HttpProbeResult(
                httpStatus = hardware.first,
                gethwinfoBody = hardware.second,
                setCookiePresent = hardware.third,
            )
        }

        val firmwareResponse = get("/vb.htm?paratest=softwareversion")
        val firmwareBody = firmwareResponse.second?.takeIf { firmwareResponse.first == 200 }
        HttpProbeResult(
            httpStatus = hardware.first,
            gethwinfoBody = hardware.second,
            gethwinfoOk = true,
            setCookiePresent = hardware.third,
            firmwareBody = firmwareBody,
            firmware = firmwareBody?.let { parseDiscoveryFirmware(it) },
        )
    }
}
