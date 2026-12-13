package id.vamos.agent.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4.1: network control is per account. One account's mode, on/off, or
 * emergency disconnect must never change another account's state, and
 * every unproven path fails closed instead of loading direct.
 */
class PerAccountNetworkTest {

    private fun control(
        id: String = "a",
        hasProxy: Boolean = true,
        supported: Boolean = true,
    ) = AccountNetworkControl(id, hasProxy, supported)

    @Test
    fun `default is normal direct and may load`() {
        val c = control()
        assertEquals(AccountNetworkMode.NORMAL, c.mode)
        assertEquals(AccountNetworkState.Normal, c.state)
        assertTrue(c.mayLoadPage)
    }

    @Test
    fun `proxy applies then is unverified, never claimed verified`() {
        val c = control()
        assertEquals(
            AccountNetworkState.ProxyApplying,
            c.selectMode(AccountNetworkMode.PROXY),
        )
        assertFalse(c.mayLoadPage)
        c.onProxyApplied()
        assertEquals(AccountNetworkState.ProxyAppliedUnverified, c.state)
        assertTrue(c.mayLoadPage)
        assertTrue(c.statusLabel().contains("belum terverifikasi"))
    }

    @Test
    fun `proxy without config fails closed`() {
        val c = control(hasProxy = false)
        val state = c.selectMode(AccountNetworkMode.PROXY)
        assertTrue(state is AccountNetworkState.Failed)
        assertFalse(c.mayLoadPage)
    }

    @Test
    fun `proxy unsupported by webview fails closed`() {
        val c = control(supported = false)
        val state = c.selectMode(AccountNetworkMode.PROXY)
        assertTrue(state is AccountNetworkState.Failed)
        assertFalse(c.mayLoadPage)
    }

    @Test
    fun `tunnel without endpoint fails closed, no direct fallback`() {
        val c = control()
        assertEquals(
            AccountNetworkState.TunnelNotConfigured,
            c.selectMode(AccountNetworkMode.TUNNEL),
        )
        assertFalse(c.mayLoadPage)
    }

    @Test
    fun `off holds page, on returns to selected mode`() {
        val c = control()
        c.selectMode(AccountNetworkMode.PROXY)
        c.onProxyApplied()
        c.switchOff()
        assertEquals(AccountNetworkState.Off, c.state)
        assertFalse(c.mayLoadPage)
        assertEquals(AccountNetworkState.ProxyApplying, c.switchOn())
    }

    @Test
    fun `emergency disconnect is per account and fail closed until rearm`() {
        val a = control("a")
        val b = control("b")
        a.selectMode(AccountNetworkMode.PROXY)
        a.onProxyApplied()
        b.selectMode(AccountNetworkMode.PROXY)
        b.onProxyApplied()

        a.emergencyDisconnect()

        assertEquals(AccountNetworkState.EmergencyDisconnected, a.state)
        assertFalse(a.mayLoadPage)
        // The other account is untouched.
        assertEquals(AccountNetworkState.ProxyAppliedUnverified, b.state)
        assertTrue(b.mayLoadPage)

        // Mode changes cannot sneak out of emergency state.
        assertEquals(
            AccountNetworkState.EmergencyDisconnected,
            a.selectMode(AccountNetworkMode.NORMAL),
        )
        assertEquals(AccountNetworkState.Normal, a.rearm())
        assertTrue(a.mayLoadPage)
    }

    @Test
    fun `proxy failure auto-reconnects bounded, page held, then fails`() {
        val c = control()
        c.selectMode(AccountNetworkMode.PROXY)
        // Auto-reconnect (default on): bounded retry, page still held.
        assertTrue(c.onProxyFailed("callback gagal") != null)
        assertTrue(c.state is AccountNetworkState.Reconnecting)
        assertFalse(c.mayLoadPage)
        assertTrue(c.statusLabel().contains("reconnect otomatis"))
        // Exhaust the bounded policy: fail closed with the reason.
        var delay: Long? = 0L
        var guard = 0
        while (delay != null && guard++ < 10) {
            assertTrue(c.onReconnectDue(c.reconnectGeneration))
            delay = c.onProxyFailed("callback gagal")
        }
        assertTrue(c.state is AccountNetworkState.Failed)
        assertFalse(c.mayLoadPage)
        assertTrue(c.statusLabel().contains("callback gagal"))
    }

    @Test
    fun `browser slots are stable and cover both processes`() {
        val ids = (1..50).map { "account-$it" }
        ids.forEach { id ->
            assertEquals(BrowserSlots.slotFor(id), BrowserSlots.slotFor(id))
            assertTrue(BrowserSlots.slotFor(id) in 0 until BrowserSlots.SLOT_COUNT)
        }
        assertEquals("browser_a", BrowserSlots.processSuffix(0))
        assertEquals("browser_b", BrowserSlots.processSuffix(1))
        // Both slots actually get used across accounts.
        assertEquals(setOf(0, 1), ids.map { BrowserSlots.slotFor(it) }.toSet())
    }
}
