package id.vamos.agent.browser

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import id.vamos.agent.MuseAccount
import id.vamos.agent.ProfileGate
import id.vamos.agent.network.AccountLanes
import id.vamos.agent.network.AccountNetworkControl
import id.vamos.agent.network.AccountNetworkSettings
import id.vamos.agent.network.AccountNetworkSettingsStore
import id.vamos.agent.network.LoopbackProxyRegistry
import id.vamos.agent.network.NetworkSupervisorService
import id.vamos.agent.network.mergeAccountNetworkSettings
import id.vamos.agent.network.AccountNetworkMode
import id.vamos.agent.network.AccountNetworkState
import id.vamos.agent.network.BrowserSlots
import id.vamos.agent.network.ProxyConfig
import id.vamos.agent.network.ProxyType
import java.util.concurrent.Executors

/*
 * P4.1 spike: one browser process per account slot.
 *
 * ProxyController overrides apply process-wide, so per-account proxy is
 * only real if the account's WebView lives in its own process. Two slots
 * are declared in the manifest (:browser_a, :browser_b), each with its own
 * WebView data directory (VamosApplication sets the suffix before any
 * WebView exists). Network mode/on-off/emergency-disconnect here affect
 * ONLY the account shown in this process — never the other slot.
 *
 * Fail closed: proxy without config, unsupported proxy override, tunnel
 * without an approved endpoint, network off, and emergency disconnect all
 * hold the page instead of silently loading direct.
 */

private val Ink = Color(0xFF0D1420)
private val Panel = Color(0xFF16202F)
private val Amber = Color(0xFFF5A623)
private val Paper = Color(0xFFE8EEF6)
private val Muted = Color(0xFF93A4BB)
private val Danger = Color(0xFFE5534B)

private const val MUSE_HOME = "https://muse.ai"

class AccountBrowserActivityA : AccountBrowserActivity()
class AccountBrowserActivityB : AccountBrowserActivity()

abstract class AccountBrowserActivity : ComponentActivity() {

    private lateinit var account: MuseAccount
    private var proxyConfig: ProxyConfig? = null
    private lateinit var control: AccountNetworkControl
    private var webView: WebView? = null
    private var profileAttached: Boolean = false
    private var pageLoaded: Boolean = false
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var settingsStore: AccountNetworkSettingsStore
    private var refreshUi: () -> Unit = {}
    private var lane: Int = 0
    private var confirmEmergency: Boolean = true
    private var closeReceiver: BroadcastReceiver? = null

    /**
     * Persist this account's desired settings after every change, so
     * closing the APK or leaving the app disturbs nothing: reopening
     * restores mode/on-off/auto-reconnect/emergency latch as saved.
     */
    private fun persistSettings() {
        if (::settingsStore.isInitialized && ::control.isInitialized) {
            settingsStore.save(control.snapshot(System.currentTimeMillis()))
        }
    }

    /**
     * Bounded auto-reconnect to the SAME configured endpoint. The
     * generation guard means off/emergency/mode-change cancels a pending
     * retry; other accounts live in other processes and never see it.
     */
    private fun scheduleReconnect(delayMillis: Long?) {
        if (delayMillis == null) return
        val generation = control.reconnectGeneration
        mainHandler.postDelayed({
            if (control.onReconnectDue(generation)) {
                syncNetwork(refreshUi)
            }
        }, delayMillis)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = MuseAccount(
            id = intent.getStringExtra(EXTRA_ACCOUNT_ID) ?: "",
            displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "Akun",
            taskLabel = intent.getStringExtra(EXTRA_TASK_LABEL) ?: "",
            createdAtMillis = 0L,
        )

        if (intent.getBooleanExtra(EXTRA_DELETE_PROFILE, false)) {
            // Profile data lives in this slot's data directory, so deletion
            // must run here, not in the main process.
            ProfileGate.deleteProfile(account)
            finish()
            return
        }

        proxyConfig = readProxyConfig(intent, account.id)
        // Desired settings: account-card store (main process, via intent)
        // merged with this slot's store — the newer change wins, so
        // closing the APK changes nothing and a configured endpoint is
        // re-applied/reconnected on its own when the account reopens.
        settingsStore = AccountNetworkSettingsStore(
            this,
            BrowserSlots.slotFor(account.id),
        )
        val cardSettings = readCardSettings(intent, account.id)
        val restored = mergeAccountNetworkSettings(
            cardSettings,
            settingsStore.load(account.id),
        )
        lane = restored?.lane?.takeIf { it in 0 until AccountLanes.LANE_COUNT }
            ?: intent.getIntExtra(EXTRA_LANE, 0)
                .coerceIn(0, AccountLanes.LANE_COUNT - 1)
        control = AccountNetworkControl(
            accountId = account.id,
            hasProxyConfig = proxyConfig != null,
            proxyOverrideSupported =
                WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE),
            restored = restored,
            lane = lane,
        )
        val initialMode = if (restored != null) {
            AccountNetworkMode.NORMAL // already restored into control
        } else {
            runCatching {
                AccountNetworkMode.valueOf(
                    intent.getStringExtra(EXTRA_INITIAL_MODE) ?: "NORMAL"
                )
            }.getOrDefault(AccountNetworkMode.NORMAL)
        }

        confirmEmergency =
            intent.getBooleanExtra(EXTRA_CONFIRM_EMERGENCY, true)
        // "Tutup sesi" from Sesi & RAM: only this account's screen
        // closes; the saved session/profile stays untouched.
        closeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra(EXTRA_ACCOUNT_ID) == account.id) {
                    finish()
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            closeReceiver,
            IntentFilter(ACTION_CLOSE_SESSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Amber,
                    background = Ink,
                    surface = Panel,
                    onBackground = Paper,
                    onSurface = Paper,
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Ink) {
                    BrowserScreen(initialMode)
                }
            }
        }
    }

    override fun onDestroy() {
        closeReceiver?.let { runCatching { unregisterReceiver(it) } }
        closeReceiver = null
        // Closing this screen/APK must not disturb the account's saved
        // proxy/tunnel settings: cancel only this process's pending
        // retry timer, keep settings on disk untouched for restore.
        mainHandler.removeCallbacksAndMessages(null)
        webView?.destroy()
        webView = null
        callbackExecutor.shutdown()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWebView(): WebView {
        webView?.let { return it }
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = request.url.scheme != "https"

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    // Main-frame failure while this account's proxy was
                    // applied: bounded auto-reconnect to the same
                    // configured endpoint, page held meanwhile.
                    if (request.isForMainFrame) {
                        val delay = control.onConnectionLost(
                            "koneksi proxy terputus"
                        )
                        if (delay != null) {
                            holdPage(view)
                            scheduleReconnect(delay)
                            refreshUi()
                        }
                    }
                }
            }
        }
        // Gate: isolated profile before any page load, same as before.
        profileAttached = ProfileGate.attachProfile(view, account)
        webView = view
        return view
    }

    /**
     * Drive the runtime to match [control]'s state, then load or hold.
     * [refresh] recomposes the UI after async proxy callbacks.
     */
    private fun syncNetwork(refresh: () -> Unit) {
        persistSettings()
        val view = ensureWebView()
        if (!profileAttached) {
            refresh()
            return
        }
        when (control.state) {
            AccountNetworkState.Normal -> {
                stopForwarder(emergency = false)
                clearProxy {
                    if (control.state == AccountNetworkState.Normal) loadHome(view)
                    refresh()
                }
            }
            AccountNetworkState.ProxyApplying -> applyProxy { ok, reason ->
                if (ok) {
                    control.onProxyApplied()
                } else {
                    // Bounded auto-reconnect to the configured endpoint.
                    scheduleReconnect(control.onProxyFailed(reason))
                }
                if (control.mayLoadPage) loadHome(view) else holdPage(view)
                refresh()
            }
            else -> {
                // Off / tunnel-not-configured / emergency / failed /
                // reconnecting: hold the page, fail closed. A held
                // account's forwarder stops; other accounts untouched.
                if (control.state !is AccountNetworkState.Reconnecting) {
                    stopForwarder(
                        emergency = control.state ==
                            AccountNetworkState.EmergencyDisconnected
                    )
                }
                holdPage(view)
                refresh()
            }
        }
    }

    private fun loadHome(view: WebView) {
        if (pageLoaded) view.reload() else view.loadUrl(MUSE_HOME)
        pageLoaded = true
    }

    private fun holdPage(view: WebView) {
        view.stopLoading()
        if (pageLoaded) {
            view.loadUrl("about:blank")
            pageLoaded = false
        }
    }

    /**
     * Start this account's loopback forwarder (lane port 18081-18084)
     * and point this process's WebView proxy override at it.
     * LOCAL_PROXY: forwarder dials directly (exit IP = this device,
     * not a VPN). UPSTREAM_PROXY: forwarder chains to the owner's
     * approved upstream only. Bind failure fails closed.
     */
    private fun applyProxy(done: (Boolean, String) -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            done(false, "WebView perangkat tidak mendukung proxy override")
            return
        }
        val upstream = when (control.mode) {
            AccountNetworkMode.LOCAL_PROXY -> null
            AccountNetworkMode.PROXY -> proxyConfig ?: run {
                done(false, "proxy upstream belum dikonfigurasi untuk akun ini")
                return
            }
            else -> {
                done(false, "mode jaringan tidak memakai proxy")
                return
            }
        }
        try {
            LoopbackProxyRegistry.ensureStarted(
                accountId = account.id,
                lane = lane,
                upstream = upstream,
            )
        } catch (e: Exception) {
            done(
                false,
                "proxy lokal lane ${AccountLanes.letterForLane(lane)} " +
                    "gagal di port ${AccountLanes.portForLane(lane)}: ${e.message}",
            )
            return
        }
        // Supervisor foreground service keeps this account's forwarder
        // alive with a notification after the screen/APK is left.
        NetworkSupervisorService.start(
            context = this,
            accountId = account.id,
            displayName = account.displayName,
            lane = lane,
            upstream = upstream?.redacted(),
            autoReconnect = control.autoReconnect,
        )
        val rule = "http://127.0.0.1:${AccountLanes.portForLane(lane)}"

        val webKitConfig = WebKitProxyConfig.Builder()
            .addProxyRule(rule)
            .addDirect()
            .build()
        ProxyController.getInstance().setProxyOverride(
            webKitConfig,
            callbackExecutor,
            Runnable { runOnUiThread { done(true, "") } },
        )
    }

    /** Stop only this account's forwarder + supervisor entry. */
    private fun stopForwarder(emergency: Boolean) {
        LoopbackProxyRegistry.stop(account.id)
        NetworkSupervisorService.stop(this, account.id, emergency)
    }

    private fun clearProxy(done: () -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            done()
            return
        }
        ProxyController.getInstance().clearProxyOverride(
            callbackExecutor,
            Runnable { runOnUiThread { done() } },
        )
    }

    @Composable
    private fun BrowserScreen(initialMode: AccountNetworkMode) {
        var tick by remember { mutableIntStateOf(0) }
        val refresh: () -> Unit = { tick++ }
        refreshUi = refresh

        // Apply the initial mode once, before first composition settles.
        remember {
            if (initialMode != AccountNetworkMode.NORMAL) {
                control.selectMode(initialMode)
            }
            syncNetwork(refresh)
            true
        }

        BackHandler {
            val view = webView
            if (control.mayLoadPage && view != null && view.canGoBack()) {
                view.goBack()
            } else {
                finish()
            }
        }

        // Read tick so async state changes recompose this screen.
        @Suppress("UNUSED_EXPRESSION") tick

        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Panel)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { finish() }) { Text("‹ Akun", color = Amber) }
                Text(
                    account.displayName,
                    color = Paper,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { if (control.mayLoadPage) webView?.loadUrl(MUSE_HOME) },
                ) { Text("Beranda", color = Muted) }
                TextButton(
                    onClick = { if (control.mayLoadPage) webView?.reload() },
                ) { Text("Muat ulang", color = Muted) }
            }

            NetworkBar(refresh)

            when {
                !profileAttached -> BlockedMessage(
                    "Isolasi profil tidak bisa dipastikan di perangkat ini, jadi akun " +
                        "tidak dibuka. Perbarui Android System WebView, lalu coba lagi."
                )
                control.mayLoadPage -> AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ensureWebView() },
                )
                else -> BlockedMessage(
                    "Halaman ditahan untuk akun ini: ${control.statusLabel()}.\n" +
                        "Akun lain tidak terpengaruh."
                )
            }
        }
    }

    @Composable
    private fun NetworkBar(refresh: () -> Unit) {
        var expanded by remember { androidx.compose.runtime.mutableStateOf(false) }
        var confirmEmergencyDialog by remember {
            androidx.compose.runtime.mutableStateOf(false)
        }
        Column(
            modifier = Modifier.fillMaxWidth().background(Panel)
                .padding(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    control.statusLabel(),
                    color = Amber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (control.state == AccountNetworkState.EmergencyDisconnected) {
                    TextButton(onClick = {
                        control.rearm()
                        syncNetwork(refresh)
                    }) { Text("Aktifkan lagi", color = Amber, fontSize = 12.sp) }
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        if (expanded) "Tutup" else "Jaringan",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            }
            if (expanded) {
                Text(
                    "LANE ${AccountLanes.letterForLane(lane)} " +
                        "127.0.0.1:${AccountLanes.portForLane(lane)} · " +
                        "pengaturan akun ini saja",
                    color = Muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ModeChip("Direkt", AccountNetworkMode.NORMAL, refresh)
                    ModeChip("Lokal", AccountNetworkMode.LOCAL_PROXY, refresh)
                    ModeChip("Upstream", AccountNetworkMode.PROXY, refresh)
                    ModeChip("Tunnel", AccountNetworkMode.TUNNEL, refresh)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (control.state == AccountNetworkState.Off) {
                        TextButton(onClick = {
                            control.switchOn()
                            syncNetwork(refresh)
                        }) { Text("Nyalakan", color = Amber) }
                    } else if (
                        control.state != AccountNetworkState.EmergencyDisconnected
                    ) {
                        TextButton(onClick = {
                            control.switchOff()
                            syncNetwork(refresh)
                        }) { Text("Matikan", color = Muted) }
                    }
                    TextButton(onClick = {
                        control.setAutoReconnect(!control.autoReconnect)
                        persistSettings()
                        refresh()
                    }) {
                        Text(
                            if (control.autoReconnect) {
                                "Auto-reconnect: ON"
                            } else {
                                "Auto-reconnect: OFF"
                            },
                            color = if (control.autoReconnect) Amber else Muted,
                            fontSize = 12.sp,
                        )
                    }
                    if (
                        control.state != AccountNetworkState.EmergencyDisconnected
                    ) {
                        TextButton(onClick = {
                            // Guard against accidental taps: emergency
                            // disconnect asks first (owner can disable
                            // the confirmation in Pengaturan).
                            if (confirmEmergency) {
                                confirmEmergencyDialog = true
                            } else {
                                doEmergencyDisconnect(refresh)
                            }
                        }) {
                            Text(
                                "Emergency Disconnect",
                                color = Danger,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }
        }
        if (confirmEmergencyDialog) {
            AlertDialog(
                onDismissRequest = { confirmEmergencyDialog = false },
                title = { Text("Putus darurat akun ini?") },
                text = {
                    Text(
                        "Halaman ${account.displayName} ditahan sampai kamu " +
                            "menekan Aktifkan lagi. Akun lain tidak terpengaruh."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmEmergencyDialog = false
                        doEmergencyDisconnect(refresh)
                    }) { Text("Putus darurat", color = Danger) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmEmergencyDialog = false }) {
                        Text("Batal")
                    }
                },
            )
        }
    }

    private fun doEmergencyDisconnect(refresh: () -> Unit) {
        control.emergencyDisconnect()
        persistSettings()
        stopForwarder(emergency = true)
        webView?.let { holdPage(it) }
        clearProxy { refresh() }
        refresh()
    }

    @Composable
    private fun ModeChip(
        label: String,
        mode: AccountNetworkMode,
        refresh: () -> Unit,
    ) {
        val selected = control.mode == mode &&
            control.state != AccountNetworkState.Off &&
            control.state != AccountNetworkState.EmergencyDisconnected
        Button(
            onClick = {
                control.selectMode(mode)
                syncNetwork(refresh)
            },
            colors = ButtonDefaults.buttonColors(
                containerColor = if (selected) Amber else Panel,
                contentColor = if (selected) Ink else Paper,
            ),
        ) { Text(label, fontSize = 13.sp) }
    }

    @Composable
    private fun BlockedMessage(text: String) {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = Paper)
        }
    }

    companion object {
        private const val EXTRA_ACCOUNT_ID = "account_id"
        private const val EXTRA_DISPLAY_NAME = "display_name"
        private const val EXTRA_TASK_LABEL = "task_label"
        private const val EXTRA_DELETE_PROFILE = "delete_profile"
        private const val EXTRA_INITIAL_MODE = "initial_mode"
        private const val EXTRA_PROXY_TYPE = "proxy_type"
        private const val EXTRA_PROXY_HOST = "proxy_host"
        private const val EXTRA_PROXY_PORT = "proxy_port"
        private const val EXTRA_PROXY_USERNAME = "proxy_username"
        private const val EXTRA_PROXY_REGION = "proxy_region"
        private const val EXTRA_LANE = "lane"
        private const val EXTRA_CARD_MODE = "card_mode"
        private const val EXTRA_CARD_ON = "card_on"
        private const val EXTRA_CARD_AUTO_RECONNECT = "card_auto_reconnect"
        private const val EXTRA_CARD_EMERGENCY = "card_emergency"
        private const val EXTRA_CARD_UPDATED_AT = "card_updated_at"
        private const val EXTRA_CONFIRM_EMERGENCY = "confirm_emergency"
        const val ACTION_CLOSE_SESSION = "id.vamos.agent.CLOSE_SESSION"

        private fun slotClass(accountId: String): Class<*> =
            if (BrowserSlots.slotFor(accountId) == 0) {
                AccountBrowserActivityA::class.java
            } else {
                AccountBrowserActivityB::class.java
            }

        /**
         * Open [account] in its pinned browser process. Only the redacted
         * proxy config crosses the intent — never a password.
         */
        fun openIntent(
            context: Context,
            account: MuseAccount,
            proxyConfig: ProxyConfig?,
            cardSettings: AccountNetworkSettings? = null,
            confirmEmergency: Boolean = true,
        ): Intent = Intent(context, slotClass(account.id)).apply {
            putExtra(EXTRA_CONFIRM_EMERGENCY, confirmEmergency)
            putExtra(EXTRA_ACCOUNT_ID, account.id)
            putExtra(EXTRA_DISPLAY_NAME, account.displayName)
            putExtra(EXTRA_TASK_LABEL, account.taskLabel)
            putExtra(
                EXTRA_INITIAL_MODE,
                if (proxyConfig != null) {
                    AccountNetworkMode.PROXY.name
                } else {
                    AccountNetworkMode.NORMAL.name
                },
            )
            if (cardSettings != null) {
                putExtra(EXTRA_LANE, cardSettings.lane)
                putExtra(EXTRA_CARD_MODE, cardSettings.mode.name)
                putExtra(EXTRA_CARD_ON, cardSettings.networkOn)
                putExtra(EXTRA_CARD_AUTO_RECONNECT, cardSettings.autoReconnect)
                putExtra(EXTRA_CARD_EMERGENCY, cardSettings.emergencyDisconnected)
                putExtra(EXTRA_CARD_UPDATED_AT, cardSettings.updatedAtMillis)
            }
            if (proxyConfig != null) {
                putExtra(EXTRA_PROXY_TYPE, proxyConfig.type.name)
                putExtra(EXTRA_PROXY_HOST, proxyConfig.host)
                putExtra(EXTRA_PROXY_PORT, proxyConfig.port)
                putExtra(EXTRA_PROXY_USERNAME, proxyConfig.username)
                putExtra(EXTRA_PROXY_REGION, proxyConfig.regionLabel)
            }
        }

        /**
         * Ask this account's browser screen (if open) to close. The
         * saved login session/profile is not touched.
         */
        fun closeSession(context: Context, account: MuseAccount) {
            context.sendBroadcast(
                Intent(ACTION_CLOSE_SESSION)
                    .setPackage(context.packageName)
                    .putExtra(EXTRA_ACCOUNT_ID, account.id)
            )
        }

        /** Delete the account's profile inside its own browser process. */
        fun deleteProfileIntent(context: Context, account: MuseAccount): Intent =
            Intent(context, slotClass(account.id)).apply {
                putExtra(EXTRA_ACCOUNT_ID, account.id)
                putExtra(EXTRA_DISPLAY_NAME, account.displayName)
                putExtra(EXTRA_DELETE_PROFILE, true)
            }

        private fun readCardSettings(
            intent: Intent,
            accountId: String,
        ): AccountNetworkSettings? {
            val modeName = intent.getStringExtra(EXTRA_CARD_MODE) ?: return null
            val mode = runCatching { AccountNetworkMode.valueOf(modeName) }
                .getOrNull() ?: return null
            return AccountNetworkSettings(
                accountId = accountId,
                mode = mode,
                networkOn = intent.getBooleanExtra(EXTRA_CARD_ON, true),
                autoReconnect =
                    intent.getBooleanExtra(EXTRA_CARD_AUTO_RECONNECT, true),
                emergencyDisconnected =
                    intent.getBooleanExtra(EXTRA_CARD_EMERGENCY, false),
                updatedAtMillis =
                    intent.getLongExtra(EXTRA_CARD_UPDATED_AT, 0L),
                lane = intent.getIntExtra(EXTRA_LANE, -1),
            ).takeIf { it.validate().isEmpty() }
        }

        private fun readProxyConfig(intent: Intent, accountId: String): ProxyConfig? {
            val host = intent.getStringExtra(EXTRA_PROXY_HOST) ?: return null
            val type = runCatching {
                ProxyType.valueOf(intent.getStringExtra(EXTRA_PROXY_TYPE) ?: "HTTP")
            }.getOrDefault(ProxyType.HTTP)
            val config = ProxyConfig(
                accountId = accountId,
                type = type,
                host = host,
                port = intent.getIntExtra(EXTRA_PROXY_PORT, type.defaultPort),
                username = intent.getStringExtra(EXTRA_PROXY_USERNAME) ?: "",
                regionLabel = intent.getStringExtra(EXTRA_PROXY_REGION) ?: "",
                password = null,
            )
            return config.takeIf { it.validate().isEmpty() }
        }
    }
}
