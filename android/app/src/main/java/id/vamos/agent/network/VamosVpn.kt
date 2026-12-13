package id.vamos.agent.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.content.BroadcastReceiver
import androidx.core.app.NotificationCompat
import org.torproject.jni.TorService
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Vamos VPN: embedded Tor (Guardian Project tor-android, BSD-3) as the
 * zero-cost lawful tunnel. No account, no registration, no imported
 * config: tap power and the tunnel bootstraps; the exit country is
 * chosen with Tor's ExitNodes, "Server Tercepat" leaves the exit free.
 *
 * Honest status: "terhubung" is only reported after a real request
 * through the local SOCKS port returns the exit IP. Until then the UI
 * shows "menghubungkan…". Accounts ticked in the VPN tab route their
 * WebView through 127.0.0.1:[SOCKS_PORT]; unticked accounts stay direct.
 */
object VamosVpn {
    const val SOCKS_PORT = 19050

    enum class State { OFF, CONNECTING, CONNECTED, FAILED }

    @Volatile var state: State = State.OFF
        private set
    @Volatile var exitIp: String? = null
        private set
    @Volatile var country: String = "Server Tercepat"
        private set

    private val generation = AtomicInteger(0)
    private val probing = AtomicBoolean(false)
    private var listener: ((State, String?) -> Unit)? = null

    /** Country label -> Tor exit country code (null = fastest/free). */
    val COUNTRIES: List<Pair<String, String?>> = listOf(
        "Server Tercepat" to null,
        "Singapura" to "sg", "Jepang" to "jp", "AS" to "us",
        "Kanada" to "ca", "Belanda" to "nl", "Swiss" to "ch",
        "Norwegia" to "no", "Polandia" to "pl", "Rumania" to "ro",
        "Meksiko" to "mx",
    )

    fun setListener(l: ((State, String?) -> Unit)?) { listener = l }

    private fun emit() { listener?.invoke(state, exitIp) }

    @Synchronized
    fun start(context: Context, countryLabel: String) {
        country = countryLabel
        val code = COUNTRIES.firstOrNull { it.first == countryLabel }?.second
        state = State.CONNECTING
        exitIp = null
        emit()
        val app = context.applicationContext
        appContext = app
        // Tapping power must never force-close the app: any tunnel start
        // failure (native lib, service, torrc) becomes FAILED instead.
        val ok = runCatching {
            writeTorrc(context, code)
            app.startService(Intent(app, TorService::class.java)
                .setAction(TorService.ACTION_START))
            VpnForegroundService.start(app)
        }.isSuccess
        if (!ok) {
            state = State.FAILED
            emit()
            return
        }
        probeLoop(generation.incrementAndGet())
    }

    @Synchronized
    fun stop(context: Context) {
        generation.incrementAndGet()
        state = State.OFF
        exitIp = null
        emit()
        val app = context.applicationContext
        runCatching {
            app.startService(Intent(app, TorService::class.java)
                .setAction(TorService.ACTION_STOP))
        }
        runCatching { VpnForegroundService.stop(app) }
    }

    /** Restart with a new exit country (only while switched on). */
    @Synchronized
    fun switchCountry(context: Context, countryLabel: String) {
        if (state == State.OFF) { country = countryLabel; return }
        stop(context)
        // Give Tor a moment to release its ports before restarting.
        Thread {
            Thread.sleep(1200)
            runCatching { start(context, countryLabel) }
        }.apply { isDaemon = true }.start()
    }

    private fun writeTorrc(context: Context, exitCode: String?) {
        val torrc: File = TorService.getTorrc(context)
        torrc.parentFile?.mkdirs()
        val sb = StringBuilder()
        sb.append("SocksPort 127.0.0.1:$SOCKS_PORT\n")
        sb.append("ClientOnly 1\n")
        sb.append("AvoidDiskWrites 1\n")
        if (exitCode != null) {
            sb.append("ExitNodes {$exitCode}\n")
            sb.append("StrictNodes 1\n")
        }
        torrc.writeText(sb.toString())
    }

    /**
     * Poll the SOCKS port with a real HTTP request to an IP-echo host.
     * Connected only when the exit IP actually comes back.
     */
    private fun probeLoop(gen: Int) {
        if (!probing.compareAndSet(false, true)) return
        Thread {
            try {
                val deadline = System.currentTimeMillis() + 180_000
                while (generation.get() == gen &&
                    System.currentTimeMillis() < deadline
                ) {
                    val ip = runCatching { fetchExitIp() }.getOrNull()
                    if (ip != null) {
                        if (generation.get() == gen) {
                            exitIp = ip
                            state = State.CONNECTED
                            emit()
                            watchdog(gen)
                        }
                        return@Thread
                    }
                    Thread.sleep(2500)
                }
                if (generation.get() == gen && state == State.CONNECTING) {
                    state = State.FAILED
                    emit()
                }
            } finally {
                probing.set(false)
                // A newer start may have arrived while we probed.
                if (state == State.CONNECTING) probeLoop(generation.get())
            }
        }.apply { isDaemon = true; name = "vamos-vpn-probe" }.start()
    }

    /**
     * While connected, verify the tunnel every minute. Three failed
     * checks in a row restart Tor with the same country (auto-reconnect
     * to the same chosen exit, never a silent country change).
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
                state = State.CONNECTING
                exitIp = null
                emit()
                runCatching {
                    ctx.startService(Intent(ctx, TorService::class.java)
                        .setAction(TorService.ACTION_STOP))
                }
                Thread.sleep(1500)
                if (generation.get() == gen) start(ctx, country)
                return
            }
        }
    }

    @Volatile private var appContext: Context? = null

    private fun fetchExitIp(): String? {
        val proxy = Proxy(
            Proxy.Type.SOCKS,
            InetSocketAddress("127.0.0.1", SOCKS_PORT),
        )
        Socket(proxy).use { socket ->
            socket.connect(InetSocketAddress("api.ipify.org", 80), 20_000)
            socket.soTimeout = 20_000
            val out = socket.getOutputStream()
            out.write(
                ("GET / HTTP/1.1\r\nHost: api.ipify.org\r\n" +
                    "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
            )
            out.flush()
            val text = socket.getInputStream().readBytes()
                .toString(Charsets.US_ASCII)
            val body = text.substringAfter("\r\n\r\n", "").trim()
            return body.takeIf {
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
