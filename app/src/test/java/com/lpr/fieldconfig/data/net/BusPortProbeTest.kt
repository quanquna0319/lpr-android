package com.lpr.fieldconfig.data.net

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * BusPortProbe 的端口判定测试。
 *
 * 全部使用本机 loopback 的真实 ServerSocket，模拟三类对端：
 * 真的 VZ 私有 BUS、有服务但不是 BUS、以及不说话的服务。
 */
class BusPortProbeTest {

    @Test(timeout = 5_000)
    fun confirmsPortThatAnswersWithBusFrame() = runBlocking {
        val reply = """{"cmd":"start_login","id":"999999","response":"ok","state_code":200}"""
        val server = busServer { socket ->
            consumeFrames(socket)
            writeBusFrame(socket, reply)
        }
        try {
            val report = BusPortProbe(connectTimeoutMs = 500, readTimeoutMs = 800)
                .probe("127.0.0.1", listOf(server.localPort))
            assertEquals(1, report.probedCount)
            assertEquals(BusPortStatus.CONFIRMED, report.outcomes.single().status)
            assertEquals(server.localPort, report.confirmedPort)
            assertTrue(report.outcomes.single().detail.contains("state_code"))
            assertTrue(report.describe().contains(server.localPort.toString()))
        } finally {
            server.close()
        }
    }

    @Test(timeout = 5_000)
    fun rejectsServiceThatIsNotBus() = runBlocking {
        val server = busServer { socket ->
            socket.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
            socket.getOutputStream().flush()
        }
        try {
            val report = BusPortProbe(connectTimeoutMs = 500, readTimeoutMs = 800)
                .probe("127.0.0.1", listOf(server.localPort))
            assertEquals(BusPortStatus.FOREIGN_SERVICE, report.outcomes.single().status)
            assertNull(report.confirmedPort)
            assertTrue(report.describe().contains("有服务监听但不是 BUS"))
        } finally {
            server.close()
        }
    }

    @Test(timeout = 5_000)
    fun rejectsBusHeaderWithNonJsonPayload() = runBlocking {
        val server = busServer { socket ->
            consumeFrames(socket)
            val payload = "not-json".toByteArray()
            socket.getOutputStream().write(
                byteArrayOf(0x56, 0x5A, 0x00, 0x00) +
                    byteArrayOf(0, 0, 0, payload.size.toByte()) + payload,
            )
            socket.getOutputStream().flush()
        }
        try {
            val report = BusPortProbe(connectTimeoutMs = 500, readTimeoutMs = 800)
                .probe("127.0.0.1", listOf(server.localPort))
            assertEquals(BusPortStatus.FOREIGN_SERVICE, report.outcomes.single().status)
            assertNull(report.confirmedPort)
        } finally {
            server.close()
        }
    }

    @Test(timeout = 5_000)
    fun reportsConnectionRefusedOnClosedPort() = runBlocking {
        val closed = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = closed.localPort
        closed.close()
        val report = BusPortProbe(connectTimeoutMs = 400, readTimeoutMs = 400)
            .probe("127.0.0.1", listOf(port))
        assertEquals(BusPortStatus.CONNECTION_REFUSED, report.outcomes.single().status)
        assertNull(report.confirmedPort)
        assertTrue(report.describe().contains("拒绝连接"))
    }

    @Test(timeout = 5_000)
    fun reportsTimeoutWhenServiceStaysSilent() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val chatter = thread(isDaemon = true) {
            runCatching { server.accept().use { Thread.sleep(3_000) } }
        }
        try {
            val report = BusPortProbe(connectTimeoutMs = 500, readTimeoutMs = 200)
                .probe("127.0.0.1", listOf(server.localPort))
            assertEquals(BusPortStatus.TIMEOUT, report.outcomes.single().status)
            assertNull(report.confirmedPort)
        } finally {
            server.close()
            chatter.interrupt()
        }
    }

    @Test(timeout = 5_000)
    fun emptyHostIsRejectedWithoutTouchingNetwork() = runBlocking {
        val report = BusPortProbe().probe("   ", listOf(8131))
        assertEquals(BusPortStatus.ERROR, report.outcomes.single().status)
        assertTrue(report.outcomes.single().detail.contains("请先填写设备 IP 地址"))
        assertNull(report.confirmedPort)
    }

    @Test
    fun candidatePortsPutsPreferredPortFirstAndDeduplicates() {
        val probe = BusPortProbe()
        val first = probe.candidatePorts(9000)
        assertEquals(9000, first.first())
        assertEquals(first.size, first.distinct().size)
        assertTrue(first.contains(8131))
        assertEquals(BusPortProbe.DEFAULT_CANDIDATE_PORTS, probe.candidatePorts(null))
        assertEquals(8131, probe.candidatePorts(8131).first())
        // 非法端口不进入候选表，避免把 placeholders 送去连。
        assertEquals(BusPortProbe.DEFAULT_CANDIDATE_PORTS, probe.candidatePorts(0))
        assertEquals(BusPortProbe.DEFAULT_CANDIDATE_PORTS, probe.candidatePorts(70000))
    }

    @Test
    fun invalidPortsAreFilteredOutOfProbe() = runBlocking {
        val report = BusPortProbe().probe("127.0.0.1", listOf(0, 70000))
        assertTrue(report.outcomes.isEmpty())
        assertEquals(0, report.probedCount)
    }

    private fun busServer(handler: (Socket) -> Unit): ServerSocket {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: return@thread
                runCatching { socket.use(handler) }
            }
        }
        return server
    }

    private fun consumeFrames(socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        val header = ByteArray(8)
        runCatching {
            input.readFully(header)
            val length = VzBusFrame.payloadLength(header)
            input.readFully(ByteArray(length))
        }
    }

    private fun writeBusFrame(socket: Socket, json: String) {
        val payload = json.toByteArray()
        val output = DataOutputStream(socket.getOutputStream())
        output.write(VzBusFrame.encode(payload))
        output.flush()
    }
}
