package id.vamos.agent

import android.Manifest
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.text.font.FontFamily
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
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/*
 * Vamos Agent — pengelola akun Muse, identitas sendiri: deep ink,
 * amber signal, gradasi hangat per akun, label monospace.
 * Satu layar utama simple: kartu besar akun terakhir, filter, grid
 * kartu kecil, bottom nav. GM/broadcast tetap tersembunyi di label
 * tugas opsional (docs/PRODUCT-RESET.md).
 */

private val Ink = Color(0xFF0B111D)
private val Panel = Color(0xFF151F30)
private val PanelEdge = Color(0xFF27364E)
private val Amber = Color(0xFFF5A623)
private val AmberSoft = Color(0xFFFFC95C)
private val Paper = Color(0xFFF2F5FA)
private val Muted = Color(0xFF9DB0C8)
private val Danger = Color(0xFFE5534B)
private val OkGreen = Color(0xFF4CC38A)

/** Tema warna kartu per akun: gradasi hangat khas Vamos (amber/ink). */
private data class VamosTheme(val name: String, val from: Color, val to: Color, val accent: Color)

private val VamosThemes = listOf(
    VamosTheme("Amber", Color(0xFF8A4B08), Color(0xFFF5A623), AmberSoft),
    VamosTheme("Tembaga", Color(0xFF6E2B12), Color(0xFFD97B3F), Color(0xFFF2A65A)),
    VamosTheme("Bata", Color(0xFF5E1F1F), Color(0xFFC0504A), Color(0xFFF0A49E)),
    VamosTheme("Ungu Senja", Color(0xFF38245E), Color(0xFF7C5CBF), Color(0xFFB79CED)),
    VamosTheme("Olive", Color(0xFF3E4A14), Color(0xFF93A83B), Color(0xFFC6D97A)),
    VamosTheme("Toska Malam", Color(0xFF0E3A42), Color(0xFF2A8A96), Color(0xFF7FD1DB)),
)

private fun themeFor(account: MuseAccount): VamosTheme =
    VamosThemes[Math.floorMod(account.colorTheme, VamosThemes.size)]

private val AvatarSymbols = listOf("", "★", "✦", "◆", "▲", "●", "V", "⚡")

private enum class Tab(val label: String, val icon: String) {
    BERANDA("Beranda", "⌂"),
    MONITOR("Monitor", "◉"),
    SESI("Sesi & RAM", "▦"),
    PENGATURAN("Pengaturan", "⚙"),
}

private enum class AccountFilter(val label: String) {
    SEMUA("Semua"), AKTIF("Aktif"), BARU("Baru")
}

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
    val activityStore = remember { ActivityStore(context) }
    val appSettings = remember { AppSettingsStore(context) }
    var accounts by remember { mutableStateOf(store.load()) }
    var tab by remember { mutableStateOf(Tab.BERANDA) }
    var filter by remember { mutableStateOf(AccountFilter.SEMUA) }
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MuseAccount?>(null) }
    var popup by remember { mutableStateOf<MuseAccount?>(null) }
    var deleting by remember { mutableStateOf<MuseAccount?>(null) }
    var resetting by remember { mutableStateOf<MuseAccount?>(null) }
    var showNetwork by remember { mutableStateOf(false) }
    var confirmEmergency by remember { mutableStateOf(appSettings.confirmEmergency) }
    var openAfterAdd by remember { mutableStateOf(appSettings.openAfterAdd) }
    val networkStore = remember { NetworkStore(context) }
    val networkManager = remember {
        NetworkManager().also { it.restoreConfigs(networkStore.load()) }
    }
    val cardStore = remember { AccountNetworkCardStore(context) }
    var cardSettings by remember { mutableStateOf(cardStore.loadAll()) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun settingsFor(account: MuseAccount, index: Int): AccountNetworkSettings {
        val saved = cardSettings[account.id]
        val lane = AccountLanes.laneForIndex(index)
        return (saved ?: freshAccountNetworkSettings(
            account.id, lane, account.createdAtMillis
        )).copy(lane = lane)
    }

    fun indexOf(account: MuseAccount): Int =
        accounts.indexOfFirst { it.id == account.id }.coerceAtLeast(0)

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

    // Restore: akun dengan route aktif menyambung lagi sendiri saat
    // aplikasi dibuka — endpoint sama, berbatas, per akun.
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

    fun openAccount(account: MuseAccount) {
        val now = System.currentTimeMillis()
        activityStore.recordOpen(account.id, now)
        val updated = account.copy(lastOpenedAtMillis = now)
        persist(accounts.map { if (it.id == account.id) updated else it })
        popup = null
        context.startActivity(
            AccountBrowserActivity.openIntent(
                context,
                updated,
                networkManager.configFor(account.id)?.redacted(),
                settingsFor(account, indexOf(account)),
                confirmEmergency = confirmEmergency,
            )
        )
    }

    fun createAccount(
        name: String,
        task: String,
        avatar: String,
        theme: Int,
        openAfter: Boolean,
    ) {
        val now = System.currentTimeMillis()
        val account = MuseAccount.new(name, task, now, avatar, theme)
        val next = accounts + account
        persist(next)
        // Akun baru mulai bersih: direkt, jaringan on, TIDAK emergency.
        val fresh = freshAccountNetworkSettings(
            account.id,
            AccountLanes.laneForIndex(next.size - 1),
            now,
        )
        cardStore.save(fresh)
        cardSettings = cardSettings + (account.id to fresh)
        showAdd = false
        if (openAfter) openAccount(account)
    }

    fun deleteAccount(account: MuseAccount) {
        context.startActivity(
            AccountBrowserActivity.deleteProfileIntent(context, account)
        )
        networkManager.clearConfig(account.id)
        networkStore.save(networkManager)
        cardStore.remove(account.id)
        cardSettings = cardSettings - account.id
        activityStore.remove(account.id)
        NetworkSupervisorService.stop(context, account.id)
        persist(accounts.filterNot { it.id == account.id })
        deleting = null
        popup = null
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

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            when (tab) {
                Tab.BERANDA -> HomeScreen(
                    accounts = accounts,
                    filter = filter,
                    onFilter = { filter = it },
                    settingsFor = { settingsFor(it, indexOf(it)) },
                    onOpen = { openAccount(it) },
                    onPopup = { popup = it },
                    onAdd = { showAdd = true },
                )
                Tab.MONITOR -> MonitorScreen(
                    accounts = accounts,
                    activityStore = activityStore,
                    settingsFor = { settingsFor(it, indexOf(it)) },
                )
                Tab.SESI -> SessionScreen(
                    accounts = accounts,
                    onOpen = { openAccount(it) },
                    onCloseSession = {
                        AccountBrowserActivity.closeSession(context, it)
                    },
                    onReset = { resetting = it },
                )
                Tab.PENGATURAN -> SettingsScreen(
                    accountCount = accounts.size,
                    confirmEmergency = confirmEmergency,
                    onConfirmEmergency = {
                        confirmEmergency = it
                        appSettings.confirmEmergency = it
                    },
                    openAfterAdd = openAfterAdd,
                    onOpenAfterAdd = {
                        openAfterAdd = it
                        appSettings.openAfterAdd = it
                    },
                    onNetwork = { showNetwork = true },
                )
            }
        }
        BottomNav(tab = tab, onTab = { tab = it }, onAdd = { showAdd = true })
    }

    if (showAdd) {
        AccountSheet(
            title = "Tambah akun",
            initial = null,
            defaultTheme = accounts.size,
            openAfterAddDefault = openAfterAdd,
            onDismiss = { showAdd = false },
            onConfirm = { name, task, avatar, theme, openAfter ->
                createAccount(name, task, avatar, theme, openAfter)
            },
        )
    }

    editing?.let { account ->
        AccountSheet(
            title = "Ubah akun",
            initial = account,
            defaultTheme = account.colorTheme,
            openAfterAddDefault = false,
            onDismiss = { editing = null },
            onConfirm = { name, task, avatar, theme, _ ->
                val updated = account.copy(
                    displayName = name,
                    taskLabel = task,
                    avatarSymbol = avatar,
                    colorTheme = theme,
                )
                persist(accounts.map { if (it.id == account.id) updated else it })
                popup = updated
                editing = null
            },
        )
    }

    popup?.let { account ->
        AccountPopup(
            account = account,
            settings = settingsFor(account, indexOf(account)),
            onDismiss = { popup = null },
            onOpen = { openAccount(account) },
            onEdit = { editing = account },
            onReset = { resetting = account },
            onDelete = { deleting = account },
            onNetworkChange = { applyCardSettings(it, account) },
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
                TextButton(onClick = { deleteAccount(account) }) {
                    Text("Hapus", color = Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Batal") }
            },
        )
    }

    resetting?.let { account ->
        AlertDialog(
            onDismissRequest = { resetting = null },
            title = { Text("Reset sesi ${account.displayName}?") },
            text = {
                Text(
                    "Cookie dan login tersimpan akun ini dihapus; kartu akun " +
                        "tetap ada. Kamu login ulang saat masuk berikutnya. " +
                        "Akun lain tidak terpengaruh."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(
                        AccountBrowserActivity.deleteProfileIntent(context, account)
                    )
                    resetting = null
                    popup = null
                }) { Text("Reset sesi", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { resetting = null }) { Text("Batal") }
            },
        )
    }
}

// ---------------------------------------------------------------- Beranda

@Composable
private fun HomeScreen(
    accounts: List<MuseAccount>,
    filter: AccountFilter,
    onFilter: (AccountFilter) -> Unit,
    settingsFor: (MuseAccount) -> AccountNetworkSettings,
    onOpen: (MuseAccount) -> Unit,
    onPopup: (MuseAccount) -> Unit,
    onAdd: () -> Unit,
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
    val hero = accounts.maxByOrNull { maxOf(it.lastOpenedAtMillis, it.createdAtMillis) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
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
                }
                Box(
                    modifier = Modifier.size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(listOf(Amber, Color(0xFFD97B3F)))
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("V", color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Black)
                }
            }
        }

        if (hero != null) {
            item {
                HeroCard(
                    account = hero,
                    settings = settingsFor(hero),
                    onOpen = { onOpen(hero) },
                    onPopup = { onPopup(hero) },
                )
            }
        } else {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Panel)
                        .border(1.dp, PanelEdge, RoundedCornerShape(20.dp))
                        .padding(22.dp)
                ) {
                    Column {
                        Text(
                            "Belum ada akun",
                            color = Paper,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tambah akun Muse milikmu, lalu ketuk untuk masuk " +
                                "dan login. Tiap akun punya profil terisolasi " +
                                "sendiri — sesinya tidak tercampur, tidak perlu " +
                                "pindah-pindah aplikasi.",
                            color = Muted,
                            fontSize = 14.sp,
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onAdd,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Ink
                            ),
                        ) { Text("+  Tambah akun pertama", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccountFilter.entries.forEach { f ->
                    val selected = filter == f
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(999.dp))
                            .background(if (selected) Amber else Panel)
                            .border(
                                1.dp,
                                if (selected) Amber else PanelEdge,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable { onFilter(f) }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(
                            f.label,
                            color = if (selected) Ink else Muted,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "${filtered.size} akun",
                    color = Muted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        if (accounts.isNotEmpty() && filtered.isEmpty()) {
            item {
                Text(
                    when (filter) {
                        AccountFilter.AKTIF -> "Belum ada akun yang pernah dibuka."
                        AccountFilter.BARU -> "Tidak ada akun baru minggu ini."
                        AccountFilter.SEMUA -> ""
                    },
                    color = Muted,
                    fontSize = 14.sp,
                )
            }
        }

        item {
            // Grid kartu kecil 2 kolom; tinggi dihitung dari isi.
            val rows = filtered.chunked(2)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { account ->
                            Box(modifier = Modifier.weight(1f)) {
                                SmallCard(
                                    account = account,
                                    settings = settingsFor(account),
                                    onOpen = { onOpen(account) },
                                    onPopup = { onPopup(account) },
                                )
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        item {
            Text(
                "Kuota: " + when (val quota = currentQuotaState()) {
                    QuotaState.Unavailable ->
                        "belum tersedia (belum ada sumber resmi terhubung)"
                    is QuotaState.Known -> quota.label
                },
                color = Muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun AvatarBadge(account: MuseAccount, size: Int, fontSize: Int) {
    val theme = themeFor(account)
    Box(
        modifier = Modifier.size(size.dp)
            .clip(RoundedCornerShape((size / 3.2).dp))
            .background(Brush.linearGradient(listOf(theme.to, theme.from))),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            account.avatarText,
            color = Paper,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Black,
        )
    }
}

private fun statusLabel(account: MuseAccount, settings: AccountNetworkSettings): String =
    when {
        settings.emergencyDisconnected -> "emergency disconnect"
        !settings.networkOn -> "jaringan mati"
        account.lastOpenedAtMillis == 0L -> "baru · belum login"
        else -> "siap · profil terisolasi"
    }

@Composable
private fun HeroCard(
    account: MuseAccount,
    settings: AccountNetworkSettings,
    onOpen: () -> Unit,
    onPopup: () -> Unit,
) {
    val theme = themeFor(account)
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(theme.from, theme.to)))
            .clickable(onClick = onOpen)
            .padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBadge(account, 58, 26)
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    account.displayName,
                    color = Paper,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    statusLabel(account, settings),
                    color = Paper.copy(alpha = 0.85f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                )
            }
            Box(
                modifier = Modifier.clip(CircleShape)
                    .background(Ink.copy(alpha = 0.35f))
                    .clickable(onClick = onPopup)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("•••", color = Paper, fontWeight = FontWeight.Bold)
            }
        }
        if (account.taskLabel.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "tugas: ${account.taskLabel}",
                color = Paper.copy(alpha = 0.9f),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "SISA KUOTA",
                    color = Paper.copy(alpha = 0.75f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    letterSpacing = 2.sp,
                )
                Text(
                    when (val quota = currentQuotaState()) {
                        QuotaState.Unavailable -> "belum tersedia"
                        is QuotaState.Known -> quota.label
                    },
                    color = Paper,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (account.lastOpenedAtMillis == 0L) {
                        "belum pernah dibuka"
                    } else {
                        "terakhir dibuka ${formatTime(account.lastOpenedAtMillis)}"
                    },
                    color = Paper.copy(alpha = 0.8f),
                    fontSize = 12.sp,
                )
            }
            Button(
                onClick = onOpen,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Ink, contentColor = AmberSoft
                ),
            ) { Text("Masuk akun  →", fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            networkCardLabel(settings),
            color = Paper.copy(alpha = 0.75f),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun SmallCard(
    account: MuseAccount,
    settings: AccountNetworkSettings,
    onOpen: () -> Unit,
    onPopup: () -> Unit,
) {
    val theme = themeFor(account)
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Panel)
            .border(1.dp, PanelEdge, RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarBadge(account, 44, 20)
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier.size(9.dp).clip(CircleShape)
                    .background(
                        when {
                            settings.emergencyDisconnected -> Danger
                            !settings.networkOn -> Muted
                            account.lastOpenedAtMillis > 0L -> OkGreen
                            else -> theme.accent
                        }
                    )
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "•••",
                color = Muted,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable(onClick = onPopup)
                    .padding(horizontal = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            account.displayName,
            color = Paper,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            statusLabel(account, settings),
            color = Muted,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(PanelEdge)
        ) {
            // Kuota belum ada sumber terbukti: bar kosong, bukan angka karangan.
            if (currentQuotaState() is QuotaState.Known) {
                Box(
                    modifier = Modifier.fillMaxWidth(0.6f).height(4.dp)
                        .background(theme.accent)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "kuota " + when (val quota = currentQuotaState()) {
                QuotaState.Unavailable -> "belum tersedia"
                is QuotaState.Known -> quota.label
            },
            color = Muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
        )
    }
}

// ------------------------------------------------------------- Bottom nav

@Composable
private fun BottomNav(tab: Tab, onTab: (Tab) -> Unit, onAdd: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().background(Panel)
            .border(1.dp, PanelEdge)
            .padding(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavItem(Tab.BERANDA, tab, Modifier.weight(1f)) { onTab(Tab.BERANDA) }
            NavItem(Tab.MONITOR, tab, Modifier.weight(1f)) { onTab(Tab.MONITOR) }
            Box(
                modifier = Modifier.size(54.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(listOf(AmberSoft, Amber))
                    )
                    .clickable(onClick = onAdd),
                contentAlignment = Alignment.Center,
            ) {
                Text("+", color = Ink, fontSize = 30.sp, fontWeight = FontWeight.Black)
            }
            NavItem(Tab.SESI, tab, Modifier.weight(1f)) { onTab(Tab.SESI) }
            NavItem(Tab.PENGATURAN, tab, Modifier.weight(1f)) { onTab(Tab.PENGATURAN) }
        }
    }
}

@Composable
private fun NavItem(tab: Tab, current: Tab, modifier: Modifier, onClick: () -> Unit) {
    val selected = tab == current
    Column(
        modifier = modifier.clickable(onClick = onClick).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            tab.icon,
            color = if (selected) Amber else Muted,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            tab.label,
            color = if (selected) Amber else Muted,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

// ------------------------------------------------- Sheet tambah/ubah akun

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountSheet(
    title: String,
    initial: MuseAccount?,
    defaultTheme: Int,
    openAfterAddDefault: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String, task: String, avatar: String, theme: Int, openAfter: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.displayName ?: "") }
    var task by remember { mutableStateOf(initial?.taskLabel ?: "") }
    var avatar by remember { mutableStateOf(initial?.avatarSymbol ?: "") }
    var theme by remember {
        mutableStateOf(
            Math.floorMod(initial?.colorTheme ?: defaultTheme, VamosThemes.size)
        )
    }
    val preview = MuseAccount(
        id = initial?.id ?: "preview",
        displayName = name.ifBlank { "Akun" },
        createdAtMillis = 0L,
        avatarSymbol = avatar,
        colorTheme = theme,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Panel,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(title, color = Paper, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(preview, 56, 26)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        name.ifBlank { "Nama akun" },
                        color = Paper,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "tema ${VamosThemes[theme].name} · profil terisolasi",
                        color = Muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Nama akun") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = task,
                onValueChange = { task = it },
                label = { Text("Label tugas (opsional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Avatar", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                AvatarSymbols.forEach { symbol ->
                    val selected = avatar == symbol
                    Box(
                        modifier = Modifier.size(46.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (selected) Amber else Ink)
                            .border(
                                1.dp,
                                if (selected) Amber else PanelEdge,
                                RoundedCornerShape(13.dp)
                            )
                            .clickable { avatar = symbol },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            symbol.ifBlank { preview.badgeLetter },
                            color = if (selected) Ink else Paper,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }
            Text("Tema warna", color = Muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                VamosThemes.forEachIndexed { index, t ->
                    Box(
                        modifier = Modifier.size(42.dp)
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(t.from, t.to)))
                            .border(
                                if (theme == index) 3.dp else 1.dp,
                                if (theme == index) Paper else PanelEdge,
                                CircleShape
                            )
                            .clickable { theme = index }
                    )
                }
            }
            Text(
                "Login dilakukan di halaman Muse di dalam profil akun ini. " +
                    "Vamos tidak menyimpan password.",
                color = Muted,
                fontSize = 13.sp,
            )
            if (initial == null) {
                Button(
                    onClick = {
                        onConfirm(name.trim(), task.trim(), avatar, theme, true)
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Ink
                    ),
                ) {
                    Text(
                        "Buat & langsung buka",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                }
                TextButton(
                    onClick = {
                        onConfirm(
                            name.trim(), task.trim(), avatar, theme, openAfterAddDefault
                        )
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Buat saja", color = Amber) }
            } else {
                Button(
                    onClick = {
                        onConfirm(name.trim(), task.trim(), avatar, theme, false)
                    },
                    enabled = name.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Ink
                    ),
                ) { Text("Simpan perubahan", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
            }
        }
    }
}

// ------------------------------------------------------------ Popup akun

@Composable
private fun AccountPopup(
    account: MuseAccount,
    settings: AccountNetworkSettings,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    onNetworkChange: (AccountNetworkSettings) -> Unit,
) {
    val theme = themeFor(account)
    var showNetwork by remember(account.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarBadge(account, 50, 22)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        account.displayName,
                        color = Paper,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        statusLabel(account, settings),
                        color = theme.accent,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                InfoRow(
                    "Sisa token / kuota",
                    when (val quota = currentQuotaState()) {
                        QuotaState.Unavailable ->
                            "belum tersedia — belum ada sumber resmi terhubung"
                        is QuotaState.Known -> quota.label
                    }
                )
                InfoRow(
                    "Terakhir dibuka",
                    if (account.lastOpenedAtMillis == 0L) {
                        "belum pernah"
                    } else {
                        formatTime(account.lastOpenedAtMillis)
                    }
                )
                InfoRow("Dibuat", formatTime(account.createdAtMillis))
                if (account.taskLabel.isNotBlank()) {
                    InfoRow("Label tugas", account.taskLabel)
                }
                InfoRow("Jaringan", networkCardLabel(settings))
                TextButton(onClick = { showNetwork = !showNetwork }) {
                    Text(
                        if (showNetwork) "Tutup pengaturan jaringan"
                        else "Pengaturan jaringan akun ini",
                        color = Amber,
                    )
                }
                if (showNetwork) {
                    AccountNetworkSection(settings, onNetworkChange)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onEdit) {
                        Text("Avatar / nama", color = Muted)
                    }
                    TextButton(onClick = onReset) {
                        Text("Reset sesi", color = Muted)
                    }
                    TextButton(onClick = onDelete) {
                        Text("Hapus", color = Danger)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOpen,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Ink
                ),
            ) { Text("Masuk akun  →", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Tutup", color = Muted) }
        },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column {
        Text(
            label.uppercase(),
            color = Muted,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            letterSpacing = 1.sp,
        )
        Text(value, color = Paper, fontSize = 14.sp)
    }
}

// ------------------------------------------- Jaringan per akun (di popup)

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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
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
                        containerColor = if (selected) Amber else Ink,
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
                        "(atur di Pengaturan → Network & Security). Tanpa " +
                        "konfigurasi, halaman ditahan."
                AccountNetworkMode.TUNNEL ->
                    "Tunnel belum ada endpoint yang disetujui — halaman ditahan."
            },
            color = Muted,
            fontSize = 12.sp,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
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
                    onChange(settings.copy(emergencyDisconnected = true))
                }) {
                    Text("Emergency Disconnect", color = Danger, fontSize = 12.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Monitor

@Composable
private fun ScreenHeader(title: String, subtitle: String) {
    Spacer(Modifier.height(22.dp))
    Text(title, color = Paper, fontSize = 26.sp, fontWeight = FontWeight.Black)
    Text(
        subtitle,
        color = Amber,
        fontFamily = FontFamily.Monospace,
        fontSize = 12.sp,
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun PanelBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Panel)
            .border(1.dp, PanelEdge, RoundedCornerShape(18.dp))
            .padding(16.dp)
    ) { content() }
}

@Composable
private fun MonitorScreen(
    accounts: List<MuseAccount>,
    activityStore: ActivityStore,
    settingsFor: (MuseAccount) -> AccountNetworkSettings,
) {
    val context = LocalContext.current
    var refreshTick by remember { mutableStateOf(0) }
    val monitor = remember(refreshTick, accounts.size) {
        readMonitor(context, activeWebViews = 0, profileCount = accounts.size)
    }
    var pingMs by remember { mutableStateOf<Long?>(null) }
    var pingState by remember { mutableStateOf("mengukur…") }

    fun measurePing() {
        pingState = "mengukur…"
        pingMs = null
        Thread {
            val result = runCatching {
                val start = System.nanoTime()
                val conn = URL("https://muse.ai").openConnection()
                    as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.requestMethod = "HEAD"
                conn.instanceFollowRedirects = false
                val code = conn.responseCode
                conn.disconnect()
                if (code <= 0) error("tidak ada respons")
                (System.nanoTime() - start) / 1_000_000
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                result.onSuccess {
                    pingMs = it
                    pingState = "muse.ai terjangkau"
                }.onFailure {
                    pingState = "tidak terjangkau: ${it.message ?: "gagal"}"
                }
            }
        }.start()
    }

    LaunchedEffect(Unit) { measurePing() }

    // Aktivitas 7 hari dari riwayat buka nyata yang tercatat di perangkat.
    val dayCounts = remember(refreshTick, accounts) {
        val counts = IntArray(7)
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStart = cal.timeInMillis
        accounts.forEach { account ->
            activityStore.load(account.id).forEach { ts ->
                val diffDays = ((todayStart - ts) / (24L * 60 * 60 * 1000)).toInt()
                val index = when {
                    ts >= todayStart -> 6
                    diffDays in 0..5 -> 5 - diffDays
                    else -> -1
                }
                if (index in 0..6) counts[index]++
            }
        }
        counts.toList()
    }
    val dayLabels = remember {
        val fmt = SimpleDateFormat("EEE", Locale("id", "ID"))
        (6 downTo 0).map { back ->
            fmt.format(Date(System.currentTimeMillis() - back * 24L * 60 * 60 * 1000))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Monitor", "angka nyata dari perangkat ini") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "PING MUSE.AI",
                                color = Muted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                letterSpacing = 2.sp,
                            )
                            Text(
                                pingMs?.let { "$it ms" } ?: "—",
                                color = Paper,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Black,
                            )
                            Text(pingState, color = Muted, fontSize = 12.sp)
                        }
                        TextButton(onClick = {
                            refreshTick++
                            measurePing()
                        }) { Text("Ukur lagi", color = Amber) }
                    }
                    RamBar(
                        "RAM aplikasi",
                        "${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB",
                        if (monitor.appHeapMaxMb > 0) {
                            monitor.appHeapUsedMb.toFloat() / monitor.appHeapMaxMb
                        } else {
                            0f
                        },
                    )
                    RamBar(
                        "RAM HP",
                        "${monitor.deviceRamUsedPercent}% terpakai",
                        monitor.deviceRamUsedPercent / 100f,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        InfoRow("Profil terisolasi", "${monitor.profileCount}")
                        InfoRow("Akun", "${accounts.size}")
                    }
                }
            }
        }
        item {
            PanelBox {
                Column {
                    Text(
                        "AKTIVITAS 7 HARI · KALI AKUN DIBUKA",
                        color = Muted,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    val maxCount = (dayCounts.maxOrNull() ?: 0).coerceAtLeast(1)
                    Row(
                        modifier = Modifier.fillMaxWidth().height(96.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        dayCounts.forEachIndexed { index, count ->
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                            ) {
                                Text(
                                    "$count",
                                    color = if (count > 0) AmberSoft else Muted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .height(
                                            (8 + 56 * count / maxCount).dp
                                        )
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(
                                            if (index == 6) {
                                                Brush.verticalGradient(
                                                    listOf(AmberSoft, Amber)
                                                )
                                            } else {
                                                Brush.verticalGradient(
                                                    listOf(PanelEdge, PanelEdge)
                                                )
                                            }
                                        )
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    dayLabels[index],
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Dihitung dari riwayat buka yang tercatat di perangkat " +
                            "ini sejak versi ini terpasang.",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                }
            }
        }
        item {
            Text(
                "STATUS & KUOTA PER AKUN",
                color = Muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
            )
        }
        if (accounts.isEmpty()) {
            item { Text("Belum ada akun.", color = Muted) }
        }
        items(accounts, key = { it.id }) { account ->
            PanelBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarBadge(account, 42, 18)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            account.displayName,
                            color = Paper,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            statusLabel(account, settingsFor(account)),
                            color = Muted,
                            fontSize = 12.sp,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            when (val quota = currentQuotaState()) {
                                QuotaState.Unavailable -> "kuota —"
                                is QuotaState.Known -> quota.label
                            },
                            color = AmberSoft,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                        Text(
                            if (account.lastOpenedAtMillis == 0L) {
                                "belum dibuka"
                            } else {
                                formatTime(account.lastOpenedAtMillis)
                            },
                            color = Muted,
                            fontSize = 11.sp,
                        )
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
            Text(label, color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Text(
                value,
                color = Paper,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier.fillMaxWidth().height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Ink)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Brush.horizontalGradient(listOf(Amber, AmberSoft)))
            )
        }
    }
}

// -------------------------------------------------------------- Sesi & RAM

@Composable
private fun SessionScreen(
    accounts: List<MuseAccount>,
    onOpen: (MuseAccount) -> Unit,
    onCloseSession: (MuseAccount) -> Unit,
    onReset: (MuseAccount) -> Unit,
) {
    val context = LocalContext.current
    var freedNote by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    val monitor = remember(refreshTick, accounts.size) {
        readMonitor(context, activeWebViews = 0, profileCount = accounts.size)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Sesi & RAM", "tab, cookie tersimpan, dan memori") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RamBar(
                        "RAM aplikasi",
                        "${monitor.appHeapUsedMb}/${monitor.appHeapMaxMb} MB",
                        if (monitor.appHeapMaxMb > 0) {
                            monitor.appHeapUsedMb.toFloat() / monitor.appHeapMaxMb
                        } else {
                            0f
                        },
                    )
                    RamBar(
                        "RAM HP",
                        "${monitor.deviceRamUsedPercent}% terpakai",
                        monitor.deviceRamUsedPercent / 100f,
                    )
                    Button(
                        onClick = {
                            val before = readMonitor(context, 0, accounts.size)
                                .appHeapUsedMb
                            accounts.forEach { onCloseSession(it) }
                            System.gc()
                            val after = readMonitor(context, 0, accounts.size)
                                .appHeapUsedMb
                            freedNote = "Semua tab akun ditutup. Heap aplikasi " +
                                "$before MB → $after MB. Sesi login tetap " +
                                "tersimpan di profil masing-masing."
                            refreshTick++
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink
                        ),
                    ) { Text("Bebaskan RAM — tutup semua tab", fontWeight = FontWeight.Bold) }
                    freedNote?.let { Text(it, color = Muted, fontSize = 12.sp) }
                }
            }
        }
        item {
            Text(
                "TAB & COOKIE PER AKUN",
                color = Muted,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                letterSpacing = 1.sp,
            )
        }
        if (accounts.isEmpty()) {
            item { Text("Belum ada akun.", color = Muted) }
        }
        items(accounts, key = { it.id }) { account ->
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarBadge(account, 42, 18)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                account.displayName,
                                color = Paper,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (account.lastOpenedAtMillis == 0L) {
                                    "belum pernah dibuka · belum ada cookie"
                                } else {
                                    "cookie & login tersimpan di profil " +
                                        "terisolasi (tidak dibaca Vamos)"
                                },
                                color = Muted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onOpen(account) }) {
                            Text("Buka tab", color = Amber)
                        }
                        TextButton(onClick = { onCloseSession(account) }) {
                            Text("Tutup tab", color = Muted)
                        }
                        TextButton(onClick = { onReset(account) }) {
                            Text("Hapus cookie / reset sesi", color = Danger)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

// -------------------------------------------------------------- Pengaturan

@Composable
private fun SettingsScreen(
    accountCount: Int,
    confirmEmergency: Boolean,
    onConfirmEmergency: (Boolean) -> Unit,
    openAfterAdd: Boolean,
    onOpenAfterAdd: (Boolean) -> Unit,
    onNetwork: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { ScreenHeader("Pengaturan", "Vamos Agent · versi 0.2.0") }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SettingToggle(
                        title = "Konfirmasi emergency disconnect",
                        subtitle = "Minta konfirmasi sebelum memutus darurat " +
                            "jaringan akun, supaya tidak terpencet tidak sengaja.",
                        checked = confirmEmergency,
                        onChecked = onConfirmEmergency,
                    )
                    SettingToggle(
                        title = "Buka akun setelah dibuat",
                        subtitle = "Tombol \"Buat saja\" ikut membuka akun baru " +
                            "untuk login.",
                        checked = openAfterAdd,
                        onChecked = onOpenAfterAdd,
                    )
                }
            }
        }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Network & Security",
                        color = Paper,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Text(
                        "Proxy per akun, status koneksi jujur, dan emergency " +
                            "disconnect. Pengaturan satu akun tidak mengubah " +
                            "akun lain.",
                        color = Muted,
                        fontSize = 13.sp,
                    )
                    Button(
                        onClick = onNetwork,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Ink
                        ),
                    ) { Text("Buka Network & Security", fontWeight = FontWeight.Bold) }
                }
            }
        }
        item {
            PanelBox {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    InfoRow("Akun tersimpan", "$accountCount akun di perangkat ini")
                    InfoRow(
                        "Kuota / sisa token",
                        "belum tersedia — belum ada sumber resmi terhubung, " +
                            "Vamos tidak mengarang angka"
                    )
                    InfoRow(
                        "Privasi",
                        "password tidak disimpan Vamos; sesi login hidup di " +
                            "profil WebView terisolasi tiap akun"
                    )
                    InfoRow(
                        "Isolasi",
                        "tiap akun profil + proses browser sendiri; jaringan " +
                            "per akun, bukan global"
                    )
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = Paper, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(subtitle, color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChecked,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink,
                checkedTrackColor = Amber,
                uncheckedThumbColor = Muted,
                uncheckedTrackColor = Ink,
            ),
        )
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")).format(Date(millis))
