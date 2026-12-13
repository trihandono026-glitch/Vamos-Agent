package id.vamos.agent.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * P1 zero-cost loopback proxy: real-socket JVM tests. Forwarder binds
 * 127.0.0.1 lane ports A-D (18081-18084), routes stay honest
 * (DIRECT/LOCAL_PROXY/UPSTREAM_PROXY/TUNNEL), stopping one account
 * never touches another.
 */
class LoopbackProxyTest {

    @Test
    fun lanePortsAreFixedPerAccount() {
        assertEquals(18081, AccountLanes.portForLane(0))
        assertEquals(18082, AccountLanes.portForLane(1))
        assertEquals(18083, AccountLanes.portForLane(2))
        assertEquals(18084, AccountLanes.portForLane(3))
        assertEquals('A', AccountLanes.letterForLane(0))
        assertEquals('D', AccountLanes.letterForLane(3))
    }

    @Test
    fun routesStaySeparateAndHonest() {
        assertEquals(AccountRoute.DIRECT, AccountNetworkMode.NORMAL.toRoute())
        assertEquals(
            AccountRoute.LOCAL_PROXY,
            AccountNetworkMode.LOCAL_PROXY.toRoute(),
        )
        assertEquals(
            AccountRoute.UPSTREAM_PROXY,
            AccountNetworkMode.PROXY.toRoute(),
        )
        assertEquals(AccountRoute.TUNNEL, AccountNetworkMode.TUNNEL.toRoute())
        // Local proxy needs no upstream config and never claims VPN.
        val control = AccountNetworkControl(
            accountId = "a1",
            hasProxyConfig = false,
            proxyOverrideSupported = true,
            lane = 0,
        )
        control.selectMode(AccountNetworkMode.LOCAL_PROXY)
        assertEquals(AccountNetworkState.ProxyApplying, control.state)
        control.onProxyApplied()
        assertTrue(control.mayLoadPage)
        assertTrue(control.statusLabel().contains("bukan VPN"))
        assertEquals(AccountRoute.LOCAL_PROXY, control.route)
    }

    @Test
    fun connectTunnelsThroughLoopbackForwarder() {
        val echo = echoServer()
        val proxy = LoopbackProxyServer("acc-a", lane = 0, upstream = null)
        proxy.start()
        try {
            Socket("127.0.0.1", 18081).use { socket ->
                val out = socket.getOutputStream()
                out.write(
                    ("CONNECT 127.0.0.1:${echo.localPort} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${echo.localPort}\r\n\r\n")
                            .toByteArray()
                )
                out.flush()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                assertTrue(reader.readLine().contains("200"))
                while (reader.readLine().isNotEmpty()) Unit
                out.write("ping-vamos\n".toByteArray())
                out.flush()
                assertEquals("ping-vamos", reader.readLine())
            }
        } finally {
            proxy.stop()
            echo.close()
        }
    }

    @Test
    fun plainHttpForwardedThroughLoopback() {
        val origin = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            origin.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val requestLine = reader.readLine()
                while (reader.readLine().isNotEmpty()) Unit
                assertTrue(requestLine.startsWith("GET /halo "))
                socket.getOutputStream().write(
                    "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray()
                )
            }
        }
        val proxy = LoopbackProxyServer("acc-b", lane = 1, upstream = null)
        proxy.start()
        try {
            Socket("127.0.0.1", 18082).use { socket ->
                socket.getOutputStream().write(
                    ("GET http://127.0.0.1:${origin.localPort}/halo HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${origin.localPort}\r\n\r\n")
                            .toByteArray()
                )
                val response = socket.getInputStream().readBytes()
                    .toString(Charsets.US_ASCII)
                assertTrue(response.contains("200 OK"))
                assertTrue(response.endsWith("ok"))
            }
        } finally {
            proxy.stop()
            origin.close()
        }
    }

    @Test
    fun upstreamChainUsesApprovedEndpointOnly() {
        // Fake approved upstream: accepts CONNECT, then echoes.
        val upstream = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val seen = StringBuilder()
        thread(isDaemon = true) {
            upstream.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                var line = reader.readLine()
                while (line.isNotEmpty()) {
                    seen.append(line).append('\n')
                    line = reader.readLine()
                }
                socket.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray()
                )
                socket.getOutputStream().flush()
                val payload = reader.readLine()
                socket.getOutputStream().write("via-upstream:$payload\n".toByteArray())
                socket.getOutputStream().flush()
                Thread.sleep(200)
            }
        }
        val config = ProxyConfig(
            accountId = "acc-c",
            type = ProxyType.HTTP,
            host = "127.0.0.1",
            port = upstream.localPort,
        )
        val proxy = LoopbackProxyServer("acc-c", lane = 2, upstream = config)
        assertEquals(AccountRoute.UPSTREAM_PROXY, proxy.route)
        proxy.start()
        try {
            Socket("127.0.0.1", 18083).use { socket ->
                val out = socket.getOutputStream()
                out.write(
                    "CONNECT contoh.id:443 HTTP/1.1\r\nHost: contoh.id:443\r\n\r\n"
                        .toByteArray()
                )
                out.flush()
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                assertTrue(reader.readLine().contains("200"))
                while (reader.readLine().isNotEmpty()) Unit
                out.write("halo\n".toByteArray())
                out.flush()
                assertEquals("via-upstream:halo", reader.readLine())
            }
            assertTrue(seen.contains("CONNECT contoh.id:443"))
        } finally {
            proxy.stop()
            upstream.close()
        }
    }

    @Test
    fun stoppingOneAccountLeavesOtherRunning() {
        val a = LoopbackProxyRegistry.ensureStarted("iso-a", lane = 0, upstream = null)
        val b = LoopbackProxyRegistry.ensureStarted("iso-b", lane = 1, upstream = null)
        try {
            assertTrue(a.isRunning)
            assertTrue(b.isRunning)
            LoopbackProxyRegistry.stop("iso-a")
            assertFalse(a.isRunning)
            assertTrue(b.isRunning)
            Socket("127.0.0.1", 18082).use { assertTrue(it.isConnected) }
        } finally {
            LoopbackProxyRegistry.stop("iso-a")
            LoopbackProxyRegistry.stop("iso-b")
        }
    }

    @Test
    fun settingsCodecV2KeepsLaneAndDecodesV1() {
        val settings = AccountNetworkSettings(
            accountId = "acc-1",
            mode = AccountNetworkMode.LOCAL_PROXY,
            networkOn = true,
            autoReconnect = true,
            emergencyDisconnected = false,
            updatedAtMillis = 42L,
            lane = 3,
        )
        val decoded = AccountNetworkSettingsCodec.decode(
            AccountNetworkSettingsCodec.encode(listOf(settings))
        )
        assertEquals(settings, decoded["acc-1"])

        val v1 = "vamos-account-network-v1\nacc-2\tPROXY\t1\t1\t0\t7"
        val fromV1 = AccountNetworkSettingsCodec.decode(v1)["acc-2"]
        assertEquals(AccountNetworkMode.PROXY, fromV1?.mode)
        assertEquals(-1, fromV1?.lane)
    }

    @Test
    fun mergeNewerSettingsWinEmergencyWinsTie() {
        val older = AccountNetworkSettings(
            "acc", AccountNetworkMode.NORMAL, updatedAtMillis = 1L, lane = 0,
        )
        val newer = AccountNetworkSettings(
            "acc", AccountNetworkMode.LOCAL_PROXY, updatedAtMillis = 2L, lane = 0,
        )
        assertEquals(newer, mergeAccountNetworkSettings(older, newer))
        assertEquals(newer, mergeAccountNetworkSettings(newer, older))
        val emergency = newer.copy(emergencyDisconnected = true)
        assertEquals(emergency, mergeAccountNetworkSettings(newer, emergency))
    }

    private fun echoServer(): ServerSocket {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    val reader = BufferedReader(
                        InputStreamReader(socket.getInputStream())
                    )
                    val line = reader.readLine()
                    socket.getOutputStream().write("$line\n".toByteArray())
                    socket.getOutputStream().flush()
                    Thread.sleep(200)
                }
            }
        }
        return server
    }
}
