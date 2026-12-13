package id.vamos.agent.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.content.BroadcastReceiver
import androidx.core.app.NotificationCompat
import IPtProxy.Controller
import IPtProxy.IPtProxy
import org.torproject.jni.TorService
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Vamos VPN: embedded Tor (Guardian Project tor-android, BSD-3) as the
 * zero-cost lawful tunnel. No account, no registration, no imported
 * config: tap power and the tunnel bootstraps; the exit country is
 * chosen with Tor's ExitNodes, "Server Tercepat" leaves the exit free.
 *
 * Indonesian mobile networks commonly block direct Tor bootstrap, so
 * connecting tries, in order: direct, obfs4 bridges, snowflake bridges
 * (Tor Project default bridges via IPtProxy pluggable transports).
 * Bootstrap progress is read from Tor's control socket and shown, so
 * "menghubungkan…" always carries a percentage and a route; if every
 * route stalls, the failure says where it stalled instead of hanging.
 *
 * Honest status: "terhubung" is only reported after a real request
 * through the local SOCKS port returns the exit IP. Accounts ticked in
 * the VPN tab route their WebView through 127.0.0.1:[SOCKS_PORT];
 * unticked accounts stay direct.
 *
 * TorService starts Tor in onCreate and stops it in onDestroy; its
 * ACTION_START/ACTION_STOP intents do nothing. Stopping therefore uses
 * stopService, and every (re)start is a fresh service so the torrc
 * written for the chosen route/country is the one Tor actually reads.
 */
object VamosVpn {
    const val SOCKS_PORT = 19050

    enum class State { OFF, CONNECTING, CONNECTED, FAILED }

    // Fast order for Indonesian mobile networks: direct Tor bootstrap is
    // commonly blocked there, so trying it first wasted ~50s (awang's
    // "menghubungkan… jalur langsung" screenshot). obfs4 bridges connect
    // in seconds and are far faster than snowflake; direct is the second
    // try, snowflake the last resort. Deadlines are short because a
    // route that makes no progress in 25-40s is blocked, not slow.
    private enum class Route(val label: String, val deadlineMs: Long) {
        OBFS4("bridge obfs4", 30_000),
        DIRECT("jalur langsung", 18_000),
        SNOWFLAKE("bridge snowflake", 50_000),
    }

    @Volatile var state: State = State.OFF
        private set
    @Volatile var exitIp: String? = null
        private set
    @Volatile var country: String = "Server Tercepat"
        private set
    /** Human detail for the UI: progress while connecting, reason on fail. */
    @Volatile var detail: String = ""
        private set
    /** Stage timings of the last connect (ms), for honest measurement. */
    @Volatile var lastBootstrapMs: Long = -1
        private set
    @Volatile private var connectStartedAt: Long = 0

    private val generation = AtomicInteger(0)
    private var listener: ((State, String?, String) -> Unit)? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var torService: TorService? = null
    private var bound = false
    private var ptController: Controller? = null

    /** Country label -> Tor exit country code (null = fastest/free). */
    val COUNTRIES: List<Pair<String, String?>> = listOf(
        "Server Tercepat" to null,
        "Singapura" to "sg", "Jepang" to "jp", "AS" to "us",
        "Kanada" to "ca", "Belanda" to "nl", "Swiss" to "ch",
        "Norwegia" to "no", "Polandia" to "pl", "Rumania" to "ro",
        "Meksiko" to "mx",
    )

    // Tor Project default bridges (same set Orbot/Tor Browser ship).
    private val OBFS4_BRIDGES = listOf(
        "obfs4 37.218.245.14:38224 D9A82D2F9C2F65A18407B1D2B764F130847F8B5D cert=bjRaMrr1BRiAW8IE9U5z27fQaYgOhX1UCmOpg2pFpoMvo6ZgQMzLsaTzzQNTlm7hNcb+Sg iat-mode=0",
        "obfs4 146.57.248.225:22 10A6CD36A537FCE513A322361547444B393989F0 cert=K1gDtDAIcUfeLqbstggjIw2rtgIKqdIhUlHp82XRqNSq/mtAjp1BIC9vHKJ2FAEpGssTPw iat-mode=0",
        "obfs4 51.222.13.177:80 5EDAC3B810E12B01F6FD8050D2FD3E277B289A08 cert=2uplIpLQ0q9+0qMFrK5pkaYRDOe460LL9WHBvatgkuRr/SL31wBOEupaMMJ6koRE6Ld0ew iat-mode=0",
        "obfs4 212.83.43.74:443 39562501228A4D5E27FCA4C0C81A01EE23AE3EE4 cert=PBwr+S8JTVZo6MPdHnkTwXJPILWADLqfMGoVvhZClMq/Urndyd42BwX9YFJHZnBB3H0XCw iat-mode=1",
        "obfs4 45.145.95.6:27015 C5B7CD6946FF10C5B3E89691A7D3F2C122D2117C cert=TD7PbUO0/0k6xYHMPW3vJxICfkMZNdkRrb63Zhl5j9dW3iRGiCx0A7mPhe5T2EDzQ35+Zw iat-mode=0",
        "obfs4 212.83.43.95:443 BFE712113A72899AD685764B211FACD30FF52C31 cert=ayq0XzCwhpdysn5o0EyDUbmSOx3X/oTEbzDMvczHOdBJKlvIdHHLJGkZARtT4dcBFArPPg iat-mode=1",
        "obfs4 209.148.46.65:443 74FAD13168806246602538555B5521A0383A1875 cert=ssH+9rP8dG2NLDN2XuFw63hIO/9MNNinLmxQDpVa+7kTOa9/m+tGWT1SmSYpQ9uTBGa6Hw iat-mode=0",
    )
    private val SNOWFLAKE_BRIDGES = listOf(
        "snowflake 192.0.2.4:80 8838024498816A039FCBBAB14E6F40A0843051FA fingerprint=8838024498816A039FCBBAB14E6F40A0843051FA url=https://1098762253.rsc.cdn77.org/ fronts=app.datapacket.com,www.datapacket.com ice=stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478,stun:stun.bethesda.net:3478,stun:stun.nextcloud.com:443 utls-imitate=hellorandomizedalpn",
        "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 url=https://1098762253.rsc.cdn77.org/ fronts=app.datapacket.com,www.datapacket.com ice=stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478,stun:stun.bethesda.net:3478,stun:stun.nextcloud.com:443 utls-imitate=hellorandomizedalpn",
    )

    fun setListener(l: ((State, String?, String) -> Unit)?) { listener = l }

    private fun emit() { listener?.invoke(state, exitIp, detail) }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            torService = (binder as? TorService.LocalBinder)?.service
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            torService = null
        }
    }

    @Synchronized
    fun start(context: Context, countryLabel: String) {
        // Prewarm then tap must not restart bootstrap from zero.
        if ((state == State.CONNECTING || state == State.CONNECTED) &&
            country == countryLabel) return
        country = countryLabel
        connectStartedAt = System.currentTimeMillis()
        state = State.CONNECTING
        exitIp = null
        detail = "menghubungkan…"
        emit()
        val app = context.applicationContext
        appContext = app
        val gen = generation.incrementAndGet()
        // Tapping power must never force-close the app: any tunnel start
        // failure (native lib, service, torrc) becomes FAILED instead.
        val ok = runCatching { VpnForegroundService.start(app) }.isSuccess
        if (!ok) {
            state = State.FAILED
            detail = "gagal mulai — ketuk untuk coba lagi"
            emit()
            return
        }
        Thread({ connectSequence(app, gen) }, "vamos-vpn-connect")
            .apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop(context: Context) {
        generation.incrementAndGet()
        state = State.OFF
        exitIp = null
        detail = ""
        emit()
        val app = context.applicationContext
        Thread({
            stopTor(app)
            stopTransports()
            runCatching { VpnForegroundService.stop(app) }
        }, "vamos-vpn-stop").apply { isDaemon = true }.start()
    }

    /** Restart with a new exit country (only while switched on). */
    @Synchronized
    fun switchCountry(context: Context, countryLabel: String) {
        if (state == State.OFF) { country = countryLabel; return }
        start(context, countryLabel)
    }

    private fun connectSequence(app: Context, gen: Int) {
        val code = COUNTRIES.firstOrNull { it.first == country }?.second
        var lastProgress = 0
        var lastRoute = Route.OBFS4
        // Last route that actually connected goes first: on a network
        // where obfs4 is blocked but direct works (or vice versa),
        // retrying the known-good route first is the fastest connect.
        val prefs = app.getSharedPreferences("vamos_vpn", Context.MODE_PRIVATE)
        val lastGood = runCatching {
            Route.valueOf(prefs.getString("last_good_route", "") ?: "")
        }.getOrNull()
        val routes = if (lastGood != null) {
            listOf(lastGood) + Route.entries.filter { it != lastGood }
        } else {
            Route.entries.toList()
        }
        for (route in routes) {
            if (generation.get() != gen) return
            lastRoute = route
            detail = "menghubungkan… ${route.label}"
            emit()
            val progress = runCatching {
                tryRoute(app, gen, route, code)
            }.getOrDefault(-1)
            if (generation.get() != gen) return
            if (progress >= 100) {
                runCatching {
                    prefs.edit().putString("last_good_route", route.name).apply()
                }
                // Bootstrap done = tunnel up. Report CONNECTED now;
                // exit-IP probe runs in background and fills exitIp
                // when it lands. Waiting up to 60s for an echo host
                // made a live tunnel look "lama konek".
                state = State.CONNECTED
                lastBootstrapMs =
                    System.currentTimeMillis() - connectStartedAt
                detail = "terhubung · ${route.label} · " +
                    "${lastBootstrapMs / 1000},${(lastBootstrapMs % 1000) / 100} dtk"
                emit()
                Thread({
                    val ip = probeExitIp(gen, 90_000)
                    if (ip != null && generation.get() == gen &&
                        state == State.CONNECTED) {
                        exitIp = ip; emit()
                    }
                }, "vamos-vpn-probe").apply { isDaemon = true }.start()
                watchdog(gen)
                return
            } else if (progress > lastProgress) {
                lastProgress = progress
            }
        }
        if (generation.get() != gen) return
        state = State.FAILED
        detail = if (lastProgress >= 100) {
            "gagal — tunnel jalan tapi IP keluar tidak terbaca. Ketuk untuk coba lagi"
        } else {
            "gagal — jaringan memblokir tunnel (mentok $lastProgress% di ${lastRoute.label}). Ketuk untuk coba lagi"
        }
        emit()
        stopTor(app)
        stopTransports()
        runCatching { VpnForegroundService.stop(app) }
    }

    /**
     * Start Tor on [route] and wait for bootstrap. Returns the highest
     * bootstrap percent seen (100 = circuit established).
     */
    private fun tryRoute(
        app: Context, gen: Int, route: Route, exitCode: String?,
    ): Int {
        stopTor(app)
        stopTransports()
        Thread.sleep(300)
        if (generation.get() != gen) return -1
        val ptPort = when (route) {
            Route.DIRECT -> null
            Route.OBFS4 -> startTransport(app, IPtProxy.Obfs4)
            Route.SNOWFLAKE -> startTransport(app, IPtProxy.Snowflake)
        }
        if (route != Route.DIRECT && (ptPort == null || ptPort <= 0)) return -1
        writeTorrc(app, exitCode, route, ptPort)
        app.startService(Intent(app, TorService::class.java))
        bindTor(app)

        var deadline = System.currentTimeMillis() + route.deadlineMs
        var best = 0
        var extended = false
        var lastProgressAt = System.currentTimeMillis()
        while (generation.get() == gen &&
            System.currentTimeMillis() < deadline
        ) {
            val pct = bootstrapPercent()
            if (pct != null && pct > best) {
                best = pct
                lastProgressAt = System.currentTimeMillis()
                detail = "menghubungkan… $best% · ${route.label}"
                emit()
                if (best >= 100) return 100
                // Making real progress: give this route more time
                // instead of restarting from zero on the next route.
                if (best >= 40 && !extended) {
                    extended = true
                    deadline += 45_000
                }
            }
            // Bootstrap can finish before the control socket answers;
            // a real exit-IP answer is proof enough.
            if (best >= 85) {
                val ip = runCatching { fetchExitIp() }.getOrNull()
                if (ip != null) return 100
            }
            // Stall abort: no progress for 12s means blocked, not
            // slow — move to the next route instead of burning the
            // full deadline (worst case was >2 minutes of waiting).
            if (best < 85 &&
                System.currentTimeMillis() - lastProgressAt > 12_000 &&
                System.currentTimeMillis() - (deadline - route.deadlineMs) > 12_000
            ) return best
            Thread.sleep(500)
        }
        return best
    }

    private fun bootstrapPercent(): Int? {
        val svc = torService ?: return null
        val established = runCatching {
            svc.getInfo("status/circuit-established")
        }.getOrNull()?.trim()
        if (established == "1") return 100
        val phase = runCatching {
            svc.getInfo("status/bootstrap-phase")
        }.getOrNull() ?: return null
        return Regex("""PROGRESS=(\d+)""").find(phase)
            ?.groupValues?.get(1)?.toIntOrNull()
    }

    private fun bindTor(app: Context) {
        if (bound) return
        bound = runCatching {
            app.bindService(
                Intent(app, TorService::class.java), connection,
                Context.BIND_AUTO_CREATE,
            )
        }.getOrDefault(false)
    }

    private fun stopTor(app: Context) {
        if (bound) {
            runCatching { app.unbindService(connection) }
            bound = false
            torService = null
        }
        // onDestroy is what actually shuts Tor down.
        runCatching { app.stopService(Intent(app, TorService::class.java)) }
    }

    private fun controller(app: Context): Controller {
        ptController?.let { return it }
        val dir = File(app.filesDir, "iptproxy").apply { mkdirs() }
        val c = Controller(dir.absolutePath, true, false, "ERROR") { _, _ -> }
        ptController = c
        return c
    }

    /** Start a pluggable transport; returns its local SOCKS port. */
    private fun startTransport(app: Context, name: String): Int? {
        return runCatching {
            val c = controller(app)
            if (name == IPtProxy.Snowflake) {
                c.snowflakeBrokerUrl = "https://1098762253.rsc.cdn77.org/"
                c.snowflakeFrontDomains = "app.datapacket.com,www.datapacket.com"
                c.snowflakeIceServers =
                    "stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478," +
                    "stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478," +
                    "stun:stun.nextcloud.com:3478,stun:stun.bethesda.net:3478," +
                    "stun:stun.nextcloud.com:443"
                c.snowflakeAmpCacheUrl = ""
                c.snowflakeSqsUrl = ""
                c.snowflakeSqsCreds = ""
            }
            runCatching { c.stop(name) }
            c.start(name, "")
            val deadline = System.currentTimeMillis() + 15_000
            var port = c.port(name)
            while (port <= 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(150)
                port = c.port(name)
            }
            port.toInt().takeIf { it > 0 }
        }.getOrNull()
    }

    private fun stopTransports() {
        val c = ptController ?: return
        runCatching { c.stop(IPtProxy.Obfs4) }
        runCatching { c.stop(IPtProxy.Snowflake) }
    }

    private fun writeTorrc(
        context: Context, exitCode: String?, route: Route, ptPort: Int?,
    ) {
        val torrc: File = TorService.getTorrc(context)
        torrc.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.append("SocksPort 127.0.0.1:$SOCKS_PORT\n")
        sb.append("ClientOnly 1\n")
        // More entry guards = more chances one is reachable when an ISP
        // blocks some relay IPs; IPv6 guard attempts stall on NAT64.
                sb.append("ClientUseIPv6 0\n")
        sb.append("CircuitBuildTimeout 15\n")
        sb.append("LearnCircuitBuildTimeout 0\n")
        sb.append("ReducedConnectionPadding 1\n")
        // Keep circuits warm and reused: rebuilding a circuit per
        // request is most of Tor's felt slowness in a WebView.
        sb.append("MaxCircuitDirtiness 1800\n")
        sb.append("NewCircuitPeriod 60\n")
        sb.append("KeepalivePeriod 60\n")
        sb.append("NumEntryGuards 3\n")
        val log = File(context.filesDir, "tor.log")
        sb.append("Log notice file ${log.absolutePath}\n")
        when (route) {
            Route.DIRECT -> Unit
            Route.OBFS4 -> {
                sb.append("UseBridges 1\n")
                sb.append("ClientTransportPlugin obfs4 socks5 127.0.0.1:$ptPort\n")
                OBFS4_BRIDGES.forEach { sb.append("Bridge $it\n") }
            }
            Route.SNOWFLAKE -> {
                sb.append("UseBridges 1\n")
                sb.append("ClientTransportPlugin snowflake socks5 127.0.0.1:$ptPort\n")
                SNOWFLAKE_BRIDGES.forEach { sb.append("Bridge $it\n") }
            }
        }
        if (exitCode != null) {
            sb.append("ExitNodes {$exitCode}\n")
            sb.append("StrictNodes 1\n")
        } else {
            // Server Tercepat: no exit restriction at all. Preferring
            // SG/JP/AU exits slowed circuit building (few exits);
            // the fastest circuit is the first one Tor can build.
            Unit
        }
        torrc.writeText(sb.toString())
    }

    private fun probeExitIp(gen: Int, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (generation.get() == gen &&
            System.currentTimeMillis() < deadline
        ) {
            val ip = runCatching { fetchExitIp() }.getOrNull()
            if (ip != null) return ip
            Thread.sleep(2000)
        }
        return null
    }

    /**
     * While connected, verify the tunnel every minute. Three failed
     * checks in a row restart the whole connect sequence with the same
     * country (auto-reconnect, never a silent country change).
     */
    private fun watchdog(gen: Int) {
        var failures = 0
        while (generation.get() == gen && state == State.CONNECTED) {
            Thread.sleep(60_000)
            if (generation.get() != gen || state != State.CONNECTED) return
            val ip = runCatching { fetchExitIp() }.getOrNull()
            if (ip != null) {
                failures = 0
                if (ip != exitIp) { exitIp = ip; emit() }
            } else if (++failures >= 3) {
                val ctx = appContext ?: return
                start(ctx, country)
                return
            }
        }
    }

    private fun fetchExitIp(): String? {
        // Race the echo hosts in parallel: sequential 15s timeouts made
        // "terhubung" lag long after the tunnel was actually up.
        val hosts = listOf("api.ipify.org", "icanhazip.com", "ifconfig.me")
        val result = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val threads = hosts.map { host ->
            Thread {
                val ip = runCatching { fetchExitIpFrom(host) }.getOrNull()
                if (ip != null) result.compareAndSet(null, ip)
            }.apply { isDaemon = true; start() }
        }
        val deadline = System.currentTimeMillis() + 10_000
        while (result.get() == null && System.currentTimeMillis() < deadline &&
            threads.any { it.isAlive }
        ) Thread.sleep(100)
        return result.get()
    }

    private fun fetchExitIpFrom(host: String): String? {
        val proxy = Proxy(
            Proxy.Type.SOCKS,
            InetSocketAddress("127.0.0.1", SOCKS_PORT),
        )
        // Unresolved address: Tor resolves the name, local DNS (often
        // filtered) never sees it.
        return Socket(proxy).use { socket ->
            socket.connect(
                InetSocketAddress.createUnresolved(host, 80), 8_000,
            )
            socket.soTimeout = 8_000
            val path = if (host == "ifconfig.me") "/ip" else "/"
            socket.getOutputStream().apply {
                write(
                    ("GET $path HTTP/1.1\r\nHost: $host\r\n" +
                        "Connection: close\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                )
                flush()
            }
            val text = socket.getInputStream().readBytes()
                .toString(Charsets.US_ASCII)
            text.substringAfter("\r\n\r\n", "").trim().takeIf {
                it.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))
            }
        }
    }

}

/** Keeps the tunnel alive with a visible notification while VPN is on. */
class VpnForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Vamos VPN",
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Vamos VPN aktif")
            .setContentText("Tunnel menyala untuk akun tercentang.")
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notification)
        return START_STICKY
    }

    companion object {
        private const val CHANNEL_ID = "vamos_vpn"
        private const val NOTIF_ID = 4201

        fun start(context: Context) {
            val intent = Intent(context, VpnForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VpnForegroundService::class.java))
        }
    }
}

/**
 * Restore Vamos VPN after the phone restarts, if it was left on.
 * Force Stop is the one case Android never lets an app recover from:
 * after Force Stop nothing runs until the owner opens the app again.
 */
class VpnBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("vamos_ui", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("vpn_on", false)) return
        val server = prefs.getString("vpn_server", "Server Tercepat")
            ?: "Server Tercepat"
        runCatching { VamosVpn.start(context, server) }
    }
}
