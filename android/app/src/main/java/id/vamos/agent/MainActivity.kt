package id.vamos.agent

import android.Manifest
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
import id.vamos.agent.network.NetworkPanel
import id.vamos.agent.network.NetworkStore
import id.vamos.agent.network.NetworkSupervisorService
import id.vamos.agent.network.freshAccountNetworkSettings
import id.vamos.agent.network.toRoute
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/* Vamos — terang, ringkas, padat. 5 tab: Akun, Tim, Monitor, VPN, Atur. */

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

private enum class Tab(val label: String, val icon: String) {
    AKUN("Akun", "▦"), TIM("Tim", "💬"), MONITOR("Monitor", "◉"),
    VPN("VPN", "🛡"), ATUR("Atur", "⚙"),
}
private enum class AccountFilter(val label: String) { SEMUA("Semua"), AKTIF("Aktif"), BARU("Baru") }

/** Preferensi UI lokal: nama pemilik, tampilan, pesan Tim, pilihan VPN. */
private class UiPrefs(context: Context) {
    private val p = context.getSharedPreferences("vamos_ui", Context.MODE_PRIVATE)
    var ownerName: String
        get() = p.getString("owner_name", "") ?: ""
        set(v) = p.edit().putString("owner_name", v).apply()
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

    fun loadMessages(): List<TeamMsg> = runCatching {
        val arr = JSONArray(p.getString("team_msgs", "[]"))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TeamMsg(o.optString("t"), o.optString("to", "Semua"),
                o.optBoolean("task"), o.optLong("at"))
        }
    }.getOrDefault(emptyList())

    fun saveMessages(msgs: List<TeamMsg>) {
        val arr = JSONArray()
        msgs.takeLast(300).forEach {
            arr.put(JSONObject().put("t", it.text).put("to", it.target)
                .put("task", it.isTask).put("at", it.atMillis))
        }
        p.edit().putString("team_msgs", arr.toString()).apply()
    }
}

private data class TeamMsg(
    val text: String, val target: String, val isTask: Boolean, val atMillis: Long,
)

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
    var showNetwork by remember { mutableStateOf(false) }
    var confirmEmergency by remember { mutableStateOf(appSettings.confirmEmergency) }
    var openAfterAdd by remember { mutableStateOf(appSettings.openAfterAdd) }
    var ownerName by remember { mutableStateOf(ui.ownerName) }
    var grid by remember { mutableStateOf(ui.grid) }
    var messages by remember { mutableStateOf(ui.loadMessages()) }
    var vpnOn by remember { mutableStateOf(ui.vpnOn) }
    var vpnServer by remember { mutableStateOf(ui.vpnServer) }
    var vpnAccounts by remember { mutableStateOf(ui.vpnAccounts) }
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
        context.startActivity(AccountBrowserActivity.openIntent(context, updated,
            networkManager.configFor(account.id)?.redacted(),
            settingsFor(account, indexOf(account)), confirmEmergency = confirmEmergency))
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

    if (showNetwork) {
        NetworkPanel(accounts, networkManager,
            onConfigsChanged = { networkStore.save(networkManager) },
            onClose = { showNetwork = false })
        return
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            when (tab) {
                Tab.AKUN -> AccountsScreen(accounts, filter, { filter = it }, grid,
                    settingsFor = { settingsFor(it, indexOf(it)) },
                    onOpen = { openAccount(it) }, onPopup = { popup = it },
                    onAdd = { showAdd = true })
                Tab.TIM -> TeamScreen(ownerName, accounts, messages) { msg ->
                    messages = (messages + msg).takeLast(300)
                    ui.saveMessages(messages)
                    if (msg.isTask) persist(accounts.map {
                        if (msg.target == "Semua" || it.displayName == msg.target)
                            it.copy(taskLabel = msg.text) else it
                    })
                }
                Tab.MONITOR -> MonitorScreen(accounts, activityStore,
                    settingsFor = { settingsFor(it, indexOf(it)) },
                    onOpen = { openAccount(it) },
                    onCloseSession = { AccountBrowserActivity.closeSession(context, it) },
                    onReset = { resetting = it })
                Tab.VPN -> VpnScreen(accounts, vpnOn, vpnServer, vpnAccounts,
                    onPower = { vpnOn = it; ui.vpnOn = it },
                    onServer = { vpnServer = it; ui.vpnServer = it },
                    onToggleAccount = { id, on ->
                        vpnAccounts = if (on) vpnAccounts + id else vpnAccounts - id
                        ui.vpnAccounts = vpnAccounts
                    })
                Tab.ATUR -> SettingsScreen(accounts.size, ownerName,
                    onOwnerName = { ownerName = it; ui.ownerName = it },
                    grid = grid, onGrid = { grid = it; ui.grid = it },
                    confirmEmergency = confirmEmergency,
                    onConfirmEmergency = { confirmEmergency = it; appSettings.confirmEmergency = it },
                    openAfterAdd = openAfterAdd,
                    onOpenAfterAdd = { openAfterAdd = it; appSettings.openAfterAdd = it },
                    onNetwork = { showNetwork = true })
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
        AccountPopup(account, settingsFor(account, indexOf(account)),
            onDismiss = { popup = null }, onOpen = { openAccount(account) },
            onEdit = { editing = account }, onReset = { resetting = account },
            onDelete = { deleting = account },
            onNetworkChange = { applyCardSettings(it, account) })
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
        Text(title, color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Black,
            modifier = Modifier.weight(1f))
        if (sub.isNotBlank()) Text(sub, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun PanelBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
        .border(1.dp, Edge, RoundedCornerShape(14.dp)).padding(12.dp)) { content() }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(999.dp))
        .background(if (selected) Amber else Card)
        .border(1.dp, if (selected) Amber else Edge, RoundedCornerShape(999.dp))
        .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(label, color = Ink, fontSize = 12.sp,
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
    s.emergencyDisconnected -> "terputus"
    !s.networkOn -> "jaringan mati"
    a.lastOpenedAtMillis == 0L -> "baru"
    else -> "siap"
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
            QuotaState.Unavailable -> "Weekly · —"
            is QuotaState.Known -> quota.label
        }, color = Muted, fontSize = 10.sp)
    }
}

@Composable
private fun BottomNav(tab: Tab, onTab: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Card).border(1.dp, Edge)
        .padding(horizontal = 4.dp, vertical = 6.dp)) {
        Tab.entries.forEach { t ->
            val sel = t == tab
            Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .background(if (sel) AmberSoft else Color.Transparent)
                .clickable { onTab(t) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(t.icon, color = if (sel) Ink else Muted, fontSize = 16.sp)
                Text(t.label, color = if (sel) Ink else Muted, fontSize = 10.sp,
                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
            }
        }
    }
}

// ------------------------------------------------------------------ Akun

@Composable
private fun AccountsScreen(
    accounts: List<MuseAccount>, filter: AccountFilter, onFilter: (AccountFilter) -> Unit,
    grid: Boolean, settingsFor: (MuseAccount) -> AccountNetworkSettings,
    onOpen: (MuseAccount) -> Unit, onPopup: (MuseAccount) -> Unit, onAdd: () -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Spacer(Modifier.height(10.dp)); Header("Vamos", "${accounts.size} akun") }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AccountFilter.entries.forEach {
                        Chip(it.label, filter == it) { onFilter(it) }
                    }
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
        Box(Modifier.align(Alignment.BottomEnd).padding(16.dp).size(48.dp)
            .clip(CircleShape).background(Amber).clickable(onClick = onAdd),
            contentAlignment = Alignment.Center) {
            Text("+", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun AccountCard(
    account: MuseAccount, settings: AccountNetworkSettings, compact: Boolean,
    onOpen: () -> Unit, onPopup: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
        .border(1.dp, Edge, RoundedCornerShape(14.dp))
        .clickable(onClick = onOpen).padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBadge(account, if (compact) 36 else 40, 16)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(account.displayName, color = Ink, fontSize = 14.sp,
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
                    Text(statusLabel(account, settings), color = Muted, fontSize = 11.sp)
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

// ------------------------------------------------------------------- Tim

@Composable
private fun TeamScreen(
    ownerName: String, accounts: List<MuseAccount>,
    messages: List<TeamMsg>, onSend: (TeamMsg) -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("Semua") }
    var asTask by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }
    val me = ownerName.ifBlank { "Kamu" }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(10.dp))
        Header("Tim")
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MemberDot(me, Amber); MemberDot("GM", Color(0xFF2A8A96))
            accounts.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarBadge(a, 26, 11); Spacer(Modifier.width(4.dp))
                    Text(a.displayName, color = Ink, fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(state = listState, modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (messages.isEmpty()) item {
                Text("Tulis pesan untuk tim di bawah.", color = Muted, fontSize = 13.sp)
            }
            items(messages) { msg ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Column(Modifier.fillMaxWidth(0.82f)
                        .clip(RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp))
                        .background(AmberSoft).padding(horizontal = 11.dp, vertical = 8.dp)) {
                        Text("$me → ${msg.target}" + if (msg.isTask) " · tugas" else "",
                            color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(msg.text, color = Ink, fontSize = 14.sp)
                        Text(formatTime(msg.atMillis), color = Muted, fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.End))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("Semua", target == "Semua") { target = "Semua" }
            accounts.forEach { a ->
                Chip(a.displayName, target == a.displayName) { target = a.displayName }
            }
            Chip("Jadi tugas", asTask) { asTask = !asTask }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft, { draft = it }, placeholder = { Text("Pesan…") },
                modifier = Modifier.weight(1f), maxLines = 3,
                shape = RoundedCornerShape(20.dp))
            Box(Modifier.size(44.dp).clip(CircleShape)
                .background(if (draft.isBlank()) Edge else Amber)
                .clickable(enabled = draft.isNotBlank()) {
                    onSend(TeamMsg(draft.trim(), target, asTask, System.currentTimeMillis()))
                    draft = ""; asTask = false
                }, contentAlignment = Alignment.Center) {
                Text("↑", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Black)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun MemberDot(name: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(color),
            contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), color = Color.White, fontSize = 11.sp,
                fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.width(4.dp))
        Text(name, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

// ------------------------------------------------------------------- VPN

private val VpnCountries = listOf(
    "⚡" to "Server Tercepat", "🇸🇬" to "Singapura", "🇯🇵" to "Jepang",
    "🇺🇸" to "AS", "🇨🇦" to "Kanada", "🇳🇱" to "Belanda", "🇨🇭" to "Swiss",
    "🇳🇴" to "Norwegia", "🇵🇱" to "Polandia", "🇷🇴" to "Rumania", "🇲🇽" to "Meksiko",
)

@Composable
private fun VpnScreen(
    accounts: List<MuseAccount>, on: Boolean, server: String,
    vpnAccounts: Set<String>, onPower: (Boolean) -> Unit,
    onServer: (String) -> Unit, onToggleAccount: (String, Boolean) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        Text("⏻", color = if (on) Ink else Muted, fontSize = 32.sp,
                            fontWeight = FontWeight.Bold)
                    }
                    Text(if (on) "belum terhubung" else "mati", color = Muted, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("IP keluar", color = Muted, fontSize = 11.sp)
                            Text("—", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                            Text(flag, fontSize = 16.sp)
                            Spacer(Modifier.width(10.dp))
                            Text(name, color = Ink, fontSize = 14.sp,
                                fontWeight = if (server == name) FontWeight.Bold
                                    else FontWeight.Normal,
                                modifier = Modifier.weight(1f))
                            if (server == name) Text("✓", color = Ink,
                                fontWeight = FontWeight.Black)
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
    val monitor = remember(refreshTick, accounts.size) {
        readMonitor(context, activeWebViews = 0, profileCount = accounts.size)
    }
    var pingMs by remember { mutableStateOf<Long?>(null) }
    var pingState by remember { mutableStateOf("mengukur…") }
    var freedNote by remember { mutableStateOf<String?>(null) }

    fun measurePing() {
        pingState = "mengukur…"; pingMs = null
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
                result.onSuccess { pingMs = it; pingState = "muse.ai terjangkau" }
                    .onFailure { pingState = "tidak terjangkau" }
            }
        }.start()
    }
    LaunchedEffect(Unit) { measurePing() }

    val dayCounts = remember(refreshTick, accounts) {
        val counts = IntArray(7)
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val todayStart = cal.timeInMillis
        accounts.forEach { a ->
            activityStore.load(a.id).forEach { ts ->
                val diff = ((todayStart - ts) / (24L * 60 * 60 * 1000)).toInt()
                val i = when { ts >= todayStart -> 6; diff in 0..5 -> 5 - diff; else -> -1 }
                if (i in 0..6) counts[i]++
            }
        }
        counts.toList()
    }
    val dayLabels = remember {
        val fmt = SimpleDateFormat("EEE", Locale("id", "ID"))
        (6 downTo 0).map { fmt.format(Date(System.currentTimeMillis() - it * 24L * 3600 * 1000)) }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Spacer(Modifier.height(10.dp)); Header("Monitor", "${accounts.size} akun") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Ping muse.ai", color = Muted, fontSize = 11.sp)
                            Text(pingMs?.let { "$it ms" } ?: "—", color = Ink,
                                fontSize = 20.sp, fontWeight = FontWeight.Black)
                            Text(pingState, color = Muted, fontSize = 11.sp)
                        }
                        TextButton(onClick = { refreshTick++; measurePing() }) {
                            Text("Ukur lagi", color = Ink, fontWeight = FontWeight.Bold)
                        }
                    }
                    RamBar("RAM aplikasi",
                        "${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB",
                        if (monitor.appHeapMaxMb > 0)
                            monitor.appHeapUsedMb.toFloat() / monitor.appHeapMaxMb else 0f)
                    RamBar("RAM HP", "${monitor.deviceRamUsedPercent}%",
                        monitor.deviceRamUsedPercent / 100f)
                    Button(onClick = {
                        val before = readMonitor(context, 0, accounts.size).appHeapUsedMb
                        accounts.forEach { onCloseSession(it) }
                        System.gc()
                        val after = readMonitor(context, 0, accounts.size).appHeapUsedMb
                        freedNote = "Tab ditutup · $before MB → $after MB"
                        refreshTick++
                    }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink)) {
                        Text("Bebaskan RAM", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    freedNote?.let { Text(it, color = Muted, fontSize = 11.sp) }
                }
            }
        }
        item {
            PanelBox {
                Column {
                    Text("Aktivitas 7 hari", color = Ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    val maxCount = (dayCounts.maxOrNull() ?: 0).coerceAtLeast(1)
                    Row(Modifier.fillMaxWidth().height(72.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.Bottom) {
                        dayCounts.forEachIndexed { i, count ->
                            Column(Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom) {
                                Text("$count", color = if (count > 0) Ink else Muted,
                                    fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(3.dp))
                                Box(Modifier.fillMaxWidth()
                                    .height((6 + 38 * count / maxCount).dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (i == 6) Amber else Edge))
                                Spacer(Modifier.height(3.dp))
                                Text(dayLabels[i], color = Muted, fontSize = 9.sp)
                            }
                        }
                    }
                }
            }
        }
        if (accounts.isEmpty()) item { Text("Belum ada akun.", color = Muted, fontSize = 13.sp) }
        items(accounts, key = { it.id }) { a ->
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarBadge(a, 34, 15); Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.displayName, color = Ink, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(statusLabel(a, settingsFor(a)) + " · " +
                                if (a.lastOpenedAtMillis == 0L) "belum dibuka"
                                else formatTime(a.lastOpenedAtMillis),
                                color = Muted, fontSize = 11.sp)
                        }
                        Text(quotaLabelFor(LocalContext.current, a.id) ?: "Weekly · —",
                            color = Muted, fontSize = 11.sp)
                    }
                    Row {
                        TextButton(onClick = { onOpen(a) }) {
                            Text("Buka", color = Ink, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold) }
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
private fun RamBar(label: String, value: String, fraction: Float) {
    Column {
        Row {
            Text(label, color = Muted, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(value, color = Ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
            .background(Bg)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp)
                .clip(RoundedCornerShape(3.dp)).background(Amber))
        }
    }
}

// ------------------------------------------------------------------ Atur

@Composable
private fun SettingsScreen(
    accountCount: Int, ownerName: String, onOwnerName: (String) -> Unit,
    grid: Boolean, onGrid: (Boolean) -> Unit,
    confirmEmergency: Boolean, onConfirmEmergency: (Boolean) -> Unit,
    openAfterAdd: Boolean, onOpenAfterAdd: (Boolean) -> Unit,
    onNetwork: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Spacer(Modifier.height(10.dp)); Header("Atur", "$accountCount akun") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nama di grup Tim", color = Ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    OutlinedTextField(ownerName, onOwnerName,
                        placeholder = { Text("Nama kamu") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                    Text("Tampilan akun", color = Ink, fontSize = 13.sp,
                        fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("Grid", grid) { onGrid(true) }
                        Chip("Daftar", !grid) { onGrid(false) }
                    }
                }
            }
        }
        item {
            PanelBox {
                Column {
                    SettingToggle("Konfirmasi emergency disconnect",
                        confirmEmergency, onConfirmEmergency)
                    SettingToggle("Buka akun setelah dibuat", openAfterAdd, onOpenAfterAdd)
                }
            }
        }
        item {
            PanelBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Network & Security", color = Ink, fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Button(onClick = onNetwork, shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink)) {
                        Text("Buka", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun SettingToggle(title: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked, onChecked, colors = SwitchDefaults.colors(
            checkedThumbColor = Ink, checkedTrackColor = Amber,
            uncheckedThumbColor = Muted, uncheckedTrackColor = Edge))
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
    account: MuseAccount, settings: AccountNetworkSettings,
    onDismiss: () -> Unit, onOpen: () -> Unit, onEdit: () -> Unit,
    onReset: () -> Unit, onDelete: () -> Unit,
    onNetworkChange: (AccountNetworkSettings) -> Unit,
) {
    var showNetwork by remember(account.id) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Card,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(account, 44, 20); Spacer(Modifier.width(10.dp))
                Column {
                    Text(account.displayName, color = Ink, fontWeight = FontWeight.Black,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusLabel(account, settings), color = Muted, fontSize = 11.sp)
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
                InfoRow("Jaringan", networkCardLabel(settings))
                TextButton(onClick = { showNetwork = !showNetwork }) {
                    Text(if (showNetwork) "Tutup jaringan" else "Jaringan akun ini",
                        color = Ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                if (showNetwork) AccountNetworkSection(settings, onNetworkChange)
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

private fun networkCardLabel(s: AccountNetworkSettings): String {
    val lane = s.lane.coerceIn(0, AccountLanes.LANE_COUNT - 1)
    val where = "lane ${AccountLanes.letterForLane(lane)} " +
        "127.0.0.1:${AccountLanes.portForLane(lane)}"
    return when {
        s.emergencyDisconnected -> "terputus · $where"
        !s.networkOn -> "mati · $where"
        else -> when (s.mode.toRoute().name) {
            "DIRECT" -> "DIRECT · $where"
            "LOCAL_PROXY" -> "LOCAL_PROXY · $where"
            "UPSTREAM_PROXY" -> "UPSTREAM_PROXY · $where"
            else -> "TUNNEL · $where"
        }
    }
}

@Composable
private fun AccountNetworkSection(
    settings: AccountNetworkSettings, onChange: (AccountNetworkSettings) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Direkt" to AccountNetworkMode.NORMAL,
                "Lokal" to AccountNetworkMode.LOCAL_PROXY,
                "Upstream" to AccountNetworkMode.PROXY,
                "Tunnel" to AccountNetworkMode.TUNNEL).forEach { (label, mode) ->
                Chip(label, settings.mode == mode && settings.networkOn &&
                    !settings.emergencyDisconnected) {
                    onChange(settings.copy(mode = mode, networkOn = true,
                        emergencyDisconnected = false))
                }
            }
        }
        Text(when (settings.mode) {
            AccountNetworkMode.NORMAL -> "Koneksi langsung."
            AccountNetworkMode.LOCAL_PROXY -> "Proxy lokal di perangkat ini."
            AccountNetworkMode.PROXY -> "Ke proxy upstream milikmu (Atur → Network)."
            AccountNetworkMode.TUNNEL -> "Tunnel belum dikonfigurasi."
        }, color = Muted, fontSize = 11.sp)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { onChange(settings.copy(networkOn = !settings.networkOn)) }) {
                Text(if (settings.networkOn) "Matikan" else "Nyalakan",
                    color = Ink, fontSize = 12.sp)
            }
            TextButton(onClick = {
                onChange(settings.copy(autoReconnect = !settings.autoReconnect)) }) {
                Text("Auto-reconnect: ${if (settings.autoReconnect) "ON" else "OFF"}",
                    color = if (settings.autoReconnect) Ink else Muted, fontSize = 12.sp)
            }
            if (settings.emergencyDisconnected) {
                TextButton(onClick = {
                    onChange(settings.copy(emergencyDisconnected = false,
                        networkOn = true, mode = AccountNetworkMode.NORMAL))
                }) { Text("Aktifkan lagi", color = Ink, fontSize = 12.sp) }
            } else {
                TextButton(onClick = {
                    onChange(settings.copy(emergencyDisconnected = true)) }) {
                    Text("Emergency Disconnect", color = Danger, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")).format(Date(millis))
