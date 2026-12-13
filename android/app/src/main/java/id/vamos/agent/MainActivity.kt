package id.vamos.agent

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.viewinterop.AndroidView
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

private const val MUSE_HOME = "https://muse.ai"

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
    var openAccountId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<MuseAccount?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MuseAccount?>(null) }
    var showUnsupported by remember { mutableStateOf(false) }

    fun persist(next: List<MuseAccount>) {
        accounts = next
        store.save(next)
    }

    val openAccount = accounts.firstOrNull { it.id == openAccountId }
    if (openAccount != null) {
        AccountWebScreen(
            account = openAccount,
            onClose = { openAccountId = null },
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
        MonitorStrip(activeWebViews = 0)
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
                items(accounts, key = { it.id }) { account ->
                    AccountRow(
                        account = account,
                        onOpen = {
                            if (!ProfileGate.isMultiProfileSupported()) {
                                showUnsupported = true
                            } else {
                                persist(
                                    accounts.map {
                                        if (it.id == account.id) {
                                            it.copy(lastOpenedAtMillis = System.currentTimeMillis())
                                        } else {
                                            it
                                        }
                                    }
                                )
                                openAccountId = account.id
                            }
                        },
                        onEdit = { editing = account },
                        onDelete = { deleting = account },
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
        Spacer(Modifier.height(14.dp))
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
                    ProfileGate.deleteProfile(account)
                    persist(accounts.filterNot { it.id == account.id })
                    deleting = null
                }) { Text("Hapus", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Batal") }
            },
        )
    }

    if (showUnsupported) {
        AlertDialog(
            onDismissRequest = { showUnsupported = false },
            title = { Text("Isolasi profil tidak didukung") },
            text = {
                Text(
                    "Android System WebView di perangkat ini belum mendukung profil " +
                        "terpisah per akun. Vamos menolak membuka akun agar sesi antar " +
                        "akun tidak tercampur. Perbarui Android System WebView, lalu coba lagi."
                )
            },
            confirmButton = {
                TextButton(onClick = { showUnsupported = false }) { Text("Mengerti") }
            },
        )
    }
}

@Composable
private fun MonitorStrip(activeWebViews: Int) {
    val context = LocalContext.current
    val monitor = remember(activeWebViews) { readMonitor(context, activeWebViews) }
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
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(1.dp, PanelEdge, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen)
            .padding(16.dp),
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun AccountWebScreen(account: MuseAccount, onClose: () -> Unit) {
    var webView by remember(account.id) { mutableStateOf<WebView?>(null) }
    var profileAttached by remember(account.id) { mutableStateOf<Boolean?>(null) }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onClose()
    }

    DisposableEffect(account.id) {
        onDispose {
            // Free the WebView; the login session persists in the profile.
            webView?.destroy()
            webView = null
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Panel).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("‹ Akun", color = Amber) }
            Text(
                account.displayName,
                color = Paper,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { webView?.loadUrl(MUSE_HOME) }) { Text("Beranda", color = Muted) }
            TextButton(onClick = { webView?.reload() }) { Text("Muat ulang", color = Muted) }
        }

        if (profileAttached == false) {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Isolasi profil tidak bisa dipastikan di perangkat ini, jadi akun " +
                        "tidak dibuka. Perbarui Android System WebView, lalu coba lagi.",
                    color = Paper,
                )
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                // Keep https navigation (incl. login redirects) inside
                                // this account's profile; block other schemes.
                                return request.url.scheme != "https"
                            }
                        }
                        // Gate: attach the isolated profile BEFORE any page loads.
                        profileAttached = ProfileGate.attachProfile(this, account)
                        if (profileAttached == true) {
                            loadUrl(MUSE_HOME)
                        }
                        webView = this
                    }
                },
            )
        }
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale("id", "ID")).format(Date(millis))
