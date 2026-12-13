package id.vamos.agent.network

import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Zero-cost per-account loopback proxy (P1).
 *
 * Each account lane gets its own HTTP forward-proxy forwarder bound to
 * 127.0.0.1 only: A=18081, B=18082, C=18083, D=18084. The account's
 * WebView process points ProxyController at its lane's loopback port, so
 * accounts never share a proxy rule or a forwarder.
 *
 * Honest routes, kept separate:
 * - DIRECT: no forwarder, WebView connects directly.
 * - LOCAL_PROXY: forwarder dials the target itself. Zero cost, but the
 *   exit IP is still this device's IP — loopback is NOT a VPN and does
 *   not change region or hide the connection from the network.
 * - UPSTREAM_PROXY: forwarder chains to the owner's own approved
 *   upstream proxy (HTTP CONNECT or SOCKS5). No public/random proxy is
 *   bundled or fetched; without an owner-approved endpoint this route
 *   fails closed.
 * - TUNNEL: no approved tunnel endpoint yet; fails closed.
 *
 * Pure java.net so the forwarder is JVM-testable with real sockets.
 */

enum class AccountRoute { DIRECT, LOCAL_PROXY, UPSTREAM_PROXY, TUNNEL }

object AccountLanes {
    const val LANE_COUNT = 4
    private val PORTS = intArrayOf(18081, 18082, 18083, 18084)
    private val LETTERS = charArrayOf('A', 'B', 'C', 'D')

    fun portForLane(lane: Int): Int {
        require(lane in 0 until LANE_COUNT) { "lane tidak dikenal: $lane" }
        return PORTS[lane]
    }

    fun letterForLane(lane: Int): Char {
        require(lane in 0 until LANE_COUNT) { "lane tidak dikenal: $lane" }
        return LETTERS[lane]
    }

    /** Lane from the account's position in the owner's list (0..3). */
    fun laneForIndex(index: Int): Int = Math.floorMod(index, LANE_COUNT)
}

fun AccountNetworkMode.toRoute(): AccountRoute = when (this) {
    AccountNetworkMode.NORMAL -> AccountRoute.DIRECT
    AccountNetworkMode.LOCAL_PROXY -> AccountRoute.LOCAL_PROXY
    AccountNetworkMode.PROXY -> AccountRoute.UPSTREAM_PROXY
    AccountNetworkMode.TUNNEL -> AccountRoute.TUNNEL
}

fun AccountRoute.toMode(): AccountNetworkMode = when (this) {
    AccountRoute.DIRECT -> AccountNetworkMode.NORMAL
    AccountRoute.LOCAL_PROXY -> AccountNetworkMode.LOCAL_PROXY
    AccountRoute.UPSTREAM_PROXY -> AccountNetworkMode.PROXY
    AccountRoute.TUNNEL -> AccountNetworkMode.TUNNEL
}

/**
 * One account's loopback forwarder. [upstream] null = LOCAL_PROXY (dial
 * target directly); non-null = UPSTREAM_PROXY chain to that approved
 * endpoint only. Password, if any, lives in memory in [upstream] and is
 * used solely for upstream authentication; it is never logged.
 */
class LoopbackProxyServer(
    val accountId: String,
    val lane: Int,
    private val upstream: ProxyConfig?,
    private val onFailure: (String) -> Unit = {},
) {
    val port: Int = AccountLanes.portForLane(lane)
    val route: AccountRoute =
        if (upstream == null) AccountRoute.LOCAL_PROXY else AccountRoute.UPSTREAM_PROXY

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "vamos-loopback-$lane").apply { isDaemon = true }
    }

    val isRunning: Boolean get() = running.get()

    /** Bind 127.0.0.1:[port] and start accepting. Throws if bind fails. */
    @Synchronized
    fun start() {
        if (running.get()) return
        val socket = ServerSocket()
        socket.reuseAddress = true
        // Loopback only: never reachable from the local network.
        socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
        serverSocket = socket
        running.set(true)
        pool.execute { acceptLoop(socket) }
    }

    @Synchronized
    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (running.get()) {
                    running.set(false)
                    onFailure("proxy lokal akun berhenti: ${e.message}")
                }
                return
            }
            clients.add(client)
            pool.execute {
                try {
                    handle(client)
                } catch (e: Exception) {
                    runCatching {
                        client.getOutputStream().write(
                            "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n"
                                .toByteArray(Charsets.US_ASCII)
                        )
                        client.getOutputStream().flush()
                    }
                } finally {
                    clients.remove(client)
                    runCatching { client.close() }
                }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = HEADER_TIMEOUT_MS
        val input = BufferedInputStream(client.getInputStream())
        val header = readHeader(input) ?: return
        val lines = header.split("\r\n")
        val requestLine = lines.firstOrNull() ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 3) return
        val method = parts[0].uppercase()
        val target = parts[1]

        if (method == "CONNECT") {
            val (host, targetPort) = parseHostPort(target, 443) ?: return
            val remote = dial(host, targetPort)
            clients.add(remote)
            try {
                client.getOutputStream().write(
                    "HTTP/1.1 200 Connection Established\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                client.getOutputStream().flush()
                client.soTimeout = 0
                relay(input, client.getOutputStream(), remote)
            } finally {
                clients.remove(remote)
                runCatching { remote.close() }
            }
            return
        }

        // Plain HTTP forward-proxy request with absolute URI.
        val uri = runCatching { URI(target) }.getOrNull() ?: return
        val host = uri.host ?: return
        val targetPort = if (uri.port > 0) uri.port else 80
        val remote = dial(host, targetPort)
        clients.add(remote)
        try {
            val path = buildString {
                append(uri.rawPath.ifEmpty { "/" })
                if (!uri.rawQuery.isNullOrEmpty()) append("?").append(uri.rawQuery)
            }
            val out = remote.getOutputStream()
            out.write("$method $path ${parts[2]}\r\n".toByteArray(Charsets.US_ASCII))
            lines.drop(1).forEach { line ->
                val name = line.substringBefore(':').trim().lowercase()
                if (line.isNotBlank() &&
                    name != "proxy-connection" && name != "proxy-authorization"
                ) {
                    out.write("$line\r\n".toByteArray(Charsets.US_ASCII))
                }
            }
            out.write("\r\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            client.soTimeout = 0
            relay(input, client.getOutputStream(), remote)
        } finally {
            clients.remove(remote)
            runCatching { remote.close() }
        }
    }

    /** Dial [host]:[targetPort] directly or via the approved upstream. */
    private fun dial(host: String, targetPort: Int): Socket {
        val up = upstream ?: return Socket().apply {
            connect(InetSocketAddress(host, targetPort), CONNECT_TIMEOUT_MS)
        }
        return when (up.type) {
            ProxyType.HTTP -> dialViaHttpUpstream(up, host, targetPort)
            ProxyType.SOCKS -> dialViaSocks5Upstream(up, host, targetPort)
            // TLS-to-proxy is not implemented; fail honestly, never pretend.
            ProxyType.HTTPS -> throw IOException(
                "upstream proxy HTTPS (TLS ke proxy) belum didukung forwarder lokal"
            )
        }
    }

    private fun dialViaHttpUpstream(
        up: ProxyConfig,
        host: String,
        targetPort: Int,
    ): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress(up.host, up.port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = HEADER_TIMEOUT_MS
        val out = socket.getOutputStream()
        val authority = authority(host, targetPort)
        val request = buildString {
            append("CONNECT $authority HTTP/1.1\r\n")
            append("Host: $authority\r\n")
            if (up.username.isNotBlank()) {
                val credentials = Base64.getEncoder().encodeToString(
                    "${up.username}:${up.password ?: ""}".toByteArray(Charsets.UTF_8)
                )
                append("Proxy-Authorization: Basic $credentials\r\n")
            }
            append("\r\n")
        }
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()
        val response = readHeader(BufferedInputStream(socket.getInputStream()))
            ?: throw IOException("upstream proxy tidak menjawab CONNECT")
        val status = response.lineSequence().firstOrNull()
            ?.split(" ")?.getOrNull(1)?.toIntOrNull()
        if (status != 200) {
            runCatching { socket.close() }
            throw IOException("upstream proxy menolak CONNECT (status $status)")
        }
        socket.soTimeout = 0
        return socket
    }

    private fun dialViaSocks5Upstream(
        up: ProxyConfig,
        host: String,
        targetPort: Int,
    ): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress(up.host, up.port), CONNECT_TIMEOUT_MS)
        socket.soTimeout = HEADER_TIMEOUT_MS
        val out = socket.getOutputStream()
        val input = socket.getInputStream()
        val useAuth = up.username.isNotBlank()
        out.write(
            if (useAuth) byteArrayOf(0x05, 0x02, 0x00, 0x02)
            else byteArrayOf(0x05, 0x01, 0x00)
        )
        out.flush()
        val greeting = readFully(input, 2)
        if (greeting[0] != 0x05.toByte()) throw IOException("upstream bukan SOCKS5")
        when (greeting[1].toInt()) {
            0x00 -> Unit
            0x02 -> {
                val user = up.username.toByteArray(Charsets.UTF_8)
                val pass = (up.password ?: "").toByteArray(Charsets.UTF_8)
                out.write(byteArrayOf(0x01, user.size.toByte()))
                out.write(user)
                out.write(byteArrayOf(pass.size.toByte()))
                out.write(pass)
                out.flush()
                val auth = readFully(input, 2)
                if (auth[1] != 0x00.toByte()) {
                    throw IOException("autentikasi upstream SOCKS5 ditolak")
                }
            }
            else -> throw IOException("upstream SOCKS5 menolak metode autentikasi")
        }
        val hostBytes = host.toByteArray(Charsets.UTF_8)
        out.write(byteArrayOf(0x05, 0x01, 0x00, 0x03, hostBytes.size.toByte()))
        out.write(hostBytes)
        out.write(byteArrayOf((targetPort shr 8).toByte(), targetPort.toByte()))
        out.flush()
        val reply = readFully(input, 4)
        if (reply[1] != 0x00.toByte()) {
            throw IOException("upstream SOCKS5 gagal connect (kode ${reply[1].toInt()})")
        }
        // Skip bound address + port.
        val skip = when (reply[3].toInt()) {
            0x01 -> 4 + 2
            0x03 -> (input.read().also {
                if (it < 0) throw IOException("balasan SOCKS5 terpotong")
            }) + 2
            0x04 -> 16 + 2
            else -> throw IOException("balasan SOCKS5 tidak dikenal")
        }
        readFully(input, skip)
        socket.soTimeout = 0
        return socket
    }

    private fun relay(clientIn: InputStream, clientOut: OutputStream, remote: Socket) {
        val remoteIn = remote.getInputStream()
        val remoteOut = remote.getOutputStream()
        val up = Thread {
            runCatching { copy(clientIn, remoteOut) }
            runCatching { remote.shutdownOutput() }
        }.apply { isDaemon = true; start() }
        runCatching { copy(remoteIn, clientOut) }
        runCatching { remote.close() }
        up.join(RELAY_JOIN_MS)
    }

    private fun copy(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = from.read(buffer)
            if (read < 0) break
            to.write(buffer, 0, read)
            to.flush()
        }
    }

    private fun readHeader(input: InputStream): String? {
        val bytes = ArrayList<Byte>(1024)
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (bytes.size < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) return if (bytes.isEmpty()) null else String(
                bytes.toByteArray(), Charsets.US_ASCII
            )
            bytes.add(b.toByte())
            matched = if (b.toByte() == terminator[matched]) matched + 1 else {
                if (b.toByte() == terminator[0]) 1 else 0
            }
            if (matched == terminator.size) {
                return String(bytes.toByteArray(), Charsets.US_ASCII)
            }
        }
        throw IOException("header proxy terlalu besar")
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) throw IOException("koneksi upstream terpotong")
            offset += read
        }
        return buffer
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int>? {
        val trimmed = authority.trim()
        if (trimmed.startsWith("[")) {
            val end = trimmed.indexOf(']')
            if (end < 0) return null
            val host = trimmed.substring(1, end)
            val port = trimmed.substring(end + 1).removePrefix(":")
                .toIntOrNull() ?: defaultPort
            return host to port
        }
        val host = trimmed.substringBeforeLast(':')
        val port = trimmed.substringAfterLast(':', "").toIntOrNull() ?: defaultPort
        if (host.isBlank() || port !in 1..65535) return null
        return host to port
    }

    private fun authority(host: String, port: Int): String =
        if (host.contains(':')) "[$host]:$port" else "$host:$port"

    private fun ArrayList<Byte>.toByteArray(): ByteArray {
        val out = ByteArray(size)
        forEachIndexed { index, byte -> out[index] = byte }
        return out
    }

    private companion object {
        const val MAX_HEADER_BYTES = 64 * 1024
        const val HEADER_TIMEOUT_MS = 15_000
        const val CONNECT_TIMEOUT_MS = 15_000
        const val RELAY_JOIN_MS = 2_000L
    }
}

/**
 * Process-wide registry of running forwarders. The supervisor foreground
 * service and the browser activity share one process per slot, so both
 * see the same registry; other slots/accounts are separate processes and
 * cannot be touched from here.
 */
object LoopbackProxyRegistry {
    private val servers = ConcurrentHashMap<String, LoopbackProxyServer>()

    fun serverFor(accountId: String): LoopbackProxyServer? = servers[accountId]

    fun activeAccountIds(): Set<String> =
        servers.filterValues { it.isRunning }.keys.toSet()

    /**
     * Ensure this account's forwarder is listening on its lane port.
     * Replaces a previous forwarder for the same account when the route
     * changed. Throws on bind failure (e.g. lane port already taken by
     * another account) — caller must fail closed, never fall back direct.
     */
    @Synchronized
    fun ensureStarted(
        accountId: String,
        lane: Int,
        upstream: ProxyConfig?,
        onFailure: (String) -> Unit = {},
    ): LoopbackProxyServer {
        val existing = servers[accountId]
        if (existing != null && existing.isRunning && existing.lane == lane &&
            existing.route == if (upstream == null) {
                AccountRoute.LOCAL_PROXY
            } else {
                AccountRoute.UPSTREAM_PROXY
            }
        ) {
            return existing
        }
        existing?.stop()
        val server = LoopbackProxyServer(accountId, lane, upstream, onFailure)
        server.start()
        servers[accountId] = server
        return server
    }

    /** Stop only this account's forwarder. Other accounts keep running. */
    @Synchronized
    fun stop(accountId: String) {
        servers.remove(accountId)?.stop()
    }
}
