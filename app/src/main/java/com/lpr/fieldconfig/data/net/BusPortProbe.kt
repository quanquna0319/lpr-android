package com.lpr.fieldconfig.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 私有 BUS 端口探测的判定结果。
 *
 * 只有 [CONFIRMED] 代表对端真的回了 VZ 私有 BUS 帧：端口能连通、开着的端口有服务监听、
 * 甚至服务回了别的东西，都不算确认。判据与 `D:\dsh\re\camport.ps1` 的真机验证脚本一致。
 */
enum class BusPortStatus {
    /** 回帧以 56 5A 00 00 开头，且载荷是可解析的 JSON 对象。 */
    CONFIRMED,

    /** 端口有服务监听，但回的既不是 BUS 帧头也不是 BUS JSON 载荷。 */
    FOREIGN_SERVICE,

    /** 连接被拒绝：该端口没有服务监听。 */
    CONNECTION_REFUSED,

    /** 连接或回帧超时：可能被防火墙丢弃、被过滤，或对端接上后不说话。 */
    TIMEOUT,

    /** 主机不可达或地址无法解析。 */
    UNREACHABLE,

    /** 其他 I/O 故障。 */
    ERROR,
}

/** 单个端口的探测结论。[detail] 是可以直接显示的排障说明。 */
data class BusPortProbeOutcome(
    val port: Int,
    val status: BusPortStatus,
    val detail: String,
) {
    val confirmed: Boolean get() = status == BusPortStatus.CONFIRMED
}

/** 一次完整探测的结论集合。 */
data class BusPortProbeReport(
    val host: String,
    val outcomes: List<BusPortProbeOutcome>,
) {
    /** 所有命中 BUS 的端口（同一台相机正常情况下只有一个）。 */
    val confirmedPorts: List<Int> = outcomes.filter { it.confirmed }.map { it.port }

    /** 命中端口；没有命中时为 null。 */
    val confirmedPort: Int? = confirmedPorts.firstOrNull()

    val probedCount: Int get() = outcomes.size

    /**
     * 面向现场的一句话结论：先说有没有命中，再说失败时最关键的下一步。
     * 未命中时把「有服务监听但不是 BUS」的端口单独点名，这是最常见的错配现场。
     */
    fun describe(): String {
        confirmedPort?.let { port ->
            return if (confirmedPorts.size == 1) {
                "已确认 $port 端口运行 VZ 私有 BUS。"
            } else {
                "已确认 " + confirmedPorts.joinToString("、") + " 端口运行 VZ 私有 BUS，请填写 " + port + "。"
            }
        }
        val foreign = outcomes.filter { it.status == BusPortStatus.FOREIGN_SERVICE }
        val timedOut = outcomes.filter { it.status == BusPortStatus.TIMEOUT }
        val unreachable = outcomes.filter { it.status == BusPortStatus.UNREACHABLE }
        val refused = outcomes.filter { it.status == BusPortStatus.CONNECTION_REFUSED }
        val head = "已探测 " + probedCount + " 个候选端口，未发现 VZ 私有 BUS。"
        return when {
            foreign.isNotEmpty() -> head + "以下端口有服务监听但不是 BUS：" +
                foreign.joinToString("、") { it.port.toString() } + "。若相机版本较新，请用网页端或官方工具核对端口。"

            refused.size == probedCount ->
                head + "所有候选端口都拒绝连接：请确认相机在线，且手机与相机在同一网段（模拟器需桥接网络，NAT 下无法直连相机）。"

            unreachable.isNotEmpty() -> head + "设备地址不可达：" + unreachable.first().detail

            timedOut.size == probedCount ->
                head + "所有候选端口都连接超时：可能被相机防火墙丢弃，或中间有隔离；请先在网页端确认设备可访问。"

            else -> head + "拒绝 " + refused.size + " 个、超时 " + timedOut.size + " 个。" +
                (timedOut.firstOrNull()?.let { "超时端口示例 " + it.port + "：" + it.detail } ?: "")
        }
    }
}

/**
 * 探测相机私有 BUS 端口。
 *
 * 只发一次 start_login 握手：真机（10.0.0.89 / VZ_C 9.1.3.2021111502）在未登录状态下也会
 * 立即回 state_code=200 的握手帧，因此无需先做 HTTP 登录即可判定端口是否正确。
 *
 * 探测过程绝不发送任何写入类命令。私有 BUS 的 delete_white_list 在 plate 为空时会清空
 * 整张白名单（现场事故记录），所以这里只允许 start_login。
 */
class BusPortProbe(
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
) {
    init {
        require(connectTimeoutMs > 0 && readTimeoutMs > 0) { "BUS 探测超时必须为正数" }
        require(concurrency > 0) { "BUS 探测并发度必须为正数" }
    }

    /**
     * 并发探测 [ports]。传入的端口按顺序去重，结果保持同一顺序，便于对照候选表。
     * 任一端口的失败都只记录在对应结论里，不会中断整体探测。
     */
    suspend fun probe(
        host: String,
        ports: List<Int> = DEFAULT_CANDIDATE_PORTS,
    ): BusPortProbeReport = withContext(Dispatchers.IO) {
        val target = host.trim()
        val candidates = ports.filter { it in 1..65535 }.distinct()
        if (target.isEmpty()) {
            return@withContext BusPortProbeReport(
                host = target,
                outcomes = candidates.map {
                    BusPortProbeOutcome(it, BusPortStatus.ERROR, "请先填写设备 IP 地址")
                },
            )
        }
        if (candidates.isEmpty()) {
            return@withContext BusPortProbeReport(host = target, outcomes = emptyList())
        }
        val gate = Semaphore(concurrency)
        val outcomes = coroutineScope {
            candidates.map { port ->
                async { gate.withPermit { probePort(target, port) } }
            }.awaitAll()
        }
        BusPortProbeReport(host = target, outcomes = outcomes)
    }

    /** 把当前填写的端口排到候选表最前面，用户手填过的值优先被验证。 */
    fun candidatePorts(preferredPort: Int?): List<Int> {
        val head = preferredPort?.takeIf { it in 1..65535 }?.let { listOf(it) } ?: emptyList()
        return (head + DEFAULT_CANDIDATE_PORTS).distinct()
    }

    private fun probePort(host: String, port: Int): BusPortProbeOutcome {
        val socket = Socket()
        return socket.use { channel ->
            try {
                channel.connect(InetSocketAddress(host, port), connectTimeoutMs)
            } catch (error: Exception) {
                return@use transportFailure(port, error, connecting = true)
            }
            // 连上之后对端可能一直不说话，读超时必须独立于连接超时。
            channel.soTimeout = readTimeoutMs
            try {
                val output = DataOutputStream(channel.getOutputStream())
                output.write(VzBusFrame.encode(START_LOGIN_PAYLOAD))
                output.flush()
                readVerdict(DataInputStream(BufferedInputStream(channel.getInputStream())), port)
            } catch (error: Exception) {
                transportFailure(port, error, connecting = false)
            }
        }
    }

    private fun readVerdict(input: DataInputStream, port: Int): BusPortProbeOutcome {
        repeat(MAX_FRAMES) { index ->
            val header = ByteArray(VzBusFrame.HEADER_SIZE)
            try {
                input.readFully(header)
            } catch (eof: EOFException) {
                return BusPortProbeOutcome(
                    port,
                    BusPortStatus.FOREIGN_SERVICE,
                    "端口有服务监听，但没有返回 VZ BUS 帧（对端在回帧前关闭了连接）",
                )
            }
            val length = try {
                VzBusFrame.payloadLength(header)
            } catch (error: ProtocolException) {
                return BusPortProbeOutcome(
                    port,
                    BusPortStatus.FOREIGN_SERVICE,
                    "端口有服务监听，但返回的不是 VZ BUS 帧（" + (error.message ?: "帧头魔数不符") + "）",
                )
            }
            val payload = ByteArray(length)
            try {
                input.readFully(payload)
            } catch (eof: EOFException) {
                return BusPortProbeOutcome(
                    port,
                    BusPortStatus.FOREIGN_SERVICE,
                    "端口有服务监听，但回帧在其声明长度处中断（不像 VZ BUS）",
                )
            }
            val text = payload.toString(Charsets.UTF_8)
            val element = runCatching { JSON.parseToJsonElement(text) }.getOrNull()
            if (element is JsonObject) {
                return BusPortProbeOutcome(
                    port,
                    BusPortStatus.CONFIRMED,
                    "VZ 私有 BUS 已确认，握手回帧：" + summarize(text),
                )
            }
            if (index == MAX_FRAMES - 1) {
                return BusPortProbeOutcome(
                    port,
                    BusPortStatus.FOREIGN_SERVICE,
                    "返回了 BUS 帧头，但载荷不是 JSON 对象：" + summarize(text),
                )
            }
        }
        return BusPortProbeOutcome(port, BusPortStatus.FOREIGN_SERVICE, "没有读到可判定的 BUS 帧")
    }

    private fun transportFailure(port: Int, error: Exception, connecting: Boolean): BusPortProbeOutcome {
        val raw = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return when (error) {
            is ConnectException -> BusPortProbeOutcome(
                port,
                BusPortStatus.CONNECTION_REFUSED,
                "连接被拒绝：该端口没有服务监听",
            )

            is SocketTimeoutException -> BusPortProbeOutcome(
                port,
                BusPortStatus.TIMEOUT,
                if (connecting) "连接超时：端口被防火墙丢弃或被过滤" else "已连上，但 $readTimeoutMs 毫秒内没有回 BUS 帧",
            )

            is NoRouteToHostException -> BusPortProbeOutcome(
                port,
                BusPortStatus.UNREACHABLE,
                "主机不可达：请确认相机在线且与手机同网段",
            )

            is UnknownHostException -> BusPortProbeOutcome(
                port,
                BusPortStatus.UNREACHABLE,
                "设备地址无法解析：请填写 IPv4 地址",
            )

            else -> BusPortProbeOutcome(
                port,
                BusPortStatus.ERROR,
                (if (connecting) "连接" else "读取") + "失败：" + error.javaClass.simpleName + "（" + raw + "）",
            )
        }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 900
        const val DEFAULT_READ_TIMEOUT_MS = 1200
        const val DEFAULT_CONCURRENCY = 4
        private const val MAX_FRAMES = 3
        private const val SUMMARY_LIMIT = 160

        /**
         * 候选端口表。8131 是本仓库真机确认的 VZ 私有 BUS 端口（固件里没有配置项，编译期常量）；
         * 其余是 VZ 系列、RTSP、ONVIF 与常见设备服务端口，用于覆盖同族机型的未知端口。
         */
        val DEFAULT_CANDIDATE_PORTS: List<Int> = listOf(
            8131, 8000, 8001, 8080, 8081, 9000, 9001, 5000, 5001,
            8560, 37777, 34567, 6036, 10000, 6000, 7000, 9080, 8557,
        )

        private val START_LOGIN_PAYLOAD: ByteArray =
            """{"cmd":"start_login","id":"999999"}""".toByteArray(Charsets.UTF_8)

        private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun summarize(text: String): String {
            val condensed = text.replace(Regex("\\s+"), " ").trim()
            return if (condensed.length <= SUMMARY_LIMIT) condensed else condensed.take(SUMMARY_LIMIT) + "…"
        }
    }
}
