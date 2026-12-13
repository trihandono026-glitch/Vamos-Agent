package id.vamos.agent.network

/**
 * P2 Network Manager — configuration vs actual state, kept honestly apart.
 *
 * Rules agreed with ChatGPT and enforced here:
 * - A saved configuration is NOT a connection. States climb
 *   configured -> applying -> applied (unverified) -> verified, and only
 *   runtime evidence may produce "verified".
 * - No endpoint is integrated until the owner approves it; this layer is
 *   the state machine + per-account proxy configuration only.
 * - Proxy passwords live in memory only: never logged, never in snapshots
 *   or exports, never persisted. Restored configs come back password-less
 *   and not connected.
 * - Emergency Disconnect wins from any state and cancels reconnects.
 *   Auto-reconnect is bounded (see [ReconnectPolicy]); it never loops
 *   forever and never resurrects an emergency-disconnected session.
 * - Nothing here promises anti-ban or freedom from platform limits. It
 *   manages the owner's own connection settings, nothing more.
 */

enum class ProxyType(val defaultPort: Int) {
    HTTP(80),
    HTTPS(443),
    SOCKS(1080),
}

/**
 * Per-account proxy configuration. [password] is transient memory only and
 * is redacted from toString, events, snapshots, and persistence.
 */
data class ProxyConfig(
    val accountId: String,
    val type: ProxyType,
    val host: String,
    val port: Int = type.defaultPort,
    val username: String = "",
    val regionLabel: String = "",
    val password: String? = null,
) {
    override fun toString(): String =
        "ProxyConfig(accountId=$accountId, type=$type, host=$host, port=$port, " +
            "username=${if (username.isBlank()) "" else "***"}, regionLabel=$regionLabel, " +
            "password=${if (password.isNullOrEmpty()) "none" else "***"})"

    /** Copy safe to persist/export: password removed. */
    fun redacted(): ProxyConfig = copy(password = null)

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (accountId.isBlank()) errors += "accountId kosong"
        if (!isValidHost(host)) errors += "host tidak valid"
        if (port !in 1..65535) errors += "port di luar 1-65535"
        if (username.any { it.isWhitespace() }) errors += "username mengandung spasi"
        return errors
    }

    companion object {
        private val HOSTNAME = Regex(
            "^(?=.{1,253}$)([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)" +
                "(\\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)+$"
        )
        private val IPV4 = Regex(
            "^((25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})\\.){3}(25[0-5]|2[0-4][0-9]|1?[0-9]{1,2})$"
        )

        /** Hostname, IPv4, or bracketed/bare IPv6. No scheme, path, or credentials. */
        fun isValidHost(host: String): Boolean {
            val h = host.trim()
            if (h.isEmpty() || h.contains("://") || h.contains('/') || h.contains('@')) return false
            if (h.contains(':')) {
                // IPv6 literal: hex groups and colons only, optionally bracketed.
                val inner = h.removeSurrounding("[", "]")
                return inner.contains(':') &&
                    inner.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' }
            }
            return IPV4.matches(h) || HOSTNAME.matches(h)
        }
    }
}

/** Actual VPN tunnel state. There is no tunnel yet; that is the honest default. */
sealed interface VpnState {
    data object NotConfigured : VpnState
    data object ConfiguredNotConnected : VpnState
    data object Connecting : VpnState
    data object Connected : VpnState
    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : VpnState
    data object EmergencyDisconnected : VpnState
    data class Failed(val reason: String) : VpnState
}

/** Actual per-account proxy state, separate from its saved configuration. */
sealed interface ProxyState {
    data object NotConfigured : ProxyState
    data object ConfiguredNotConnected : ProxyState
    data object Applying : ProxyState

    /** Rule handed to the runtime; connection itself not yet proven. */
    data object AppliedUnverified : ProxyState

    /** Only with observed runtime evidence (e.g. exit IP changed as expected). */
    data class Verified(val evidence: String) : ProxyState
    data class Reconnecting(val attempt: Int, val maxAttempts: Int) : ProxyState
    data object EmergencyDisconnected : ProxyState
    data class Failed(val reason: String) : ProxyState
}

/** Audit events. Never carry passwords or other secrets. */
sealed interface NetworkEvent {
    val accountId: String?

    data class ConfigSaved(override val accountId: String, val summary: String) : NetworkEvent
    data class ConfigCleared(override val accountId: String) : NetworkEvent
    data class ApplyRequested(override val accountId: String) : NetworkEvent
    data class AppliedUnverified(override val accountId: String) : NetworkEvent
    data class Verified(override val accountId: String, val evidence: String) : NetworkEvent
    data class ApplyFailed(override val accountId: String, val reason: String) : NetworkEvent
    data class ReconnectScheduled(
        override val accountId: String?,
        val attempt: Int,
        val delayMillis: Long,
    ) : NetworkEvent

    data class ReconnectExhausted(override val accountId: String?) : NetworkEvent
    data class EmergencyDisconnect(override val accountId: String?) : NetworkEvent
    data class VpnStateChanged(val state: VpnState) : NetworkEvent {
        override val accountId: String? = null
    }
}

/** Bounded auto-reconnect: fixed attempts, fixed backoff, then stop. */
data class ReconnectPolicy(
    val maxAttempts: Int = 3,
    val backoffMillis: List<Long> = listOf(2_000L, 5_000L, 15_000L),
) {
    fun delayFor(attempt: Int): Long =
        backoffMillis.getOrElse(attempt - 1) { backoffMillis.lastOrNull() ?: 0L }
}

/**
 * Holds per-account proxy configs + actual states and the global VPN state.
 * Pure Kotlin (no Android imports) so the state machine is JVM-testable.
 * Applying a proxy to the WebView runtime is a later, owner-approved step;
 * callers report outcomes through [markAppliedUnverified]/[markVerified].
 */
class NetworkManager(
    private val reconnectPolicy: ReconnectPolicy = ReconnectPolicy(),
) {
    private val configs = linkedMapOf<String, ProxyConfig>()
    private val proxyStates = linkedMapOf<String, ProxyState>()
    private val eventLog = ArrayDeque<NetworkEvent>()

    var vpnState: VpnState = VpnState.NotConfigured
        private set

    val events: List<NetworkEvent> get() = eventLog.toList()

    fun configFor(accountId: String): ProxyConfig? = configs[accountId]

    fun proxyStateFor(accountId: String): ProxyState =
        proxyStates[accountId] ?: ProxyState.NotConfigured

    /** All configs, password-redacted — the only form allowed to persist. */
    fun redactedConfigs(): List<ProxyConfig> = configs.values.map { it.redacted() }

    /** Save (or replace) an account's proxy config. Returns validation errors. */
    fun saveConfig(config: ProxyConfig): List<String> {
        val errors = config.validate()
        if (errors.isNotEmpty()) return errors
        configs[config.accountId] = config
        // New config invalidates any previous applied/verified claim.
        proxyStates[config.accountId] = ProxyState.ConfiguredNotConnected
        record(
            NetworkEvent.ConfigSaved(
                config.accountId,
                "${config.type} ${config.host}:${config.port}" +
                    if (config.regionLabel.isBlank()) "" else " (${config.regionLabel})",
            )
        )
        return emptyList()
    }

    fun clearConfig(accountId: String) {
        configs.remove(accountId)
        proxyStates[accountId] = ProxyState.NotConfigured
        record(NetworkEvent.ConfigCleared(accountId))
    }

    /** Restore persisted configs. Always password-less, never connected. */
    fun restoreConfigs(restored: List<ProxyConfig>) {
        restored.forEach { config ->
            if (config.validate().isEmpty()) {
                configs[config.accountId] = config.redacted()
                proxyStates[config.accountId] = ProxyState.ConfiguredNotConnected
            }
        }
        if (configs.isNotEmpty() && vpnState == VpnState.NotConfigured) {
            // Config exists, tunnel does not: say exactly that.
            vpnState = VpnState.ConfiguredNotConnected
        }
    }

    fun requestApply(accountId: String): Boolean {
        if (configs[accountId] == null) return false
        if (proxyStates[accountId] == ProxyState.EmergencyDisconnected) return false
        proxyStates[accountId] = ProxyState.Applying
        record(NetworkEvent.ApplyRequested(accountId))
        return true
    }

    fun markAppliedUnverified(accountId: String): Boolean {
        if (proxyStates[accountId] != ProxyState.Applying) return false
        proxyStates[accountId] = ProxyState.AppliedUnverified
        record(NetworkEvent.AppliedUnverified(accountId))
        return true
    }

    /** Verified requires evidence; an empty claim is rejected. */
    fun markVerified(accountId: String, evidence: String): Boolean {
        if (evidence.isBlank()) return false
        if (proxyStates[accountId] != ProxyState.AppliedUnverified) return false
        proxyStates[accountId] = ProxyState.Verified(evidence)
        record(NetworkEvent.Verified(accountId, evidence))
        return true
    }

    fun markApplyFailed(accountId: String, reason: String) {
        proxyStates[accountId] = ProxyState.Failed(reason)
        record(NetworkEvent.ApplyFailed(accountId, reason))
    }

    /**
     * Connection lost after being applied/verified: schedule a bounded
     * reconnect. Returns the delay before the next attempt, or null when
     * attempts are exhausted / reconnect does not apply.
     */
    fun onProxyConnectionLost(accountId: String): Long? {
        val current = proxyStates[accountId]
        val nextAttempt = when (current) {
            is ProxyState.AppliedUnverified, is ProxyState.Verified -> 1
            is ProxyState.Reconnecting -> current.attempt + 1
            else -> return null
        }
        if (nextAttempt > reconnectPolicy.maxAttempts) {
            proxyStates[accountId] = ProxyState.Failed("reconnect habis")
            record(NetworkEvent.ReconnectExhausted(accountId))
            return null
        }
        proxyStates[accountId] =
            ProxyState.Reconnecting(nextAttempt, reconnectPolicy.maxAttempts)
        val delay = reconnectPolicy.delayFor(nextAttempt)
        record(NetworkEvent.ReconnectScheduled(accountId, nextAttempt, delay))
        return delay
    }

    fun setVpnState(state: VpnState) {
        vpnState = state
        record(NetworkEvent.VpnStateChanged(state))
    }

    /** Same bounded policy for the global VPN tunnel, once one exists. */
    fun onVpnConnectionLost(): Long? {
        val nextAttempt = when (val current = vpnState) {
            VpnState.Connected -> 1
            is VpnState.Reconnecting -> current.attempt + 1
            else -> return null
        }
        if (nextAttempt > reconnectPolicy.maxAttempts) {
            setVpnState(VpnState.Failed("reconnect habis"))
            record(NetworkEvent.ReconnectExhausted(null))
            return null
        }
        setVpnState(VpnState.Reconnecting(nextAttempt, reconnectPolicy.maxAttempts))
        val delay = reconnectPolicy.delayFor(nextAttempt)
        record(NetworkEvent.ReconnectScheduled(null, nextAttempt, delay))
        return delay
    }

    /**
     * Emergency Disconnect: immediate, from any state. Applied/verified/
     * reconnecting proxies and the VPN drop to EmergencyDisconnected;
     * saved configurations are kept (they are not connections).
     * Reconnect never fires after this until the owner applies again.
     */
    fun emergencyDisconnect() {
        proxyStates.keys.toList().forEach { accountId ->
            when (proxyStates[accountId]) {
                ProxyState.NotConfigured, ProxyState.ConfiguredNotConnected -> Unit
                else -> proxyStates[accountId] = ProxyState.EmergencyDisconnected
            }
        }
        if (vpnState != VpnState.NotConfigured) {
            vpnState = VpnState.EmergencyDisconnected
        }
        record(NetworkEvent.EmergencyDisconnect(null))
    }

    /** Owner explicitly re-arms after emergency disconnect: back to configured. */
    fun resetAfterEmergency(accountId: String) {
        if (proxyStates[accountId] == ProxyState.EmergencyDisconnected) {
            proxyStates[accountId] =
                if (configs.containsKey(accountId)) {
                    ProxyState.ConfiguredNotConnected
                } else {
                    ProxyState.NotConfigured
                }
        }
    }

    /**
     * Redacted JSON snapshot for export/backup of configuration only.
     * Contains no password and no connected claim: states are exported as
     * configured/not-configured regardless of runtime state.
     */
    fun exportSnapshotJson(): String {
        val items = redactedConfigs().joinToString(",") { c ->
            "{" +
                "\"accountId\":${jsonString(c.accountId)}," +
                "\"type\":\"${c.type.name}\"," +
                "\"host\":${jsonString(c.host)}," +
                "\"port\":${c.port}," +
                "\"username\":${jsonString(c.username)}," +
                "\"regionLabel\":${jsonString(c.regionLabel)}," +
                "\"state\":\"configured_not_connected\"" +
                "}"
        }
        return "{\"version\":1,\"proxyConfigs\":[$items]}"
    }

    private fun record(event: NetworkEvent) {
        eventLog.addLast(event)
        while (eventLog.size > MAX_EVENTS) eventLog.removeFirst()
    }

    private fun jsonString(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private companion object {
        const val MAX_EVENTS = 100
    }
}
