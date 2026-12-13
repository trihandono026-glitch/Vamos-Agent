package id.vamos.agent

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.vamos.agent.browser.AccountBrowserActivity
import id.vamos.agent.network.AccountLanes
import id.vamos.agent.network.AccountNetworkCardStore
import id.vamos.agent.network.AccountNetworkMode
import id.vamos.agent.network.AccountNetworkSettings
import id.vamos.agent.network.NetworkManager
import id.vamos.agent.network.NetworkPanel
import id.vamos.agent.network.NetworkStore
import id.vamos.agent.network.NetworkSupervisorService
import id.vamos.agent.network.toRoute
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/*
 * Vamos Agent — simple Muse account manager.
 *
 * Original Vamos identity: deep ink, amber signal, monospace labels, one
 * vertical "track" list of accounts. No swipe deck, no tabs, no mascot.
 * Tap an account, you are in. The GM/broadcast layer stays hidden behind an
 * optional task label (see docs/PRODUCT-RESET.md).
 */

private val Ink = Color(0xFF0D1420)
private val Panel = Color(0xFF16202F)
private val PanelEdge = Color(0xFF263449)
private val Amber = Color(0xFFF5A623)
private val Paper = Color(0xFFE8EEF6)
private val Muted = Color(0xFF93A4BB)
private val Danger = Color(0xFFE5534B)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                    VamosApp()
                }
            }
        }
    }
}

@Composable
private fun VamosApp() {
    val context = LocalContext.current
    val store = remember { AccountStore(context) }
    var accounts by remember { mutableStateOf(store.load()) }
    var editing by remember { mutableStateOf<MuseAccount?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MuseAccount?>(null) }
    var showNetwork by remember { mutableStateOf(false) }
    val networkStore = remember { NetworkStore(context) }
    val networkManager = remember {
        NetworkManager().also { it.restoreConfigs(networkStore.load()) }
    }
    // Per-account network settings from the card (route/on-off/
    // auto-reconnect/emergency/lane), persisted so closing the APK
    // changes nothing. Lane = position in the list: A-D, 18081-18084.
    val cardStore = remember { AccountNetworkCardStore(context) }
    var cardSettings by remember { mutableStateOf(cardStore.loadAll()) }
    var expandedNetwork by remember { mutableStateOf<String?>(null) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun settingsFor(account: MuseAccount, index: Int): AccountNetworkSettings {
        val saved = cardSettings[account.id]
        val lane = AccountLanes.laneForIndex(index)
        return (saved ?: AccountNetworkSettings(accountId = account.id))
            .copy(lane = lane)
    }

    fun applyCardSettings(next: AccountNetworkSettings, account: MuseAccount) {
        val stamped = next.copy(updatedAtMillis = System.currentTimeMillis())
        cardStore.save(stamped)
        cardSettings = cardSettings + (account.id to stamped)
        val active = stamped.networkOn && !stamped.emergencyDisconnected &&
            (stamped.mode == AccountNetworkMode.LOCAL_PROXY ||
                stamped.mode == AccountNetworkMode.PROXY)
        if (active) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            NetworkSupervisorService.start(
                context = context,
                accountId = account.id,
                displayName = account.displayName,
                lane = stamped.lane,
                upstream = if (stamped.mode == AccountNetworkMode.PROXY) {
                    networkManager.configFor(account.id)?.redacted()
                } else {
                    null
                },
                autoReconnect = stamped.autoReconnect,
            )
        } else {
            NetworkSupervisorService.stop(
                context, account.id, stamped.emergencyDisconnected
            )
        }
    }

    // Restore: accounts left with an active route reconnect on their
    // own when the app opens again — same endpoint, bounded, per
    // account. Other accounts are never touched.
    LaunchedEffect(Unit) {
        accounts.forEachIndexed { index, account ->
            val settings = settingsFor(account, index)
            if (settings.networkOn && !settings.emergencyDisconnected &&
                (settings.mode == AccountNetworkMode.LOCAL_PROXY ||
                    settings.mode == AccountNetworkMode.PROXY)
            ) {
                NetworkSupervisorService.start(
                    context = context,
                    accountId = account.id,
                    displayName = account.displayName,
                    lane = settings.lane,
                    upstream = if (settings.mode == AccountNetworkMode.PROXY) {
                        networkManager.configFor(account.id)?.redacted()
                    } else {
                        null
                    },
                    autoReconnect = settings.autoReconnect,
                )
            }
        }
    }

    fun persist(next: List<MuseAccount>) {
        accounts = next
        store.save(next)
    }

    if (showNetwork) {
        NetworkPanel(
            accounts = accounts,
            manager = networkManager,
            onConfigsChanged = { networkStore.save(networkManager) },
            onClose = { showNetwork = false },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(28.dp))
        Text(
            "VAMOS",
            color = Paper,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 4.sp,
        )
        Text(
            "pengelola akun Muse",
            color = Amber,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(18.dp))
        MonitorStrip(activeWebViews = 0, profileCount = accounts.size)
        Spacer(Modifier.height(18.dp))

        if (accounts.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Panel)
                    .border(1.dp, PanelEdge, RoundedCornerShape(16.dp))
                    .padding(20.dp)
            ) {
                Column {
                    Text("Belum ada akun", color = Paper, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tambah akun Muse milikmu, lalu ketuk untuk masuk. " +
                            "Tiap akun punya profil terisolasi sendiri, sesinya tidak tercampur.",
                        color = Muted,
                        fontSize = 14.sp,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(accounts.withIndex().toList(), key = { it.value.id }) { (index, account) ->
                    AccountRow(
                        account = account,
                        onOpen = {
                            persist(
                                accounts.map {
                                    if (it.id == account.id) {
                                        it.copy(lastOpenedAtMillis = System.currentTimeMillis())
                                    } else {
                                        it
                                    }
                                }
                            )
                            // P4.1: the account opens in its own browser
                            // process, so its network mode/proxy/emergency
                            // disconnect can never affect other accounts.
                            context.startActivity(
                                AccountBrowserActivity.openIntent(
                                    context,
                                    account,
                                    networkManager.configFor(account.id)?.redacted(),
                                    settingsFor(account, index),
                                )
                            )
                        },
                        onEdit = { editing = account },
                        onDelete = { deleting = account },
                        networkSettings = settingsFor(account, index),
                        networkExpanded = expandedNetwork == account.id,
                        onToggleNetwork = {
                            expandedNetwork =
                                if (expandedNetwork == account.id) null else account.id
                        },
                        onNetworkChange = { next ->
                            applyCardSettings(next, account)
                        },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        Button(
            onClick = { showAdd = true },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Ink),
        ) {
            Text("+  Tambah akun", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = { showNetwork = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Network & Security", color = Amber, fontFamily = FontFamily.Monospace)
        }
        Text(
            "Kuota: " + when (val quota = currentQuotaState()) {
                QuotaState.Unavailable -> "belum tersedia (belum ada sumber resmi terhubung)"
                is QuotaState.Known -> quota.label
            },
            color = Muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(22.dp))
    }

    if (showAdd) {
        AccountDialog(
            title = "Tambah akun",
            initialName = "",
            initialTask = "",
            onDismiss = { showAdd = false },
            onConfirm = { name, task ->
                persist(accounts + MuseAccount.new(name, task, System.currentTimeMillis()))
                showAdd = false
            },
        )
    }

    editing?.let { account ->
        AccountDialog(
            title = "Ubah akun",
            initialName = account.displayName,
            initialTask = account.taskLabel,
            onDismiss = { editing = null },
            onConfirm = { name, task ->
                persist(
                    accounts.map {
                        if (it.id == account.id) it.copy(displayName = name, taskLabel = task) else it
                    }
                )
                editing = null
            },
        )
    }

    deleting?.let { account ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Hapus ${account.displayName}?") },
            text = {
                Text(
                    "Profil dan sesi login akun ini dihapus dari perangkat. " +
                        "Akun Muse-nya sendiri tidak terhapus."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(
                        AccountBrowserActivity.deleteProfileIntent(context, account)
                    )
                    networkManager.clearConfig(account.id)
                    networkStore.save(networkManager)
                    cardStore.remove(account.id)
                    cardSettings = cardSettings - account.id
                    NetworkSupervisorService.stop(context, account.id)
                    persist(accounts.filterNot { it.id == account.id })
                    deleting = null
                }) { Text("Hapus", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Batal") }
            },
        )
    }

}

@Composable
private fun MonitorStrip(activeWebViews: Int, profileCount: Int) {
    val context = LocalContext.current
    val monitor = remember(activeWebViews, profileCount) {
        readMonitor(context, activeWebViews, profileCount)
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Panel)
            .border(1.dp, PanelEdge, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        MonitorCell("RAM APP", "${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB")
        MonitorCell("RAM HP", "${monitor.deviceRamUsedPercent}%")
        MonitorCell("PROFIL", "${monitor.profileCount}")
        MonitorCell("SESI AKTIF", "${monitor.activeWebViews}")
    }
}

@Composable
private fun MonitorCell(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Paper, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(label, color = Muted, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
    }
}

@Composable
private fun AccountRow(
    account: MuseAccount,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    networkSettings: AccountNetworkSettings,
    networkExpanded: Boolean,
    onToggleNetwork: () -> Unit,
    onNetworkChange: (AccountNetworkSettings) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(1.dp, PanelEdge, RoundedCornerShape(16.dp))
            .padding(16.dp)
    ) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Amber track marker: original Vamos badge, not a copied card design.
        Box(
            modifier = Modifier.size(52.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Amber),
            contentAlignment = Alignment.Center,
        ) {
            Text(account.badgeLetter, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(account.displayName, color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (account.taskLabel.isNotBlank()) {
                Text(
                    "tugas: ${account.taskLabel}",
                    color = Amber,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
            Text(
                if (account.lastOpenedAtMillis == 0L) {
                    "belum dibuka · profil terisolasi"
                } else {
                    "terakhir dibuka ${formatTime(account.lastOpenedAtMillis)} · profil terisolasi"
                },
                color = Muted,
                fontSize = 13.sp,
            )
        }
        TextButton(onClick = onEdit) { Text("Ubah", color = Muted) }
        TextButton(onClick = onDelete) { Text("Hapus", color = Danger) }
    }
    // Per-account network settings, right on the card: route
    // DIRECT/LOCAL_PROXY/UPSTREAM_PROXY/TUNNEL, on/off, auto-reconnect,
    // emergency disconnect. Changing this account touches no other.
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            networkCardLabel(networkSettings),
            color = Amber,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onToggleNetwork) {
            Text(if (networkExpanded) "Tutup jaringan" else "Jaringan", color = Amber)
        }
    }
    if (networkExpanded) {
        AccountNetworkSection(networkSettings, onNetworkChange)
    }
    }
}

private fun networkCardLabel(settings: AccountNetworkSettings): String {
    val lane = settings.lane.coerceIn(0, AccountLanes.LANE_COUNT - 1)
    val where = "lane ${AccountLanes.letterForLane(lane)} " +
        "127.0.0.1:${AccountLanes.portForLane(lane)}"
    return when {
        settings.emergencyDisconnected -> "EMERGENCY DISCONNECT · $where"
        !settings.networkOn -> "jaringan mati · $where"
        else -> when (settings.mode.toRoute().name) {
            "DIRECT" -> "DIRECT · $where"
            "LOCAL_PROXY" -> "LOCAL_PROXY · $where · bukan VPN"
            "UPSTREAM_PROXY" -> "UPSTREAM_PROXY · $where"
            else -> "TUNNEL belum dikonfigurasi · $where"
        }
    }
}

@Composable
private fun AccountNetworkSection(
    settings: AccountNetworkSettings,
    onChange: (AccountNetworkSettings) -> Unit,
) {
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            "Direkt" to AccountNetworkMode.NORMAL,
            "Lokal" to AccountNetworkMode.LOCAL_PROXY,
            "Upstream" to AccountNetworkMode.PROXY,
            "Tunnel" to AccountNetworkMode.TUNNEL,
        ).forEach { (label, mode) ->
            val selected = settings.mode == mode && settings.networkOn &&
                !settings.emergencyDisconnected
            Button(
                onClick = {
                    onChange(
                        settings.copy(
                            mode = mode,
                            networkOn = true,
                            emergencyDisconnected = false,
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (selected) Amber else Panel,
                    contentColor = if (selected) Ink else Paper,
                ),
            ) { Text(label, fontSize = 12.sp) }
        }
    }
    Text(
        when (settings.mode) {
            AccountNetworkMode.NORMAL ->
                "Koneksi langsung tanpa proxy."
            AccountNetworkMode.LOCAL_PROXY ->
                "Proxy lokal loopback tanpa biaya. IP keluar tetap " +
                    "perangkat ini — bukan VPN, region tidak berubah."
            AccountNetworkMode.PROXY ->
                "Diteruskan ke proxy upstream milikmu yang disetujui " +
                    "(atur di Network & Security). Tanpa konfigurasi, " +
                    "halaman ditahan."
            AccountNetworkMode.TUNNEL ->
                "Tunnel belum ada endpoint yang disetujui — halaman ditahan."
        },
        color = Muted,
        fontSize = 12.sp,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = {
            onChange(settings.copy(networkOn = !settings.networkOn))
        }) {
            Text(
                if (settings.networkOn) "Matikan" else "Nyalakan",
                color = if (settings.networkOn) Muted else Amber,
            )
        }
        TextButton(onClick = {
            onChange(settings.copy(autoReconnect = !settings.autoReconnect))
        }) {
            Text(
                if (settings.autoReconnect) {
                    "Auto-reconnect: ON"
                } else {
                    "Auto-reconnect: OFF"
                },
                color = if (settings.autoReconnect) Amber else Muted,
                fontSize = 12.sp,
            )
        }
        if (settings.emergencyDisconnected) {
            TextButton(onClick = {
                onChange(
                    settings.copy(
                        emergencyDisconnected = false,
                        networkOn = true,
                        mode = AccountNetworkMode.NORMAL,
                    )
                )
            }) { Text("Aktifkan lagi", color = Amber) }
        } else {
            TextButton(onClick = {
                // Emergency disconnect this account only, fail closed.
                onChange(settings.copy(emergencyDisconnected = true))
            }) { Text("Emergency Disconnect", color = Danger, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun AccountDialog(
    title: String,
    initialName: String,
    initialTask: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, task: String) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var task by remember { mutableStateOf(initialTask) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nama akun") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = task,
                    onValueChange = { task = it },
                    label = { Text("Label tugas (opsional)") },
                    singleLine = true,
                )
                Text(
                    "Login dilakukan di halaman Muse di dalam profil akun ini. " +
                        "Vamos tidak menyimpan password.",
                    color = Muted,
                    fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), task.trim()) },
                enabled = name.isNotBlank(),
            ) { Text("Simpan") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        },
    )
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")).format(Date(millis))
