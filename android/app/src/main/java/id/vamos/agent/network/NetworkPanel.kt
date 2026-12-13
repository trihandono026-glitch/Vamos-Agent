package id.vamos.agent.network

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.vamos.agent.MuseAccount

/*
 * Network & Security panel (P2) — simple, honest, no promises it cannot keep.
 * Shows configuration and actual state separately. No endpoint is integrated
 * until the owner approves one, so nothing here claims "connected".
 */

// Light palette matching ruang web / MainActivity.
private val Ink = Color(0xFF162033)
private val Panel = Color.White
private val PanelEdge = Color(0xFFD9E2EF)
private val Amber = Color(0xFFF5A623)
private val Paper = Color(0xFF162033)
private val Muted = Color(0xFF68778D)
private val Danger = Color(0xFFD64541)

fun vpnStateLabel(state: VpnState): String = when (state) {
    VpnState.NotConfigured -> "belum dikonfigurasi"
    VpnState.ConfiguredNotConnected -> "terkonfigurasi · belum terhubung"
    VpnState.Connecting -> "menghubungkan…"
    VpnState.Connected -> "terhubung (terverifikasi runtime)"
    is VpnState.Reconnecting -> "menyambung ulang ${state.attempt}/${state.maxAttempts}"
    VpnState.EmergencyDisconnected -> "diputus darurat"
    is VpnState.Failed -> "gagal: ${state.reason}"
}

fun proxyStateLabel(state: ProxyState): String = when (state) {
    ProxyState.NotConfigured -> "belum dikonfigurasi"
    ProxyState.ConfiguredNotConnected -> "terkonfigurasi · belum terhubung"
    ProxyState.Applying -> "menerapkan…"
    ProxyState.AppliedUnverified -> "diterapkan · belum terverifikasi"
    is ProxyState.Verified -> "terverifikasi: ${state.evidence}"
    is ProxyState.Reconnecting -> "menyambung ulang ${state.attempt}/${state.maxAttempts}"
    ProxyState.EmergencyDisconnected -> "diputus darurat"
    is ProxyState.Failed -> "gagal: ${state.reason}"
}

@Composable
fun NetworkPanel(
    accounts: List<MuseAccount>,
    manager: NetworkManager,
    onConfigsChanged: () -> Unit,
    onClose: () -> Unit,
) {
    var editingAccount by remember { mutableStateOf<MuseAccount?>(null) }
    var refresh by remember { mutableStateOf(0) }

    fun bump() {
        refresh++
        onConfigsChanged()
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("‹ Akun", color = Amber) }
            Text(
                "Network & Security",
                color = Paper,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Atur koneksi akunmu sendiri. Konfigurasi tersimpan bukan berarti " +
                "terhubung — status aktual ditampilkan apa adanya. Panel ini " +
                "tidak menjanjikan bebas pembatasan atau anti-ban.",
            color = Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(16.dp))

        // Global VPN state: honest until a tunnel endpoint is approved.
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Panel)
                .border(1.dp, PanelEdge, RoundedCornerShape(14.dp))
                .padding(16.dp)
        ) {
            Text("VPN GLOBAL", color = Muted, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            Text(
                vpnStateLabel(manager.vpnState),
                color = Paper,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
            )
            Text(
                "Endpoint VPN belum disetujui, tunnel belum aktif.",
                color = Muted,
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(14.dp))

        if (accounts.isEmpty()) {
            Text("Belum ada akun. Tambah akun dulu untuk mengatur proxy per akun.", color = Muted)
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(accounts, key = { it.id }) { account ->
                    val config = manager.configFor(account.id)
                    val state = manager.proxyStateFor(account.id)
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Panel)
                            .border(1.dp, PanelEdge, RoundedCornerShape(14.dp))
                            .padding(16.dp)
                    ) {
                        Text(account.displayName, color = Paper, fontWeight = FontWeight.Bold)
                        Text(
                            if (config == null) {
                                "proxy: belum dikonfigurasi"
                            } else {
                                "proxy: ${config.type} ${config.host}:${config.port}" +
                                    if (config.regionLabel.isBlank()) "" else " · ${config.regionLabel}"
                            },
                            color = Muted,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                        Text(
                            "status: ${proxyStateLabel(state)}",
                            color = Amber,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                        Row {
                            TextButton(onClick = { editingAccount = account }) {
                                Text(if (config == null) "Atur proxy" else "Ubah proxy", color = Amber)
                            }
                            if (config != null) {
                                TextButton(onClick = {
                                    manager.clearConfig(account.id)
                                    bump()
                                }) { Text("Hapus", color = Danger) }
                            }
                            if (state == ProxyState.EmergencyDisconnected) {
                                TextButton(onClick = {
                                    manager.resetAfterEmergency(account.id)
                                    bump()
                                }) { Text("Siapkan lagi", color = Muted) }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = {
                manager.emergencyDisconnect()
                bump()
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Paper),
        ) {
            Text("Emergency Disconnect", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Memutus jalur jaringan Vamos seketika dan menghentikan reconnect. " +
                "Konfigurasi tersimpan tidak dihapus.",
            color = Muted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(20.dp))
    }

    editingAccount?.let { account ->
        ProxyConfigDialog(
            account = account,
            initial = manager.configFor(account.id),
            onDismiss = { editingAccount = null },
            onSave = { config ->
                val errors = manager.saveConfig(config)
                if (errors.isEmpty()) {
                    editingAccount = null
                    bump()
                }
                errors
            },
        )
    }
}

@Composable
private fun ProxyConfigDialog(
    account: MuseAccount,
    initial: ProxyConfig?,
    onDismiss: () -> Unit,
    onSave: (ProxyConfig) -> List<String>,
) {
    var type by remember { mutableStateOf(initial?.type ?: ProxyType.SOCKS) }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var port by remember { mutableStateOf((initial?.port ?: ProxyType.SOCKS.defaultPort).toString()) }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf("") }
    var region by remember { mutableStateOf(initial?.regionLabel ?: "") }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Proxy ${account.displayName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProxyType.entries.forEach { candidate ->
                        TextButton(onClick = {
                            type = candidate
                            if (port.isBlank() || ProxyType.entries.any { it.defaultPort.toString() == port }) {
                                port = candidate.defaultPort.toString()
                            }
                        }) {
                            Text(
                                candidate.name,
                                color = if (candidate == type) Amber else Muted,
                                fontWeight = if (candidate == type) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host proxy milikmu") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (opsional)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (tidak disimpan)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
                OutlinedTextField(
                    value = region,
                    onValueChange = { region = it },
                    label = { Text("Label region (opsional)") },
                    singleLine = true,
                )
                Text(
                    "Hanya pakai endpoint milikmu atau layanan sah. Password " +
                        "hanya di memori, tidak masuk log/snapshot/ekspor.",
                    color = Muted,
                    fontSize = 12.sp,
                )
                errors.forEach { error ->
                    Text(error, color = Danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                errors = onSave(
                    ProxyConfig(
                        accountId = account.id,
                        type = type,
                        host = host.trim(),
                        port = port.toIntOrNull() ?: 0,
                        username = username.trim(),
                        regionLabel = region.trim(),
                        password = password.ifEmpty { null },
                    )
                )
            }) { Text("Simpan konfigurasi") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        },
    )
}
