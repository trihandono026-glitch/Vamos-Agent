package id.vamos.agent.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkManagerTest {

    private fun config(
        accountId: String = "a",
        host: String = "proxy.example.com",
        password: String? = "rahasia-123",
    ) = ProxyConfig(
        accountId = accountId,
        type = ProxyType.SOCKS,
        host = host,
        port = 1080,
        username = "awang",
        regionLabel = "SG",
        password = password,
    )

    @Test
    fun savedConfigIsNotAConnection() {
        val manager = NetworkManager()
        assertEquals(ProxyState.NotConfigured, manager.proxyStateFor("a"))
        assertTrue(manager.saveConfig(config()).isEmpty())
        assertEquals(ProxyState.ConfiguredNotConnected, manager.proxyStateFor("a"))
        assertEquals(VpnState.NotConfigured, manager.vpnState)
    }

    @Test
    fun invalidConfigRejected() {
        val manager = NetworkManager()
        assertTrue(manager.saveConfig(config(host = "https://x.example.com/path")).isNotEmpty())
        assertTrue(manager.saveConfig(config().copy(port = 70000)).isNotEmpty())
        assertEquals(ProxyState.NotConfigured, manager.proxyStateFor("a"))
    }

    @Test
    fun hostValidation() {
        assertTrue(ProxyConfig.isValidHost("proxy.example.com"))
        assertTrue(ProxyConfig.isValidHost("203.0.113.10"))
        assertTrue(ProxyConfig.isValidHost("[2001:db8::1]"))
        assertFalse(ProxyConfig.isValidHost("user@proxy.example.com"))
        assertFalse(ProxyConfig.isValidHost("proxy.example.com:1080"))
        assertFalse(ProxyConfig.isValidHost(""))
    }

    @Test
    fun verifiedRequiresAppliedAndEvidence() {
        val manager = NetworkManager()
        manager.saveConfig(config())
        assertFalse(manager.markVerified("a", "IP keluar berubah"))
        assertTrue(manager.requestApply("a"))
        assertFalse(manager.markVerified("a", "IP keluar berubah"))
        assertTrue(manager.markAppliedUnverified("a"))
        assertEquals(ProxyState.AppliedUnverified, manager.proxyStateFor("a"))
        assertFalse(manager.markVerified("a", ""))
        assertTrue(manager.markVerified("a", "IP keluar teramati sesuai proxy"))
        assertTrue(manager.proxyStateFor("a") is ProxyState.Verified)
    }

    @Test
    fun newConfigInvalidatesVerifiedClaim() {
        val manager = NetworkManager()
        manager.saveConfig(config())
        manager.requestApply("a")
        manager.markAppliedUnverified("a")
        manager.markVerified("a", "bukti")
        manager.saveConfig(config(host = "lain.example.com"))
        assertEquals(ProxyState.ConfiguredNotConnected, manager.proxyStateFor("a"))
    }

    @Test
    fun passwordNeverInSnapshotEventsOrToString() {
        val manager = NetworkManager()
        manager.saveConfig(config())
        val snapshot = manager.exportSnapshotJson()
        assertFalse(snapshot.contains("rahasia-123"))
        assertFalse(snapshot.lowercase().contains("password"))
        assertTrue(snapshot.contains("configured_not_connected"))
        assertFalse(manager.events.toString().contains("rahasia-123"))
        assertFalse(config().toString().contains("rahasia-123"))
        assertNull(manager.redactedConfigs().single().password)
    }

    @Test
    fun restoreIsPasswordlessAndNotConnected() {
        val manager = NetworkManager()
        manager.restoreConfigs(listOf(config()))
        assertNull(manager.configFor("a")?.password)
        assertEquals(ProxyState.ConfiguredNotConnected, manager.proxyStateFor("a"))
        assertEquals(VpnState.ConfiguredNotConnected, manager.vpnState)
    }

    @Test
    fun reconnectIsBounded() {
        val manager = NetworkManager()
        manager.saveConfig(config())
        manager.requestApply("a")
        manager.markAppliedUnverified("a")
        assertEquals(2_000L, manager.onProxyConnectionLost("a"))
        assertEquals(5_000L, manager.onProxyConnectionLost("a"))
        assertEquals(15_000L, manager.onProxyConnectionLost("a"))
        assertNull(manager.onProxyConnectionLost("a"))
        assertTrue(manager.proxyStateFor("a") is ProxyState.Failed)
        assertTrue(manager.events.any { it is NetworkEvent.ReconnectExhausted })
    }

    @Test
    fun emergencyDisconnectWinsAndBlocksReconnectAndApply() {
        val manager = NetworkManager()
        manager.saveConfig(config())
        manager.requestApply("a")
        manager.markAppliedUnverified("a")
        manager.onProxyConnectionLost("a")
        manager.setVpnState(VpnState.Connected)
        manager.emergencyDisconnect()
        assertEquals(ProxyState.EmergencyDisconnected, manager.proxyStateFor("a"))
        assertEquals(VpnState.EmergencyDisconnected, manager.vpnState)
        assertNull(manager.onProxyConnectionLost("a"))
        assertFalse(manager.requestApply("a"))
        // Config kept; owner re-arms explicitly.
        assertTrue(manager.configFor("a") != null)
        manager.resetAfterEmergency("a")
        assertEquals(ProxyState.ConfiguredNotConnected, manager.proxyStateFor("a"))
        assertTrue(manager.requestApply("a"))
    }

    @Test
    fun vpnReconnectBoundedAndEmergencyStopsIt() {
        val manager = NetworkManager()
        assertNull(manager.onVpnConnectionLost())
        manager.setVpnState(VpnState.Connected)
        assertEquals(2_000L, manager.onVpnConnectionLost())
        manager.emergencyDisconnect()
        assertEquals(VpnState.EmergencyDisconnected, manager.vpnState)
        assertNull(manager.onVpnConnectionLost())
    }

    @Test
    fun perAccountIsolation() {
        val manager = NetworkManager()
        manager.saveConfig(config("a"))
        manager.saveConfig(config("b", host = "b.example.com"))
        manager.requestApply("a")
        manager.markAppliedUnverified("a")
        assertEquals(ProxyState.AppliedUnverified, manager.proxyStateFor("a"))
        assertEquals(ProxyState.ConfiguredNotConnected, manager.proxyStateFor("b"))
        manager.clearConfig("a")
        assertEquals(ProxyState.NotConfigured, manager.proxyStateFor("a"))
        assertTrue(manager.configFor("b") != null)
    }
}
