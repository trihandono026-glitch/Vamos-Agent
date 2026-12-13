package id.vamos.agent

import android.Manifest
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.indication
import androidx.compose.material3.ripple
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import id.vamos.agent.browser.AccountBrowserActivity
import id.vamos.agent.network.AccountLanes
import id.vamos.agent.network.AccountNetworkCardStore
import id.vamos.agent.network.AccountNetworkMode
import id.vamos.agent.network.AccountNetworkSettings
import id.vamos.agent.network.NetworkManager
import id.vamos.agent.network.NetworkStore
import id.vamos.agent.network.NetworkSupervisorService
import id.vamos.agent.network.ProxyConfig
import id.vamos.agent.network.ProxyType
import id.vamos.agent.network.VamosVpn
import id.vamos.agent.network.freshAccountNetworkSettings
import id.vamos.agent.network.toRoute
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.security.MessageDigest
import java.security.SecureRandom
import android.util.Base64

/* Vamos — terang, ringkas, padat. 4 tab: Akun, Monitor, VPN, Atur. */

private val Bg = Color(0xFFE9EEF6)
private val Card = Color.White
private val Edge = Color(0xFFD9E2EF)
private val Ink = Color(0xFF162033)
private val Muted = Color(0xFF68778D)
private val Amber = Color(0xFFF5A623)
private val AmberSoft = Color(0xFFFFF1D6)
private val Danger = Color(0xFFD64541)
private val OkGreen = Color(0xFF2E9E63)

private data class VamosTheme(val name: String, val from: Color, val to: Color)
private val VamosThemes = listOf(
    VamosTheme("Amber", Color(0xFFF5A623), Color(0xFFD97B3F)),
    VamosTheme("Tembaga", Color(0xFFD97B3F), Color(0xFFB8542A)),
    VamosTheme("Bata", Color(0xFFC0504A), Color(0xFF9E3B3B)),
    VamosTheme("Ungu", Color(0xFF7C5CBF), Color(0xFF5B4396)),
    VamosTheme("Olive", Color(0xFF93A83B), Color(0xFF6E8028)),
    VamosTheme("Toska", Color(0xFF2A8A96), Color(0xFF1D6B74)),
)
private fun themeFor(a: MuseAccount) = VamosThemes[Math.floorMod(a.colorTheme, VamosThemes.size)]
private val AvatarSymbols = listOf("", "★", "✦", "◆", "▲", "●", "V", "⚡")

private enum class Tab(val label: String, val icon: TabIconKind) {
    AKUN("Akun", TabIconKind.GRID),
    MONITOR("Monitor", TabIconKind.PULSE), VPN("VPN", TabIconKind.SHIELD),
    ATUR("Atur", TabIconKind.GEAR),
}
private enum class AccountFilter(val label: String) { SEMUA("Semua"), AKTIF("Aktif"), BARU("Baru") }

/** Preferensi UI lokal: tampilan dan pilihan VPN. */
private class UiPrefs(context: Context) {
    private val p = context.getSharedPreferences("vamos_ui", Context.MODE_PRIVATE)
    var grid: Boolean
        get() = p.getBoolean("grid", true)
        set(v) = p.edit().putBoolean("grid", v).apply()
    var vpnOn: Boolean
        get() = p.getBoolean("vpn_on", false)
        set(v) = p.edit().putBoolean("vpn_on", v).apply()
    var vpnServer: String
        get() = p.getString("vpn_server", "Server Tercepat") ?: "Server Tercepat"
        set(v) = p.edit().putString("vpn_server", v).apply()
    var vpnAccounts: Set<String>
        get() = p.getStringSet("vpn_accounts", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("vpn_accounts", v).apply()
    var autoApproveAccounts: Set<String>
        get() = p.getStringSet("auto_approve_accounts", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("auto_approve_accounts", v).apply()
    var notifOn: Boolean
        get() = p.getBoolean("notif_on", true)
        set(v) = p.edit().putBoolean("notif_on", v).apply()
    var autoUpdate: Boolean
        get() = p.getBoolean("auto_update", true)
        set(v) = p.edit().putBoolean("auto_update", v).apply()
    var fingerprintOn: Boolean
        get() = p.getBoolean("fingerprint_on", false)
        set(v) = p.edit().putBoolean("fingerprint_on", v).apply()
    var pinSalt: String
        get() = p.getString("pin_salt", "") ?: ""
        set(v) = p.edit().putString("pin_salt", v).apply()
    var pinHash: String
        get() = p.getString("pin_hash", "") ?: ""
        set(v) = p.edit().putString("pin_hash", v).apply()

}


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Amber, background = Bg, surface = Card,
                    onBackground = Ink, onSurface = Ink, onPrimary = Ink,
                )
            ) { Surface(Modifier.fillMaxSize(), color = Bg) { VamosApp() } }
        }
    }
}

@Composable
private fun VamosApp() {
    val context = LocalContext.current
    val store = remember { AccountStore(context) }
    val activityStore = remember { ActivityStore(context) }
    val appSettings = remember { AppSettingsStore(context) }
    val ui = remember { UiPrefs(context) }
    var accounts by remember { mutableStateOf(store.load()) }
    var tab by remember { mutableStateOf(Tab.AKUN) }
    var filter by remember { mutableStateOf(AccountFilter.SEMUA) }
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MuseAccount?>(null) }
    var popup by remember { mutableStateOf<MuseAccount?>(null) }
    var deleting by remember { mutableStateOf<MuseAccount?>(null) }
    var resetting by remember { mutableStateOf<MuseAccount?>(null) }
    var confirmEmergency by remember { mutableStateOf(appSettings.confirmEmergency) }
    var openAfterAdd by remember { mutableStateOf(appSettings.openAfterAdd) }
    var grid by remember { mutableStateOf(ui.grid) }
    var vpnOn by remember { mutableStateOf(ui.vpnOn) }
    var vpnServer by remember { mutableStateOf(ui.vpnServer) }
    var vpnAccounts by remember { mutableStateOf(ui.vpnAccounts) }
    var autoApprove by remember { mutableStateOf(ui.autoApproveAccounts) }
    var vpnState by remember { mutableStateOf(VamosVpn.state) }
    var vpnExitIp by remember { mutableStateOf(VamosVpn.exitIp) }
    var vpnDetail by remember { mutableStateOf(VamosVpn.detail) }
    var autoUpdate by remember { mutableStateOf(ui.autoUpdate) }
    // Quota is written by the browser process; tick so cards/Monitor pick
    // it up on their own after login, no manual close/reopen.
    var quotaTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(5_000); quotaTick++ }
    }
    @Suppress("UNUSED_EXPRESSION") quotaTick
    var updateNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        VamosVpn.setListener { st, ip, det ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                vpnState = st; vpnExitIp = ip; vpnDetail = det
            }
        }
        // Prewarm from app open when any account is ticked: bootstrap
        // runs while the owner is still looking at the account list,
        // so opening a ticked account finds the tunnel already up.
        if ((vpnOn || vpnAccounts.isNotEmpty()) &&
            VamosVpn.state == VamosVpn.State.OFF) {
            vpnOn = true; ui.vpnOn = true
            VamosVpn.start(context, vpnServer)
        }
        if (autoUpdate) checkForUpdate(context) { updateNote = it }
    }
    val networkStore = remember { NetworkStore(context) }
    val networkManager = remember { NetworkManager().also { it.restoreConfigs(networkStore.load()) } }
    val cardStore = remember { AccountNetworkCardStore(context) }
    var cardSettings by remember { mutableStateOf(cardStore.loadAll()) }
    val notifPerm = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }

    fun settingsFor(account: MuseAccount, index: Int): AccountNetworkSettings {
        val lane = AccountLanes.laneForIndex(index)
        return (cardSettings[account.id] ?: freshAccountNetworkSettings(
            account.id, lane, account.createdAtMillis)).copy(lane = lane)
    }
    fun indexOf(a: MuseAccount) = accounts.indexOfFirst { it.id == a.id }.coerceAtLeast(0)
    fun persist(next: List<MuseAccount>) { accounts = next; store.save(next) }

    fun applyCardSettings(next: AccountNetworkSettings, account: MuseAccount) {
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        cardStore.save(stamped)
        cardSettings = cardSettings + (account.id to stamped)
        val active = stamped.networkOn && !stamped.emergencyDisconnected &&
            (stamped.mode == AccountNetworkMode.LOCAL_PROXY ||
                stamped.mode == AccountNetworkMode.PROXY)
        if (active) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
            NetworkSupervisorService.start(context, account.id, account.displayName,
                stamped.lane,
                if (stamped.mode == AccountNetworkMode.PROXY)
                    networkManager.configFor(account.id)?.redacted() else null,
                stamped.autoReconnect)
        } else NetworkSupervisorService.stop(context, account.id, stamped.emergencyDisconnected)
    }

    // Prewarm: opening the VPN tab starts the tunnel right away when an
    // account is ticked, so by the time power is tapped (or an account
    // opened) bootstrap is already done instead of starting from zero.
    LaunchedEffect(tab) {
        if (tab == Tab.VPN && !vpnOn && vpnAccounts.isNotEmpty() &&
            VamosVpn.state == VamosVpn.State.OFF
        ) {
            vpnOn = true; ui.vpnOn = true
            VamosVpn.start(context, vpnServer)
        }
    }
    LaunchedEffect(Unit) {
        accounts.forEachIndexed { index, account ->
            val s = settingsFor(account, index)
            if (s.networkOn && !s.emergencyDisconnected &&
                (s.mode == AccountNetworkMode.LOCAL_PROXY || s.mode == AccountNetworkMode.PROXY)
            ) NetworkSupervisorService.start(context, account.id, account.displayName, s.lane,
                if (s.mode == AccountNetworkMode.PROXY)
                    networkManager.configFor(account.id)?.redacted() else null, s.autoReconnect)
        }
    }

    fun openAccount(account: MuseAccount) {
        val now = System.currentTimeMillis()
        activityStore.recordOpen(account.id, now)
        val updated = account.copy(lastOpenedAtMillis = now)
        persist(accounts.map { if (it.id == account.id) updated else it })
        popup = null
        val useVpn = vpnOn && account.id in vpnAccounts
        if (useVpn && VamosVpn.state == VamosVpn.State.OFF) {
            VamosVpn.start(context, vpnServer)
        }
        val baseSettings = settingsFor(account, indexOf(account))
        val openSettings = if (useVpn) baseSettings.copy(
            mode = AccountNetworkMode.PROXY, networkOn = true,
            emergencyDisconnected = false,
            updatedAtMillis = System.currentTimeMillis(),
        ) else baseSettings.copy(
            mode = AccountNetworkMode.NORMAL, networkOn = true,
            emergencyDisconnected = false,
            updatedAtMillis = System.currentTimeMillis(),
        )
        cardStore.save(openSettings)
        cardSettings = cardSettings + (account.id to openSettings)
        context.startActivity(AccountBrowserActivity.openIntent(context, updated,
            if (useVpn) ProxyConfig(
                accountId = account.id, type = ProxyType.SOCKS,
                host = "127.0.0.1", port = VamosVpn.SOCKS_PORT,
                regionLabel = vpnServer,
            ) else null,
            openSettings, confirmEmergency = confirmEmergency))
    }

    fun createAccount(name: String, task: String, avatar: String, theme: Int, openAfter: Boolean) {
        val now = System.currentTimeMillis()
        val account = MuseAccount.new(name, task, now, avatar, theme)
        val next = accounts + account
        persist(next)
        val fresh = freshAccountNetworkSettings(account.id,
            AccountLanes.laneForIndex(next.size - 1), now)
        cardStore.save(fresh)
        cardSettings = cardSettings + (account.id to fresh)
        showAdd = false
        if (openAfter) openAccount(account)
    }

    fun deleteAccount(account: MuseAccount) {
        context.startActivity(AccountBrowserActivity.deleteProfileIntent(context, account))
        networkManager.clearConfig(account.id)
        networkStore.save(networkManager)
        cardStore.remove(account.id)
        cardSettings = cardSettings - account.id
        activityStore.remove(account.id)
        NetworkSupervisorService.stop(context, account.id)
        persist(accounts.filterNot { it.id == account.id })
        deleting = null; popup = null
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 12 })
                        .togetherWith(fadeOut(tween(160)))
                },
                label = "tab",
            ) { currentTab ->
            when (currentTab) {
                Tab.AKUN -> AccountsScreen(accounts, filter, { filter = it }, grid,
                    onGrid = { grid = it; ui.grid = it },
                    settingsFor = { settingsFor(it, indexOf(it)) },
                    onOpen = { openAccount(it) }, onPopup = { popup = it },
                    onAdd = { showAdd = true },
                    vpnOn = vpnOn, vpnServer = vpnServer,
                    vpnState = vpnState, vpnDetail = vpnDetail,
                    vpnExitIp = vpnExitIp,
                    onVpnToggle = { on ->
                        vpnOn = on; ui.vpnOn = on
                        if (on) VamosVpn.start(context, vpnServer)
                        else VamosVpn.stop(context)
                    })
                Tab.MONITOR -> MonitorScreen(accounts, activityStore,
                    settingsFor = { settingsFor(it, indexOf(it)) },
                    onOpen = { openAccount(it) },
                    onCloseSession = { AccountBrowserActivity.closeSession(context, it) },
                    onReset = { resetting = it })
                Tab.VPN -> VpnScreen(accounts, vpnOn, vpnServer, vpnAccounts,
                    vpnState, vpnExitIp, vpnDetail,
                    onPower = { on ->
                        vpnOn = on; ui.vpnOn = on
                        if (on) VamosVpn.start(context, vpnServer)
                        else VamosVpn.stop(context)
                    },
                    onServer = { name ->
                        vpnServer = name; ui.vpnServer = name
                        if (vpnOn) VamosVpn.switchCountry(context, name)
                    },
                    onToggleAccount = { id, on ->
                        vpnAccounts = if (on) vpnAccounts + id else vpnAccounts - id
                        ui.vpnAccounts = vpnAccounts
                    })
                Tab.ATUR -> SettingsScreen(
                    updateNote = updateNote,
                    onCheckUpdate = { checkForUpdate(context) { updateNote = it } },
                )
            }
            }
        }
        BottomNav(tab) { tab = it }
    }

    if (showAdd) AccountSheet("Tambah akun", null, accounts.size, openAfterAdd,
        onDismiss = { showAdd = false },
        onConfirm = { n, t, a, th, o -> createAccount(n, t, a, th, o) })

    editing?.let { account ->
        AccountSheet("Ubah akun", account, account.colorTheme, false,
            onDismiss = { editing = null },
            onConfirm = { n, t, a, th, _ ->
                val updated = account.copy(displayName = n, taskLabel = t,
                    avatarSymbol = a, colorTheme = th)
                persist(accounts.map { if (it.id == account.id) updated else it })
                popup = updated; editing = null
            })
    }

    popup?.let { account ->
        AccountPopup(account, account.id in vpnAccounts && vpnOn,
            autoApprove = account.id in autoApprove,
            onAutoApprove = { on ->
                autoApprove = if (on) autoApprove + account.id
                    else autoApprove - account.id
                ui.autoApproveAccounts = autoApprove
            },
            onDismiss = { popup = null }, onOpen = { openAccount(account) },
            onEdit = { editing = account }, onReset = { resetting = account },
            onDelete = { deleting = account })
    }

    deleting?.let { account ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("Hapus ${account.displayName}?") },
            text = { Text("Profil & sesi di perangkat ini dihapus.") },
            confirmButton = { TextButton(onClick = { deleteAccount(account) }) {
                Text("Hapus", color = Danger) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Batal") } })
    }
    resetting?.let { account ->
        AlertDialog(onDismissRequest = { resetting = null },
            title = { Text("Reset sesi ${account.displayName}?") },
            text = { Text("Login tersimpan dihapus, kartu tetap ada.") },
            confirmButton = { TextButton(onClick = {
                context.startActivity(
                    AccountBrowserActivity.deleteProfileIntent(context, account))
                resetting = null; popup = null
            }) { Text("Reset", color = Danger) } },
            dismissButton = { TextButton(onClick = { resetting = null }) { Text("Batal") } })
    }
}

// ------------------------------------------------------------------ umum

@Composable
private fun Header(title: String, sub: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black,
            modifier = Modifier.weight(1f))
        if (sub.isNotBlank()) Text(sub, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun PanelBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth()
        .shadow(3.dp, RoundedCornerShape(18.dp), clip = false)
        .clip(RoundedCornerShape(18.dp)).background(Card)
        .border(1.dp, Edge, RoundedCornerShape(18.dp)).padding(16.dp)) { content() }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(999.dp))
        .background(if (selected) Amber else Card)
        .border(1.dp, if (selected) Amber else Edge, RoundedCornerShape(999.dp))
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, color = Ink, fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}

@Composable
private fun AvatarBadge(account: MuseAccount, size: Int, fontSize: Int) {
    val t = themeFor(account)
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size / 3).dp))
        .background(Brush.linearGradient(listOf(t.from, t.to))),
        contentAlignment = Alignment.Center) {
        Text(account.avatarText, color = Color.White, fontSize = fontSize.sp,
            fontWeight = FontWeight.Black)
    }
}

private fun statusLabel(a: MuseAccount, s: AccountNetworkSettings) = when {
    s.emergencyDisconnected || !s.networkOn -> "ditahan"
    a.lastOpenedAtMillis == 0L -> "baru"
    else -> "siap"
}

/** Kartu besar: sisa Weekly % + Extra sisa token akun terakhir dibuka. */
@Composable
private fun HeroQuotaCard(account: MuseAccount, onOpen: () -> Unit) {
    val context = LocalContext.current
    val quota = QuotaStore(context).load(account.id)
    val t = themeFor(account)
    Column(Modifier.fillMaxWidth()
        .shadow(6.dp, RoundedCornerShape(22.dp), clip = false)
        .clip(RoundedCornerShape(22.dp))
        .background(Brush.linearGradient(listOf(t.from, t.to)))
        .clickable(onClick = onOpen).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBadge(account, 44, 18); Spacer(Modifier.width(10.dp))
            Text(account.displayName, color = Color.White, fontSize = 17.sp,
                fontWeight = FontWeight.Black, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("Weekly", color = Color.White.copy(alpha = 0.85f),
                fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        val sisa = quota?.weeklyRemainingPercent
        if (sisa != null) {
            Text("Sisa $sisa%",
                color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black)
            Box(Modifier.fillMaxWidth().height(7.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color.White.copy(alpha = 0.35f))) {
                Box(Modifier
                    .fillMaxWidth(sisa / 100f)
                    .height(7.dp).clip(RoundedCornerShape(4.dp))
                    .background(Color.White))
            }
            Text(buildString {
                append("Extra sisa ")
                append(quota.additionalBalanceTokens?.let {
                    "${formatTokens(it)} token" }
                    ?: quota.additionalLeftText.ifBlank { "—" })
                if (quota.weeklyResetText.isNotBlank())
                    append(" · reset ${quota.weeklyResetText}")
            }, color = Color.White.copy(alpha = 0.92f), fontSize = 13.sp,
                fontWeight = FontWeight.Bold)
        } else {
            Text("Sisa —%", color = Color.White, fontSize = 40.sp,
                fontWeight = FontWeight.Black)
            Text("Ketuk untuk buka akun, kuota terbaca otomatis",
                color = Color.White.copy(alpha = 0.92f), fontSize = 13.sp)
        }
    }
}

@Composable
private fun QuotaLine(accountId: String) {
    val context = LocalContext.current
    val quota = quotaStateFor(context, accountId)
    Column {
        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
            .background(Edge)) {
            if (quota is QuotaState.Known)
                Box(Modifier.fillMaxWidth(((quota.weeklyRemainingPercent ?: 0).coerceIn(0,100))/100f).height(3.dp).background(if ((quota.weeklyRemainingPercent ?: 100) <= 0) Danger else Amber))
        }
        Spacer(Modifier.height(3.dp))
        Text(when (quota) {
            QuotaState.Unavailable -> "Sisa —% · Weekly"
            is QuotaState.Known -> quota.label
        }, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BottomNav(tab: Tab, onTab: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Card).border(1.dp, Edge)
        .padding(horizontal = 6.dp, vertical = 8.dp)) {
        Tab.entries.forEach { t ->
            val sel = t == tab
            Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .background(if (sel) AmberSoft else Color.Transparent)
                .clickable { onTab(t) }.padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                TabIcon(t.icon, if (sel) Ink else Muted, Modifier.size(25.dp))
                Text(t.label, color = if (sel) Ink else Muted, fontSize = 12.sp,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

// ------------------------------------------------------------------ Akun

@Composable
private fun AccountsScreen(
    accounts: List<MuseAccount>, filter: AccountFilter, onFilter: (AccountFilter) -> Unit,
    grid: Boolean, onGrid: (Boolean) -> Unit,
    settingsFor: (MuseAccount) -> AccountNetworkSettings,
    onOpen: (MuseAccount) -> Unit, onPopup: (MuseAccount) -> Unit, onAdd: () -> Unit,
    vpnOn: Boolean, vpnServer: String, vpnState: VamosVpn.State,
    vpnDetail: String, vpnExitIp: String?, onVpnToggle: (Boolean) -> Unit,
) {
    val now = System.currentTimeMillis()
    val filtered = when (filter) {
        AccountFilter.SEMUA -> accounts
        AccountFilter.AKTIF -> accounts.filter { it.lastOpenedAtMillis > 0L }
            .sortedByDescending { it.lastOpenedAtMillis }
        AccountFilter.BARU -> accounts.filter {
            now - it.createdAtMillis < 7L * 24 * 60 * 60 * 1000
        }.sortedByDescending { it.createdAtMillis }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Spacer(Modifier.height(10.dp)); Header("Vamos", "${accounts.size} akun") }
            // VPN sambungkan/putuskan langsung di beranda.
            item {
                PanelBox {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TabIcon(TabIconKind.SHIELD, if (vpnOn) Amber else Muted, Modifier.size(26.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Vamos VPN · $vpnServer", color = Ink,
                                fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(when {
                                !vpnOn -> "mati"
                                vpnState == VamosVpn.State.CONNECTED ->
                                    "terhubung" + (vpnExitIp?.let { " · $it" } ?: "")
                                vpnDetail.isNotBlank() -> vpnDetail
                                else -> "menghubungkan…"
                            }, color = Muted, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Button(onClick = { onVpnToggle(!vpnOn) },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (vpnOn) Edge else Amber,
                                contentColor = Ink)) {
                            Text(if (vpnOn) "Putuskan" else "Sambungkan",
                                fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
            // Kartu besar akun terakhir dibuka: Sisa % Weekly + Extra.
            accounts.maxByOrNull { it.lastOpenedAtMillis }
                ?.takeIf { accounts.isNotEmpty() }?.let { hero ->
                    item { HeroQuotaCard(hero) { onOpen(hero) } }
                }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AccountFilter.entries.forEach {
                        Chip(it.label, filter == it) { onFilter(it) }
                    }
                    Spacer(Modifier.weight(1f))
                    Chip("Grid", grid) { onGrid(true) }
                    Chip("Daftar", !grid) { onGrid(false) }
                }
            }
            if (accounts.isEmpty()) item {
                PanelBox { Text("Belum ada akun. Ketuk + untuk tambah.",
                    color = Muted, fontSize = 13.sp) }
            } else if (filtered.isEmpty()) item {
                Text("Kosong di filter ini.", color = Muted, fontSize = 13.sp)
            }
            if (grid) {
                items(filtered.chunked(2)) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { a ->
                            Box(Modifier.weight(1f)) {
                                AccountCard(a, settingsFor(a), true,
                                    { onOpen(a) }, { onPopup(a) })
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else {
                items(filtered, key = { it.id }) { a ->
                    AccountCard(a, settingsFor(a), false, { onOpen(a) }, { onPopup(a) })
                }
            }
            item { Spacer(Modifier.height(64.dp)) }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(18.dp).size(60.dp)
            .clip(CircleShape).background(Amber).clickable(onClick = onAdd),
            contentAlignment = Alignment.Center) {
            Text("+", color = Ink, fontSize = 32.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun AccountCard(
    account: MuseAccount, settings: AccountNetworkSettings, compact: Boolean,
    onOpen: () -> Unit, onPopup: () -> Unit,
) {
    val t = themeFor(account)
    Column(Modifier.fillMaxWidth()
        .shadow(4.dp, RoundedCornerShape(20.dp), clip = false)
        .clip(RoundedCornerShape(20.dp))
        .background(Brush.linearGradient(
            listOf(Card, t.from.copy(alpha = 0.16f))))
        .border(1.dp, Edge, RoundedCornerShape(20.dp))
        .clickable(onClick = onOpen).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBadge(account, if (compact) 48 else 54, 21)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(account.displayName, color = Ink, fontSize = 17.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(when {
                        settings.emergencyDisconnected -> Danger
                        !settings.networkOn -> Muted
                        account.lastOpenedAtMillis > 0L -> OkGreen
                        else -> Amber
                    }))
                    Spacer(Modifier.width(5.dp))
                    Text(statusLabel(account, settings), color = Muted, fontSize = 13.sp)
                }
            }
            Text("•••", color = Muted, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(onClick = onPopup).padding(4.dp))
        }
        if (account.taskLabel.isNotBlank())
            Text(account.taskLabel, color = Muted, fontSize = 11.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        QuotaLine(account.id)
    }
}

// ------------------------------------------------------------------- VPN

private val VpnCountries = listOf(
    null to "Server Tercepat", "🇸🇬" to "Singapura", "🇯🇵" to "Jepang",
    "🇺🇸" to "AS", "🇨🇦" to "Kanada", "🇳🇱" to "Belanda", "🇨🇭" to "Swiss",
    "🇳🇴" to "Norwegia", "🇵🇱" to "Polandia", "🇷🇴" to "Rumania", "🇲🇽" to "Meksiko",
)

@Composable
private fun VpnScreen(
    accounts: List<MuseAccount>, on: Boolean, server: String,
    vpnAccounts: Set<String>, vpnState: VamosVpn.State, exitIp: String?,
    vpnDetail: String,
    onPower: (Boolean) -> Unit,
    onServer: (String) -> Unit, onToggleAccount: (String, Boolean) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Spacer(Modifier.height(10.dp)); Header("Vamos VPN") }
        item {
            PanelBox {
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(72.dp).clip(CircleShape)
                        .background(if (on) Amber else Bg)
                        .border(1.dp, if (on) Amber else Edge, CircleShape)
                        .clickable { onPower(!on) }, contentAlignment = Alignment.Center) {
                        PowerIcon(if (on) Ink else Muted, Modifier.size(34.dp))
                    }
                    Text(when {
                        !on -> "mati"
                        vpnDetail.isNotBlank() -> vpnDetail
                        vpnState == VamosVpn.State.CONNECTED -> "terhubung"
                        vpnState == VamosVpn.State.FAILED -> "gagal — ketuk untuk coba lagi"
                        else -> "menghubungkan…"
                    }, color = if (on && vpnState == VamosVpn.State.CONNECTED)
                        OkGreen else Muted, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("IP keluar", color = Muted, fontSize = 11.sp)
                            Text(if (on) exitIp ?: "—" else "—", color = Ink,
                                fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Server tujuan", color = Muted, fontSize = 11.sp)
                            Text(server, color = Ink, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item {
            PanelBox {
                Column {
                    VpnCountries.forEach { (flag, name) ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (server == name) AmberSoft else Color.Transparent)
                            .clickable { onServer(name) }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (flag == null) BoltIcon(Amber, Modifier.size(18.dp))
                            else Text(flag, fontSize = 16.sp)
                            Spacer(Modifier.width(10.dp))
                            Text(name, color = Ink, fontSize = 14.sp,
                                fontWeight = if (server == name) FontWeight.Bold
                                    else FontWeight.Normal,
                                modifier = Modifier.weight(1f))
                            if (server == name) CheckIcon(Ink, Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
        if (accounts.isNotEmpty()) item {
            PanelBox {
                Column {
                    accounts.forEach { a ->
                        Row(Modifier.fillMaxWidth()
                            .clickable { onToggleAccount(a.id, a.id !in vpnAccounts) }
                            .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            AvatarBadge(a, 30, 13)
                            Spacer(Modifier.width(9.dp))
                            Text(a.displayName, color = Ink, fontSize = 14.sp,
                                modifier = Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Checkbox(a.id in vpnAccounts,
                                { onToggleAccount(a.id, it) },
                                colors = CheckboxDefaults.colors(checkedColor = Amber,
                                    checkmarkColor = Ink))
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

// --------------------------------------------------------------- Monitor

@Composable
private fun MonitorScreen(
    accounts: List<MuseAccount>, activityStore: ActivityStore,
    settingsFor: (MuseAccount) -> AccountNetworkSettings,
    onOpen: (MuseAccount) -> Unit, onCloseSession: (MuseAccount) -> Unit,
    onReset: (MuseAccount) -> Unit,
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableStateOf(0) }
    var pingMs by remember { mutableStateOf<Long?>(null) }

    fun measurePing() {
        Thread {
            val result = runCatching {
                val start = System.nanoTime()
                val conn = URL("https://muse.ai").openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.requestMethod = "HEAD"; conn.instanceFollowRedirects = false
                val code = conn.responseCode; conn.disconnect()
                if (code <= 0) error("tidak ada respons")
                (System.nanoTime() - start) / 1_000_000
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                pingMs = result.getOrNull()
            }
        }.start()
    }
    LaunchedEffect(Unit) {
        measurePing()
        while (true) {
            kotlinx.coroutines.delay(15_000)
            refreshTick++
        }
    }
    val monitor = remember(refreshTick, accounts.size) {
        readMonitor(context, activeWebViews = 0, profileCount = accounts.size)
    }
    @Suppress("UNUSED_EXPRESSION") refreshTick

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Spacer(Modifier.height(10.dp)); Header("Monitor", "${accounts.size} akun") }
        item {
            PanelBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ping ${pingMs?.let { "$it ms" } ?: "—"}",
                        color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f))
                    Text("RAM ${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB · HP ${monitor.deviceRamUsedPercent}%",
                        color = Muted, fontSize = 12.sp)
                    TextButton(onClick = {
                        accounts.forEach { onCloseSession(it) }
                        System.gc(); refreshTick++
                    }) { Text("Bebaskan", color = Ink, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold) }
                }
            }
        }
        // Ringkasan performa & kuota semua akun.
        item {
            val quotas = accounts.mapNotNull { QuotaStore(context).load(it.id) }
            val used = quotas.mapNotNull { it.weeklyUsedPercent }
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Kuota semua akun", color = Ink, fontSize = 15.sp,
                                fontWeight = FontWeight.Black)
                            Text(if (used.isEmpty())
                                "Belum ada kuota terbaca"
                                else "Rata-rata terpakai ${used.average().toInt()}% · " +
                                    "${used.size} dari ${accounts.size} akun terbaca",
                                color = Muted, fontSize = 12.sp)
                        }
                        Button(onClick = {
                            // Kuota hanya bisa dibaca dari sesi login tiap
                            // akun, jadi Cek membuka akun yang paling lama
                            // belum dicek; ulangi untuk akun berikutnya.
                            val target = accounts.minByOrNull {
                                QuotaStore(context).load(it.id)?.syncedAtMillis ?: 0L
                            }
                            if (target != null) onOpen(target)
                        }, enabled = accounts.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Ink)) {
                            Text("Cek token semua", fontWeight = FontWeight.Bold,
                                fontSize = 13.sp)
                        }
                    }
                    if (used.isNotEmpty()) QuotaBar(used.average().toInt())
                }
            }
        }
        // Sesi & RAM
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Sesi & RAM", color = Ink, fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            accounts.forEach { onCloseSession(it) }
                            System.gc(); refreshTick++
                        }) { Text("Bebaskan RAM", color = Ink, fontSize = 12.sp,
                            fontWeight = FontWeight.Bold) }
                    }
                    Text("RAM aplikasi ${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB · " +
                        "RAM HP ${monitor.deviceRamUsedPercent}% · ${accounts.size} profil terisolasi",
                        color = Muted, fontSize = 12.sp)
                    QuotaBar(monitor.deviceRamUsedPercent)
                    accounts.forEach { a ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AvatarBadge(a, 28, 12); Spacer(Modifier.width(8.dp))
                            Text(a.displayName, color = Ink, fontSize = 13.sp,
                                modifier = Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(if (a.lastOpenedAtMillis > 0L)
                                "sesi tersimpan · ${formatTime(a.lastOpenedAtMillis)}"
                                else "belum dibuka",
                                color = Muted, fontSize = 11.sp)
                            TextButton(onClick = { onCloseSession(a) }) {
                                Text("Tutup", color = Muted, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        if (accounts.isEmpty()) item {
            Text("Belum ada akun.", color = Muted, fontSize = 13.sp)
        }
        items(accounts, key = { it.id }) { a ->
            val quota = QuotaStore(context).load(a.id)
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarBadge(a, 34, 15); Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.displayName, color = Ink, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(statusLabel(a, settingsFor(a)) +
                                if (quota != null && quota.syncedAtMillis > 0)
                                    " · dicek ${formatTime(quota.syncedAtMillis)}" else "",
                                color = Muted, fontSize = 11.sp)
                        }
                    }
                    if (quota == null) {
                        Text(QuotaStore(context).loadError(a.id)
                            ?: "Kuota belum terbaca — buka akun dan login dulu.",
                            color = Muted, fontSize = 12.sp)
                    } else {
                        // Wording mirrors muse.ai's own usage panel
                        // exactly (awang's screenshot): "Paket gratis /
                        // 100% digunakan / Batas mingguan diatur ulang
                        // pada 14 Des / Token tambahan / 1% digunakan
                        // (sisa 14 M token) / Tidak pernah kedaluwarsa".
                        quota.weeklyUsedPercent?.let { used ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(quota.planName.ifBlank { "Paket gratis" },
                                    color = Ink, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Text("$used% digunakan", color = Ink,
                                    fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            if (quota.weeklyResetText.isNotBlank()) Text(
                                "Batas mingguan diatur ulang pada " +
                                    quota.weeklyResetText,
                                color = Muted, fontSize = 12.sp)
                            QuotaBar(used)
                        }
                        if (quota.additionalUsedPercent != null ||
                            quota.additionalBalanceTokens != null ||
                            quota.additionalLeftText.isNotBlank()) {
                            Row(Modifier.fillMaxWidth()) {
                                Text("Token tambahan", color = Ink,
                                    fontSize = 13.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Text(buildString {
                                    quota.additionalUsedPercent?.let {
                                        append("$it% digunakan") }
                                    val sisa = quota.additionalBalanceTokens?.let {
                                        "sisa ${formatTokens(it)} token" }
                                        ?: quota.additionalLeftText
                                            .takeIf { it.isNotBlank() }
                                    if (sisa != null) append(" ($sisa)")
                                }, color = Ink, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold)
                            }
                            if (quota.additionalPermanent) Text(
                                "Tidak pernah kedaluwarsa",
                                color = Muted, fontSize = 12.sp)
                            quota.additionalUsedPercent?.let { QuotaBar(it) }
                        }
                    }
                    Row {
                        TextButton(onClick = { onOpen(a) }) {
                            Text("Cek", color = Ink, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { onOpen(a) }) {
                            Text("Buka", color = Muted, fontSize = 12.sp) }
                        TextButton(onClick = { onCloseSession(a) }) {
                            Text("Tutup tab", color = Muted, fontSize = 12.sp) }
                        TextButton(onClick = { onReset(a) }) {
                            Text("Reset sesi", color = Danger, fontSize = 12.sp) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
/** Bar fills by USED percent, like muse.ai's own usage panel. */
private fun QuotaBar(usedPercent: Int) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
        .background(Edge)) {
        Box(Modifier.fillMaxWidth(usedPercent.coerceIn(0, 100) / 100f)
            .height(5.dp).clip(RoundedCornerShape(3.dp))
            .background(if (usedPercent >= 100) Danger else Amber))
    }
}

// ------------------------------------------------------------------ Atur

@Composable
private fun SettingsScreen(
    updateNote: String?, onCheckUpdate: () -> Unit,
) {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "—"
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Spacer(Modifier.height(10.dp)); Header("Atur") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("VamosGT", color = Ink, fontSize = 14.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("versi $version", color = Muted, fontSize = 12.sp)
                    }
                    Button(onClick = onCheckUpdate, Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink)) {
                        Text("Cek update", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    updateNote?.let { Text(it, color = Muted, fontSize = 12.sp) }
                }
            }
        }
        item {
            // Kritik & Saran: ringkas, kirim langsung dari aplikasi.
            var feedback by remember { mutableStateOf("") }
            var sent by remember { mutableStateOf(false) }
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Kritik & Saran", color = Ink, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold)
                    OutlinedTextField(feedback, { feedback = it; sent = false },
                        placeholder = { Text("Tulis masukanmu…") },
                        modifier = Modifier.fillMaxWidth().height(96.dp),
                        shape = RoundedCornerShape(10.dp))
                    Button(
                        onClick = {
                            val body = feedback.trim() +
                                "\n\n— VamosGT versi $version"
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_SENDTO,
                                android.net.Uri.parse("mailto:trihandono026@gmail.com"),
                            ).putExtra(android.content.Intent.EXTRA_SUBJECT,
                                "Kritik & Saran VamosGT")
                                .putExtra(android.content.Intent.EXTRA_TEXT, body)
                            val ok = runCatching {
                                context.startActivity(intent)
                            }.isSuccess
                            if (!ok) runCatching {
                                context.startActivity(android.content.Intent.createChooser(
                                    android.content.Intent(android.content.Intent.ACTION_SEND)
                                        .setType("text/plain")
                                        .putExtra(android.content.Intent.EXTRA_SUBJECT,
                                            "Kritik & Saran VamosGT")
                                        .putExtra(android.content.Intent.EXTRA_TEXT, body),
                                    "Kirim masukan"))
                            }
                            sent = true
                            feedback = ""
                        },
                        enabled = feedback.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink)) {
                        Text("Kirim masukan", fontWeight = FontWeight.Bold,
                            fontSize = 13.sp)
                    }
                    if (sent) Text("Terima kasih, masukanmu terkirim.",
                        color = Muted, fontSize = 12.sp)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

// ------------------------------------------------------ sheet tambah/ubah

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountSheet(
    title: String, initial: MuseAccount?, defaultTheme: Int,
    openAfterAddDefault: Boolean, onDismiss: () -> Unit,
    onConfirm: (String, String, String, Int, Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.displayName ?: "") }
    var task by remember { mutableStateOf(initial?.taskLabel ?: "") }
    var avatar by remember { mutableStateOf(initial?.avatarSymbol ?: "") }
    var theme by remember {
        mutableStateOf(Math.floorMod(initial?.colorTheme ?: defaultTheme, VamosThemes.size))
    }
    val preview = MuseAccount(initial?.id ?: "preview", name.ifBlank { "Akun" },
        createdAtMillis = 0L, avatarSymbol = avatar, colorTheme = theme)
    ModalBottomSheet(onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Card) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Black)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(preview, 48, 22); Spacer(Modifier.width(12.dp))
                Text(name.ifBlank { "Nama akun" }, color = Ink, fontSize = 16.sp,
                    fontWeight = FontWeight.Bold)
            }
            OutlinedTextField(name, { name = it }, label = { Text("Nama akun") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(task, { task = it }, label = { Text("Label tugas (opsional)") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Avatar", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AvatarSymbols.forEach { symbol ->
                    val sel = avatar == symbol
                    Box(Modifier.size(42.dp).clip(RoundedCornerShape(11.dp))
                        .background(if (sel) Amber else Bg)
                        .border(1.dp, if (sel) Amber else Edge, RoundedCornerShape(11.dp))
                        .clickable { avatar = symbol }, contentAlignment = Alignment.Center) {
                        Text(symbol.ifBlank { preview.badgeLetter }, color = Ink,
                            fontSize = 17.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
            Text("Tema warna", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VamosThemes.forEachIndexed { i, t ->
                    Box(Modifier.size(38.dp).clip(CircleShape)
                        .background(Brush.linearGradient(listOf(t.from, t.to)))
                        .border(if (theme == i) 3.dp else 1.dp,
                            if (theme == i) Ink else Edge, CircleShape)
                        .clickable { theme = i })
                }
            }
            if (initial == null) {
                Button(onClick = { onConfirm(name.trim(), task.trim(), avatar, theme, true) },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Ink)) {
                    Text("Buat & langsung buka", fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = {
                    onConfirm(name.trim(), task.trim(), avatar, theme, openAfterAddDefault)
                }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Buat saja", color = Ink)
                }
            } else {
                Button(onClick = { onConfirm(name.trim(), task.trim(), avatar, theme, false) },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Ink)) {
                    Text("Simpan", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// ------------------------------------------------------------ popup akun

@Composable
private fun AccountPopup(
    account: MuseAccount, vpnActive: Boolean,
    autoApprove: Boolean, onAutoApprove: (Boolean) -> Unit,
    onDismiss: () -> Unit, onOpen: () -> Unit, onEdit: () -> Unit,
    onReset: () -> Unit, onDelete: () -> Unit,
) {
    AlertDialog(onDismissRequest = onDismiss, containerColor = Card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(account, 44, 20); Spacer(Modifier.width(10.dp))
                Column {
                    Text(account.displayName, color = Ink, fontWeight = FontWeight.Black,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (vpnActive) "VPN aktif" else "siap", color = Muted, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuotaLine(account.id)
                InfoRow("Terakhir dibuka",
                    if (account.lastOpenedAtMillis == 0L) "belum pernah"
                    else formatTime(account.lastOpenedAtMillis))
                InfoRow("Dibuat", formatTime(account.createdAtMillis))
                if (account.taskLabel.isNotBlank()) InfoRow("Tugas", account.taskLabel)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto-approve persetujuan", color = Ink,
                            fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("Kartu Izinkan di sesi akun ini diklik otomatis",
                            color = Muted, fontSize = 11.sp)
                    }
                    Switch(autoApprove, onAutoApprove,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Ink, checkedTrackColor = Amber))
                }
                Row {
                    TextButton(onClick = onEdit) {
                        Text("Avatar / nama", color = Muted, fontSize = 12.sp) }
                    TextButton(onClick = onReset) {
                        Text("Reset sesi", color = Muted, fontSize = 12.sp) }
                    TextButton(onClick = onDelete) {
                        Text("Hapus", color = Danger, fontSize = 12.sp) }
                }
            }
        },
        confirmButton = {
            Button(onClick = onOpen, shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Ink)) {
                Text("Masuk akun →", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup", color = Muted) }
        })
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row {
        Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(value, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")).format(Date(millis))

private const val UPDATE_PAGE =
    "https://trihandono026-glitch.github.io/Vamos-Agent/frontend/download.html"

/** Compare installed version with the download page; open it if newer. */
private fun checkForUpdate(context: Context, onNote: (String) -> Unit) {
    onNote("Mengecek…")
    Thread {
        val note = runCatching {
            val installed = context.packageManager
                .getPackageInfo(context.packageName, 0).versionName ?: "0"
            val conn = URL(UPDATE_PAGE).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000; conn.readTimeout = 10000
            val html = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            val latest = Regex("""VamosGT\s+(\d+\.\d+\.\d+)""")
                .find(html)?.groupValues?.get(1)
                ?: return@runCatching "Versi terbaru tidak terbaca. Coba lagi nanti."
            if (compareVersions(latest, installed) > 0) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UPDATE_PAGE)))
                    }
                }
                "Update $latest tersedia — halaman download dibuka."
            } else {
                "Sudah versi terbaru ($installed)."
            }
        }.getOrElse { "Gagal mengecek update. Periksa koneksi." }
        android.os.Handler(android.os.Looper.getMainLooper()).post { onNote(note) }
    }.apply { isDaemon = true }.start()
}

private fun compareVersions(a: String, b: String): Int {
    val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
    val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val d = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
        if (d != 0) return d
    }
    return 0
}
