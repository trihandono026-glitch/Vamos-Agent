package id.vamos.agent.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Awang's requirement: per-account proxy/tunnel auto-finds its configured
 * endpoint and reconnects on its own (bounded); closing the APK or
 * leaving the app must not change an already-configured account —
 * settings persist, restore on open, other accounts untouched.
 */
class AccountNetworkPersistenceTest {

    private fun control(
        id: String = "a",
        restored: AccountNetworkSettings? = null,
        hasProxy: Boolean = true,
    ) = AccountNetworkControl(id, hasProxy, true, restored)

    @Test
    fun `closing and reopening restores proxy mode and reapplies endpoint`() {
        val before = control()
        before.selectMode(AccountNetworkMode.PROXY)
        before.onProxyApplied()
        val saved = before.snapshot(nowMillis = 1_000L)

        // Simulate APK close + reopen: brand-new control, saved settings.
        val after = control(restored = saved)
        assertEquals(AccountNetworkMode.PROXY, after.mode)
        // Auto-finds the configured endpoint again; never claims connected.
        assertEquals(AccountNetworkState.ProxyApplying, after.state)
        assertFalse(after.mayLoadPage)
        after.onProxyApplied()
        assertEquals(AccountNetworkState.ProxyAppliedUnverified, after.state)
        assertTrue(after.mayLoadPage)
    }

    @Test
    fun `off and emergency latch survive reopen, other account untouched`() {
        val a = control("a")
        a.selectMode(AccountNetworkMode.PROXY)
        a.onProxyApplied()
        a.emergencyDisconnect()
        val b = control("b")
        b.selectMode(AccountNetworkMode.PROXY)
        b.onProxyApplied()
        b.switchOff()

        val restoredA = control("a", restored = a.snapshot(2_000L))
        val restoredB = control("b", restored = b.snapshot(2_000L))
        assertEquals(
            AccountNetworkState.EmergencyDisconnected,
            restoredA.state,
        )
        assertFalse(restoredA.mayLoadPage)
        assertEquals(AccountNetworkState.Off, restoredB.state)
        assertEquals(AccountNetworkMode.PROXY, restoredB.mode)
        // Switching B back on returns to its own saved proxy mode.
        assertEquals(AccountNetworkState.ProxyApplying, restoredB.switchOn())
    }

    @Test
    fun `settings codec roundtrips and one corrupt line keeps others`() {
        val settings = listOf(
            AccountNetworkSettings(
                "akun\ta", AccountNetworkMode.PROXY, true, true, false, 10L
            ),
            AccountNetworkSettings(
                "b", AccountNetworkMode.TUNNEL, false, false, true, 20L
            ),
        )
        val encoded = AccountNetworkSettingsCodec.encode(settings)
        val decoded = AccountNetworkSettingsCodec.decode(encoded)
        assertEquals(settings.toSet(), decoded.values.toSet())

        val corrupted = encoded + "\nbaris-rusak-tanpa-tab"
        assertEquals(2, AccountNetworkSettingsCodec.decode(corrupted).size)
        assertTrue(AccountNetworkSettingsCodec.decode(null).isEmpty())
        assertTrue(AccountNetworkSettingsCodec.decode("sampah").isEmpty())
    }

    @Test
    fun `connection lost auto-reconnects bounded then fails closed`() {
        val c = control()
        c.selectMode(AccountNetworkMode.PROXY)
        c.onProxyApplied()

        var delay = c.onConnectionLost("putus")
        assertNotNull(delay)
        assertTrue(c.state is AccountNetworkState.Reconnecting)
        assertFalse(c.mayLoadPage) // held, no direct fallback

        // Each retry re-applies the same configured endpoint; repeated
        // failure exhausts the bounded policy and fails closed.
        var guard = 0
        while (delay != null && guard++ < 10) {
            assertTrue(c.onReconnectDue(c.reconnectGeneration))
            assertEquals(AccountNetworkState.ProxyApplying, c.state)
            delay = c.onProxyFailed("endpoint tidak menjawab")
        }
        assertNull(delay)
        assertTrue(c.state is AccountNetworkState.Failed)
        assertFalse(c.mayLoadPage)
    }

    @Test
    fun `successful reconnect resets attempts`() {
        val c = control()
        c.selectMode(AccountNetworkMode.PROXY)
        c.onProxyApplied()
        assertNotNull(c.onConnectionLost("putus"))
        assertTrue(c.onReconnectDue(c.reconnectGeneration))
        c.onProxyApplied()
        assertEquals(AccountNetworkState.ProxyAppliedUnverified, c.state)
        // Next loss starts again at attempt 1, not exhausted.
        assertNotNull(c.onConnectionLost("putus lagi"))
        val state = c.state as AccountNetworkState.Reconnecting
        assertEquals(1, state.attempt)
    }

    @Test
    fun `off or emergency cancels pending reconnect, stale retry inert`() {
        val c = control()
        c.selectMode(AccountNetworkMode.PROXY)
        c.onProxyApplied()
        assertNotNull(c.onConnectionLost("putus"))
        val staleGeneration = c.reconnectGeneration
        c.emergencyDisconnect()
        assertFalse(c.onReconnectDue(staleGeneration))
        assertEquals(AccountNetworkState.EmergencyDisconnected, c.state)

        val d = control("d")
        d.selectMode(AccountNetworkMode.PROXY)
        d.onProxyApplied()
        assertNotNull(d.onConnectionLost("putus"))
        val gen = d.reconnectGeneration
        d.switchOff()
        assertFalse(d.onReconnectDue(gen))
        assertEquals(AccountNetworkState.Off, d.state)
    }

    @Test
    fun `auto-reconnect off fails immediately and persists`() {
        val c = control()
        c.setAutoReconnect(false)
        c.selectMode(AccountNetworkMode.PROXY)
        c.onProxyApplied()
        assertNull(c.onConnectionLost("putus"))
        assertTrue(c.state is AccountNetworkState.Failed)

        val restored = control(restored = c.snapshot(3_000L))
        assertFalse(restored.autoReconnect)
    }

    @Test
    fun `restored settings for another account are ignored`() {
        val other = AccountNetworkSettings(
            accountId = "b",
            mode = AccountNetworkMode.PROXY,
            emergencyDisconnected = true,
        )
        val c = control("a", restored = other)
        assertEquals(AccountNetworkMode.NORMAL, c.mode)
        assertEquals(AccountNetworkState.Normal, c.state)
    }

    @Test
    fun `brand new account never starts emergency disconnected`() {
        // Bug 13 Dec 2026: first open of a new account was held by an
        // emergency disconnect the owner never pressed.
        val fresh = freshAccountNetworkSettings("new", lane = 0, nowMillis = 1_000L)
        assertEquals(false, fresh.emergencyDisconnected)
        assertEquals(true, fresh.networkOn)
        assertEquals(AccountNetworkMode.NORMAL, fresh.mode)
        val c = control("new", restored = fresh)
        assertEquals(AccountNetworkState.Normal, c.state)
        assertEquals(true, c.mayLoadPage)
    }

    @Test
    fun `fresh settings win merge against stale emergency latch`() {
        val fresh = freshAccountNetworkSettings("new", lane = 0, nowMillis = 2_000L)
        val staleLatch = AccountNetworkSettings(
            accountId = "new",
            emergencyDisconnected = true,
            updatedAtMillis = 1_000L,
        )
        assertEquals(fresh, mergeAccountNetworkSettings(fresh, staleLatch))
        assertEquals(fresh, mergeAccountNetworkSettings(staleLatch, fresh))
    }

    @Test
    fun `unstamped default never lets stale latch hold new account`() {
        val unstamped = AccountNetworkSettings(accountId = "new")
        val staleLatch = AccountNetworkSettings(
            accountId = "new",
            emergencyDisconnected = true,
        )
        val merged = mergeAccountNetworkSettings(unstamped, staleLatch)
        assertEquals(false, merged?.emergencyDisconnected)
        val mergedReverse = mergeAccountNetworkSettings(staleLatch, unstamped)
        assertEquals(false, mergedReverse?.emergencyDisconnected)
    }
}
