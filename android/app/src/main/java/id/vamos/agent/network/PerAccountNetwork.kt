package id.vamos.agent.network

/**
 * P4.1 per-account network control — Awang's decision: VPN/proxy is per
 * account only, never global. Turning one account's network on, off, or
 * emergency-disconnecting it must not touch any other account.
 *
 * Why processes: AndroidX ProxyController.setProxyOverride applies to every
 * WebView in the process, not per WebView/ProfileStore. Real per-account
 * proxy therefore needs one browser process per account slot (see
 * docs/NETWORK-PER-ACCOUNT.md). This file is the pure, JVM-testable state
 * machine each browser process runs for its own account; the Android glue
 * (ProxyController, WebView) lives in AccountBrowserActivity.
 *
 * Honest status rules, same as P2:
 * - "Proxy applied" is not "proxy verified"; only observed evidence
 *   (e.g. exit IP) may claim verified, and this spike collects none.
 * - Tunnel mode has no approved endpoint yet: selecting it fails closed
 *   (page does not load) instead of silently falling back to direct.
 * - Emergency disconnect is per account and fail-closed: the page stops
 *   and stays blocked until the owner explicitly re-arms this account.
 */

enum class AccountNetworkMode { NORMAL, LOCAL_PROXY, PROXY, TUNNEL }

sealed interface AccountNetworkState {
    /** Owner switched this account's network off. Page must not load. */
    data object Off : AccountNetworkState

    /** Direct connection, no proxy/tunnel. The honest default. */
    data object Normal : AccountNetworkState

    /** Proxy rule is being handed to this process's WebView runtime. */
    data object ProxyApplying : AccountNetworkState

    /** Proxy rule applied in this process; exit path not yet proven. */
    data object ProxyAppliedUnverified : AccountNetworkState

    /**
     * Connection to the configured endpoint was lost; a bounded retry of
     * the SAME configured endpoint is scheduled. Page stays held — never
     * a silent fallback to direct while reconnecting.
     */
    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : AccountNetworkState

    /** Tunnel selected but no approved endpoint exists. Fail closed. */
    data object TunnelNotConfigured : AccountNetworkState

    /** Emergency disconnect for this account only. Fail closed. */
    data object EmergencyDisconnected : AccountNetworkState

    data class Failed(val reason: String) : AccountNetworkState
}

/**
 * One account's network switchboard. Each browser process owns exactly one
 * instance for the account it is showing, so no shared mutable state can
 * leak a mode change into another account.
 */
class AccountNetworkControl(
    val accountId: String,
    private val hasProxyConfig: Boolean,
    private val proxyOverrideSupported: Boolean,
    restored: AccountNetworkSettings? = null,
    private val reconnectPolicy: ReconnectPolicy = ReconnectPolicy(),
    val lane: Int = restored?.lane ?: -1,
) {
    var mode: AccountNetworkMode = AccountNetworkMode.NORMAL
        private set

    var state: AccountNetworkState = AccountNetworkState.Normal
        private set

    /** Owner's auto-reconnect choice for this account; persisted. */
    var autoReconnect: Boolean = true
        private set

    private var reconnectAttempt: Int = 0

    /**
     * Bumped whenever a pending reconnect must be cancelled (off,
     * emergency, mode change, rearm). A scheduled retry carrying an old
     * generation is stale and must not fire — closing/reopening or
     * switching this account can never resurrect a cancelled retry, and
     * no other account shares this counter.
     */
    var reconnectGeneration: Int = 0
        private set

    init {
        // Restore the owner's saved settings for THIS account only.
        // Closing the APK therefore changes nothing: reopening re-applies
        // the configured endpoint automatically (ProxyApplying), keeps an
        // off account off, and keeps the emergency latch latched.
        if (restored != null && restored.accountId == accountId) {
            autoReconnect = restored.autoReconnect
            mode = restored.mode
            state = when {
                restored.emergencyDisconnected ->
                    AccountNetworkState.EmergencyDisconnected
                !restored.networkOn -> AccountNetworkState.Off
                else -> when (restored.mode) {
                    AccountNetworkMode.NORMAL -> AccountNetworkState.Normal
                    // Zero-cost loopback forwarder: no upstream endpoint
                    // needed, but proxy override must be supported.
                    AccountNetworkMode.LOCAL_PROXY -> when {
                        !proxyOverrideSupported -> AccountNetworkState.Failed(
                            "WebView perangkat tidak mendukung proxy override"
                        )
                        else -> AccountNetworkState.ProxyApplying
                    }
                    AccountNetworkMode.PROXY -> when {
                        !hasProxyConfig -> AccountNetworkState.Failed(
                            "proxy belum dikonfigurasi untuk akun ini"
                        )
                        !proxyOverrideSupported -> AccountNetworkState.Failed(
                            "WebView perangkat tidak mendukung proxy override"
                        )
                        else -> AccountNetworkState.ProxyApplying
                    }
                    AccountNetworkMode.TUNNEL ->
                        AccountNetworkState.TunnelNotConfigured
                }
            }
        }
    }

    /** Desired settings to persist after any owner-visible change. */
    fun snapshot(nowMillis: Long): AccountNetworkSettings = AccountNetworkSettings(
        accountId = accountId,
        mode = mode,
        networkOn = state != AccountNetworkState.Off,
        autoReconnect = autoReconnect,
        emergencyDisconnected =
            state == AccountNetworkState.EmergencyDisconnected,
        updatedAtMillis = nowMillis,
        lane = lane,
    )

    fun setAutoReconnect(enabled: Boolean) {
        autoReconnect = enabled
        if (!enabled) cancelPendingReconnect()
    }

    private fun cancelPendingReconnect() {
        reconnectGeneration++
        reconnectAttempt = 0
    }

    /** True only when the page may load under the current state. */
    val mayLoadPage: Boolean
        get() = state == AccountNetworkState.Normal ||
            state == AccountNetworkState.ProxyAppliedUnverified

    /** Honest route separation: DIRECT/LOCAL_PROXY/UPSTREAM_PROXY/TUNNEL. */
    val route: AccountRoute get() = mode.toRoute()

    /**
     * Owner picks a mode for this account. Returns the state the UI must
     * show; the caller performs the runtime step (apply/clear proxy) and
     * reports back via [onProxyApplied]/[onProxyFailed].
     */
    fun selectMode(next: AccountNetworkMode): AccountNetworkState {
        if (state == AccountNetworkState.EmergencyDisconnected) {
            // Fail closed: only an explicit re-arm leaves emergency state.
            return state
        }
        cancelPendingReconnect()
        mode = next
        state = when (next) {
            AccountNetworkMode.NORMAL -> AccountNetworkState.Normal
            AccountNetworkMode.LOCAL_PROXY -> when {
                !proxyOverrideSupported ->
                    AccountNetworkState.Failed("WebView perangkat tidak mendukung proxy override")
                else -> AccountNetworkState.ProxyApplying
            }
            AccountNetworkMode.PROXY -> when {
                !hasProxyConfig ->
                    AccountNetworkState.Failed("proxy belum dikonfigurasi untuk akun ini")
                !proxyOverrideSupported ->
                    AccountNetworkState.Failed("WebView perangkat tidak mendukung proxy override")
                else -> AccountNetworkState.ProxyApplying
            }
            // No endpoint approved/bought: never pretend a tunnel exists,
            // and never fall back to direct behind the owner's back.
            AccountNetworkMode.TUNNEL -> AccountNetworkState.TunnelNotConfigured
        }
        return state
    }

    fun onProxyApplied() {
        if (state == AccountNetworkState.ProxyApplying) {
            reconnectAttempt = 0
            state = AccountNetworkState.ProxyAppliedUnverified
        }
    }

    /**
     * Applying the configured endpoint failed. With auto-reconnect on,
     * schedule a bounded retry of the same endpoint and return the delay;
     * otherwise (or when attempts run out) fail closed and return null.
     */
    fun onProxyFailed(reason: String): Long? {
        if (state != AccountNetworkState.ProxyApplying) return null
        return scheduleReconnectOrFail(reason)
    }

    /**
     * The page/connection through the configured endpoint was lost after
     * it had applied. Same bounded retry; page held meanwhile.
     */
    fun onConnectionLost(reason: String): Long? {
        if (state != AccountNetworkState.ProxyAppliedUnverified) return null
        return scheduleReconnectOrFail(reason)
    }

    private fun scheduleReconnectOrFail(reason: String): Long? {
        if (!autoReconnect) {
            state = AccountNetworkState.Failed(reason)
            return null
        }
        val nextAttempt = reconnectAttempt + 1
        if (nextAttempt > reconnectPolicy.maxAttempts) {
            reconnectAttempt = 0
            state = AccountNetworkState.Failed("$reason (reconnect habis)")
            return null
        }
        reconnectAttempt = nextAttempt
        state = AccountNetworkState.Reconnecting(
            nextAttempt,
            reconnectPolicy.maxAttempts,
        )
        return reconnectPolicy.delayFor(nextAttempt)
    }

    /**
     * A scheduled retry fires. Only valid for the current generation and
     * while still reconnecting; returns true when the caller should
     * re-apply the configured endpoint now.
     */
    fun onReconnectDue(generation: Int): Boolean {
        if (generation != reconnectGeneration) return false
        if (state !is AccountNetworkState.Reconnecting) return false
        state = AccountNetworkState.ProxyApplying
        return true
    }

    /** Owner switches this account's network off entirely. Fail closed. */
    fun switchOff() {
        if (state != AccountNetworkState.EmergencyDisconnected) {
            cancelPendingReconnect()
            state = AccountNetworkState.Off
        }
    }

    /** Owner switches back on, returning to the previously selected mode. */
    fun switchOn(): AccountNetworkState {
        if (state != AccountNetworkState.Off) return state
        // Re-run mode selection from a clean Normal baseline.
        state = AccountNetworkState.Normal
        return selectMode(mode)
    }

    /**
     * Emergency disconnect for THIS account only. Other accounts live in
     * other processes with their own control instance and are untouched.
     */
    fun emergencyDisconnect() {
        cancelPendingReconnect()
        state = AccountNetworkState.EmergencyDisconnected
    }

    /** Owner explicitly re-arms after emergency disconnect. */
    fun rearm(): AccountNetworkState {
        if (state != AccountNetworkState.EmergencyDisconnected) return state
        cancelPendingReconnect()
        state = AccountNetworkState.Normal
        mode = AccountNetworkMode.NORMAL
        return state
    }

    /** Short honest label for the UI; never claims more than is proven. */
    fun statusLabel(): String = when (val s = state) {
        AccountNetworkState.Off -> "jaringan akun ini mati"
        AccountNetworkState.Normal -> "normal (langsung, tanpa proxy)"
        AccountNetworkState.ProxyApplying -> "proxy diterapkan…"
        AccountNetworkState.ProxyAppliedUnverified -> when (mode) {
            AccountNetworkMode.LOCAL_PROXY ->
                "proxy lokal aktif (loopback, IP tetap perangkat ini — bukan VPN)"
            else ->
                "proxy upstream aktif di proses akun ini (belum terverifikasi)"
        }
        is AccountNetworkState.Reconnecting ->
            "koneksi terputus — reconnect otomatis ${s.attempt}/${s.maxAttempts}, halaman ditahan"
        AccountNetworkState.TunnelNotConfigured ->
            "tunnel belum dikonfigurasi — halaman ditahan"
        AccountNetworkState.EmergencyDisconnected ->
            "emergency disconnect — halaman ditahan"
        is AccountNetworkState.Failed -> "gagal: ${s.reason} — halaman ditahan"
    }
}

/**
 * Browser-process slots. The spike declares two slots (:browser_a and
 * :browser_b in the manifest); an account is pinned to one slot so its
 * profile, data directory, and proxy override stay in that process.
 * Two accounts on different slots can run side by side with different
 * proxy settings; accounts sharing a slot take turns in that process.
 * Scaling to four simultaneous accounts means declaring :browser_c/:browser_d
 * and paying the RAM per live process — a deliberate later step.
 */
object BrowserSlots {
    const val SLOT_COUNT = 2

    fun slotFor(accountId: String): Int =
        Math.floorMod(accountId.hashCode(), SLOT_COUNT)

    fun processSuffix(slot: Int): String = when (slot) {
        0 -> "browser_a"
        1 -> "browser_b"
        else -> throw IllegalArgumentException("slot tidak dikenal: $slot")
    }
}
