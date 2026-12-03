package com.lpr.fieldconfig.data.discovery

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * LAN camera search with evidence-first semantics.
 *
 * The confirmed path is the verified hardware-info fingerprint over HTTP. The UDP path is a
 * passive listener on the two multicast addresses found by disassembly; it never sends a probe
 * payload and every datagram-derived IP is verified over HTTP before it can be confirmed.
 */
class LanDiscoveryService(
    private val context: Context,
    private val resolver: LocalNetworkResolver = AndroidLocalNetworkResolver(context),
    private val httpProbe: HttpDiscoveryProbe = OkHttpDiscoveryProbe(),
    private val multicast: MulticastHintSource = AndroidMulticastHintSource(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val eventDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    suspend fun discover(
        config: DiscoveryConfig = DiscoveryConfig(),
        onEvent: suspend (DiscoveryEvent) -> Unit = {},
    ): DiscoverySummary = withContext(ioDispatcher) {
        val startedAt = SystemClock.elapsedRealtime()
        val warnings = ConcurrentLinkedQueue<String>()
        val cameras = ConcurrentHashMap<String, DiscoveredCamera>()
        val hints = ConcurrentHashMap<String, MulticastHint>()
        val scanned = AtomicInteger(0)

        suspend fun emit(event: DiscoveryEvent) {
            withContext(eventDispatcher) { onEvent(event) }
        }

        emit(DiscoveryEvent.Started)

        val network = try {
            resolver.current()
        } catch (t: Exception) {
            warnings += "读取当前网络信息失败：${t.message.orEmpty()}"
            null
        }
        if (network == null) {
            warnings += "未检测到 Wi-Fi/以太网局域网，仅尝试种子地址"
        }
        val targets = discoveryTargets(network, config.seedHosts)
        val probePorts = config.httpProbePorts.distinct().filter { it in 1..65535 }
        val total = targets.size * probePorts.size.coerceAtLeast(1)
        if (total == 0) warnings += "没有可扫描的局域网地址"

        val finished = withTimeoutOrNull(config.totalTimeoutMs) {
            coroutineScope {
                val listener = async {
                    try {
                        multicast.collect(config) { hint ->
                            ensureActive()
                            hints[hint.sourceIPv4.orEmpty()] = hint
                            val now = System.currentTimeMillis()
                            val inferred = DiscoveredCamera(
                                key = cameraKey(hint.sourceIPv4.orEmpty(), hint.port),
                                host = hint.sourceIPv4.orEmpty(),
                                port = hint.port,
                                confidence = DiscoveryConfidence.INFERRED,
                                evidences = listOf(
                                    DiscoveryEvidence.Multicast(
                                        group = hint.group,
                                        port = hint.port,
                                        sourceIPv4 = hint.sourceIPv4,
                                        payloadHex = hint.payloadHex,
                                        payloadUtf8 = hint.payloadUtf8,
                                        name = hint.name,
                                        serial = hint.serial,
                                        atMillis = now,
                                    ),
                                ),
                                name = hint.name,
                                serial = hint.serial,
                                firstSeenAtMillis = now,
                            )
                            val merged = merge(cameras, inferred)
                            emit(DiscoveryEvent.CandidateUpdated(merged))
                        }
                    } catch (t: CancellationException) {
                        throw t
                    } catch (t: Exception) {
                        warnings += "组播监听不可用：${t.message.orEmpty()}"
                    }
                }

                val scanner = async {
                    val jobs = buildList {
                        targets.forEach { host ->
                            probePorts.forEach { port ->
                                add(host to port)
                            }
                        }
                    }.let { pairs ->
                        Channel<Pair<String, Int>>(Channel.UNLIMITED).apply {
                            pairs.forEach { trySend(it) }
                            close()
                        }
                    }
                    val workers = (1..config.httpConcurrency.coerceAtLeast(1)).map {
                        async {
                            for ((host, port) in jobs) {
                                ensureActive()
                                val now = System.currentTimeMillis()
                                val result = try {
                                    httpProbe.probe(host, port, config)
                                } catch (t: CancellationException) {
                                    throw t
                                } catch (t: Exception) {
                                    HttpProbeResult(error = t.message)
                                }
                                val count = scanned.incrementAndGet()
                                emit(DiscoveryEvent.Progress(count, total, cameras.size))
                                if (result.gethwinfoOk) {
                                    val identity = parseHardwareInfo(result.gethwinfoBody)
                                    val evidences = buildList {
                                        if (result.httpStatus != null) {
                                            add(
                                                DiscoveryEvidence.HardwareInfoOk(
                                                    httpStatus = result.httpStatus,
                                                    body = result.gethwinfoBody.orEmpty(),
                                                    setCookiePresent = result.setCookiePresent,
                                                    atMillis = now,
                                                ),
                                            )
                                        }
                                        if (result.firmware != null) {
                                            add(DiscoveryEvidence.Firmware(result.firmware, result.firmwareBody.orEmpty(), now))
                                        }
                                    }
                                    val confirmed = DiscoveredCamera(
                                        key = cameraKey(host, port),
                                        host = host,
                                        port = port,
                                        confidence = DiscoveryConfidence.CONFIRMED,
                                        evidences = evidences,
                                        firmware = identity?.firmware ?: result.firmware,
                                        name = identity?.deviceName,
                                        serial = identity?.serialNumber,
                                        firstSeenAtMillis = now,
                                    )
                                    val merged = merge(cameras, confirmed)
                                    emit(DiscoveryEvent.CandidateUpdated(merged))
                                }
                            }
                        }
                    }
                    workers.awaitAll()
                }

                awaitAll(listener, scanner)

                // A multicast datagram is only a hint. Verify its source through the same
                // fingerprint gate before allowing it to appear as a confirmed camera.
                val hintTargets = hints.values
                    .mapNotNull { it.sourceIPv4 }
                    .distinct()
                    .filter { isScannableIpv4(it) }
                coroutineScope {
                    hintTargets.map { host ->
                        async {
                            ensureActive()
                            val hint = hints.values.firstOrNull { it.sourceIPv4 == host } ?: return@async
                            val now = System.currentTimeMillis()
                            val result = try {
                                httpProbe.probe(host, hint.port, config)
                            } catch (t: CancellationException) {
                                throw t
                            } catch (t: Exception) {
                                HttpProbeResult(error = t.message)
                            }
                            if (result.gethwinfoOk) {
                                val identity = parseHardwareInfo(result.gethwinfoBody)
                                val confirmed = DiscoveredCamera(
                                    key = cameraKey(host, hint.port),
                                    host = host,
                                    port = hint.port,
                                    confidence = DiscoveryConfidence.CONFIRMED,
                                    evidences = listOfNotNull(
                                        DiscoveryEvidence.HardwareInfoOk(
                                            httpStatus = result.httpStatus ?: 200,
                                            body = result.gethwinfoBody.orEmpty(),
                                            setCookiePresent = result.setCookiePresent,
                                            atMillis = now,
                                        ),
                                        result.firmware?.let { DiscoveryEvidence.Firmware(it, result.firmwareBody.orEmpty(), now) },
                                    ),
                                    firmware = identity?.firmware ?: result.firmware,
                                    name = identity?.deviceName ?: hint.name,
                                    serial = identity?.serialNumber ?: hint.serial,
                                    firstSeenAtMillis = now,
                                )
                                val merged = merge(cameras, confirmed)
                                emit(DiscoveryEvent.CandidateUpdated(merged))
                            }
                        }
                    }.awaitAll()
                }
            }
            true
        }
        if (finished != true) warnings += "搜索超时，已返回当前结果"

        val all = cameras.values.sortedWith(compareBy<DiscoveredCamera> { it.host }.thenBy { it.port })
        val summary = DiscoverySummary(
            subnet = network,
            targetsProbed = scanned.get(),
            confirmed = all.filter { it.confidence == DiscoveryConfidence.CONFIRMED },
            hints = all.filter { it.confidence == DiscoveryConfidence.INFERRED },
            warnings = warnings.toList(),
            elapsedMillis = SystemClock.elapsedRealtime() - startedAt,
        )
        emit(DiscoveryEvent.Finished(summary))
        summary
    }

    private fun merge(
        store: ConcurrentHashMap<String, DiscoveredCamera>,
        incoming: DiscoveredCamera,
    ): DiscoveredCamera = store.compute(incoming.key) { _, existing ->
        if (existing == null) {
            incoming
        } else {
            existing.copy(
                confidence = if (existing.confidence == DiscoveryConfidence.CONFIRMED ||
                    incoming.confidence == DiscoveryConfidence.CONFIRMED
                ) DiscoveryConfidence.CONFIRMED else DiscoveryConfidence.INFERRED,
                evidences = (existing.evidences + incoming.evidences).distinct(),
                firmware = incoming.firmware ?: existing.firmware,
                name = incoming.name ?: existing.name,
                serial = incoming.serial ?: existing.serial,
                firstSeenAtMillis = minOf(existing.firstSeenAtMillis, incoming.firstSeenAtMillis),
                lastSeenAtMillis = maxOf(existing.lastSeenAtMillis, incoming.lastSeenAtMillis),
            )
        }
    }!!
}
