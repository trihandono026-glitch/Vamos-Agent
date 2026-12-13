package id.vamos.agent.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import id.vamos.agent.MainActivity
import id.vamos.agent.R

/*
 * Supervisor foreground service for per-account loopback proxies.
 *
 * One service class per browser slot process (:browser_a / :browser_b),
 * so supervising one account can never touch an account in the other
 * slot. While any account connection is active the service runs in the
 * foreground with a visible notification — closing the account screen
 * or leaving the app does not stop the forwarder or change the saved
 * per-account settings.
 *
 * Honest limits: this keeps the loopback forwarder alive, it is not a
 * VPN and does not change the exit IP in LOCAL_PROXY mode. Android may
 * still kill the process (force stop, battery restrictions); settings
 * persist and are restored/reconnected on next open, but survival after
 * force stop is not guaranteed and never claimed.
 *
 * Auto-reconnect is bounded (ReconnectPolicy) and only ever retries the
 * same owner-approved endpoint/port — never a random/public proxy.
 */

class NetworkSupervisorServiceA : NetworkSupervisorService()
class NetworkSupervisorServiceB : NetworkSupervisorService()

abstract class NetworkSupervisorService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val desired = linkedMapOf<String, DesiredConnection>()
    private val restartAttempts = mutableMapOf<String, Int>()
    private val policy = ReconnectPolicy()

    private data class DesiredConnection(
        val accountId: String,
        val displayName: String,
        val lane: Int,
        val upstream: ProxyConfig?,
        val autoReconnect: Boolean,
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        // Foreground first: Android requires it promptly after
        // startForegroundService, including for stop/emergency actions.
        startForegroundCompat(buildNotification())
        when (intent?.action) {
            ACTION_START -> {
                val connection = readDesired(intent)
                if (connection != null) {
                    desired[connection.accountId] = connection
                    restartAttempts[connection.accountId] = 0
                    ensureForwarder(connection)
                }
            }
            ACTION_STOP, ACTION_EMERGENCY -> {
                val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID)
                if (accountId != null) {
                    // Per-account only: other accounts keep running.
                    desired.remove(accountId)
                    restartAttempts.remove(accountId)
                    LoopbackProxyRegistry.stop(accountId)
                }
            }
        }
        refreshForeground()
        // START_STICKY: if Android kills and restarts the process, the
        // last start intent is redelivered and the same approved
        // endpoint is reconnected. Force stop still wins — honestly.
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        // Do not clear saved settings: closing/killing changes nothing
        // about what the owner configured per account.
        super.onDestroy()
    }

    private fun ensureForwarder(connection: DesiredConnection) {
        try {
            LoopbackProxyRegistry.ensureStarted(
                accountId = connection.accountId,
                lane = connection.lane,
                upstream = connection.upstream,
                onFailure = { scheduleRestart(connection) },
            )
            restartAttempts[connection.accountId] = 0
        } catch (e: Exception) {
            scheduleRestart(connection)
        }
        refreshForeground()
    }

    /**
     * Bounded auto-reconnect to the SAME configured endpoint/port.
     * Exhausted attempts stop retrying (fail closed at the browser:
     * page held, no silent direct fallback).
     */
    private fun scheduleRestart(connection: DesiredConnection) {
        if (!connection.autoReconnect) {
            refreshForeground()
            return
        }
        if (desired[connection.accountId] != connection) return
        val attempt = (restartAttempts[connection.accountId] ?: 0) + 1
        if (attempt > policy.maxAttempts) {
            refreshForeground()
            return
        }
        restartAttempts[connection.accountId] = attempt
        handler.postDelayed({
            // Cancelled if the owner stopped/emergency-disconnected or
            // changed this account meanwhile; other accounts unaffected.
            if (desired[connection.accountId] == connection) {
                ensureForwarder(connection)
            }
        }, policy.delayFor(attempt))
        refreshForeground()
    }

    private fun refreshForeground() {
        val active = LoopbackProxyRegistry.activeAccountIds()
        if (desired.isEmpty() && active.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val active = desired.values.filter {
            LoopbackProxyRegistry.serverFor(it.accountId)?.isRunning == true
        }
        val text = if (active.isEmpty()) {
            "Menyiapkan koneksi akun…"
        } else {
            active.joinToString(" · ") { connection ->
                val route = if (connection.upstream == null) {
                    "proxy lokal"
                } else {
                    "proxy upstream"
                }
                "${connection.displayName}: $route 127.0.0.1:" +
                    AccountLanes.portForLane(connection.lane)
            } + " — bukan VPN"
        }
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Vamos Agent — koneksi akun aktif")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Koneksi akun Vamos",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description =
                    "Proxy lokal per akun yang sedang aktif. Bukan VPN."
            }
        )
    }

    private fun readDesired(intent: Intent): DesiredConnection? {
        val accountId = intent.getStringExtra(EXTRA_ACCOUNT_ID) ?: return null
        val lane = intent.getIntExtra(EXTRA_LANE, -1)
        if (lane !in 0 until AccountLanes.LANE_COUNT) return null
        val upstreamHost = intent.getStringExtra(EXTRA_UPSTREAM_HOST)
        val upstream = if (upstreamHost.isNullOrBlank()) {
            null
        } else {
            val type = runCatching {
                ProxyType.valueOf(intent.getStringExtra(EXTRA_UPSTREAM_TYPE) ?: "HTTP")
            }.getOrDefault(ProxyType.HTTP)
            ProxyConfig(
                accountId = accountId,
                type = type,
                host = upstreamHost,
                port = intent.getIntExtra(EXTRA_UPSTREAM_PORT, type.defaultPort),
                username = intent.getStringExtra(EXTRA_UPSTREAM_USERNAME) ?: "",
                regionLabel = intent.getStringExtra(EXTRA_UPSTREAM_REGION) ?: "",
                // Password never crosses intents or persistence.
                password = null,
            ).takeIf { it.validate().isEmpty() } ?: return null
        }
        return DesiredConnection(
            accountId = accountId,
            displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "Akun",
            lane = lane,
            upstream = upstream,
            autoReconnect = intent.getBooleanExtra(EXTRA_AUTO_RECONNECT, true),
        )
    }

    companion object {
        private const val CHANNEL_ID = "vamos_account_network"
        private const val NOTIFICATION_ID = 18081
        private const val ACTION_START = "id.vamos.agent.network.START"
        private const val ACTION_STOP = "id.vamos.agent.network.STOP"
        private const val ACTION_EMERGENCY = "id.vamos.agent.network.EMERGENCY"
        private const val EXTRA_ACCOUNT_ID = "account_id"
        private const val EXTRA_DISPLAY_NAME = "display_name"
        private const val EXTRA_LANE = "lane"
        private const val EXTRA_AUTO_RECONNECT = "auto_reconnect"
        private const val EXTRA_UPSTREAM_TYPE = "upstream_type"
        private const val EXTRA_UPSTREAM_HOST = "upstream_host"
        private const val EXTRA_UPSTREAM_PORT = "upstream_port"
        private const val EXTRA_UPSTREAM_USERNAME = "upstream_username"
        private const val EXTRA_UPSTREAM_REGION = "upstream_region"

        private fun serviceClass(accountId: String): Class<*> =
            if (BrowserSlots.slotFor(accountId) == 0) {
                NetworkSupervisorServiceA::class.java
            } else {
                NetworkSupervisorServiceB::class.java
            }

        /**
         * Start supervising this account's loopback forwarder. Only the
         * redacted upstream config crosses the intent — never a password,
         * never a random/public endpoint.
         */
        fun start(
            context: Context,
            accountId: String,
            displayName: String,
            lane: Int,
            upstream: ProxyConfig?,
            autoReconnect: Boolean,
        ) {
            val intent = Intent(context, serviceClass(accountId)).apply {
                action = ACTION_START
                putExtra(EXTRA_ACCOUNT_ID, accountId)
                putExtra(EXTRA_DISPLAY_NAME, displayName)
                putExtra(EXTRA_LANE, lane)
                putExtra(EXTRA_AUTO_RECONNECT, autoReconnect)
                if (upstream != null) {
                    putExtra(EXTRA_UPSTREAM_TYPE, upstream.type.name)
                    putExtra(EXTRA_UPSTREAM_HOST, upstream.host)
                    putExtra(EXTRA_UPSTREAM_PORT, upstream.port)
                    putExtra(EXTRA_UPSTREAM_USERNAME, upstream.username)
                    putExtra(EXTRA_UPSTREAM_REGION, upstream.regionLabel)
                }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /** Stop only this account's forwarder; others keep running. */
        fun stop(context: Context, accountId: String, emergency: Boolean = false) {
            val intent = Intent(context, serviceClass(accountId)).apply {
                action = if (emergency) ACTION_EMERGENCY else ACTION_STOP
                putExtra(EXTRA_ACCOUNT_ID, accountId)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
