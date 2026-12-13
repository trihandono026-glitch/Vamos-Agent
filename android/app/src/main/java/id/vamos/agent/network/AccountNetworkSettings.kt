package id.vamos.agent.network

/**
 * Persistent per-account network settings — Awang's requirement
 * (13 December 2026): closing the APK or leaving the app must not change
 * or disturb an account that already has proxy/tunnel configured. The
 * owner's chosen mode, on/off, auto-reconnect, and emergency latch are
 * stored per account and restored when the account is opened again;
 * other accounts' settings are never touched.
 *
 * Only the owner's *desired* settings persist. Runtime claims never do:
 * a restored PROXY account comes back as "applying the configured
 * endpoint again", never as already-connected. No password, cookie, or
 * session data is part of these settings.
 */
data class AccountNetworkSettings(
    val accountId: String,
    val mode: AccountNetworkMode = AccountNetworkMode.NORMAL,
    val networkOn: Boolean = true,
    val autoReconnect: Boolean = true,
    val emergencyDisconnected: Boolean = false,
    val updatedAtMillis: Long = 0L,
    /** Account lane A-D (0..3) fixing its loopback port; -1 = unset. */
    val lane: Int = -1,
) {
    fun validate(): List<String> = buildList {
        if (accountId.isBlank()) add("accountId kosong")
        if (lane !in -1 until AccountLanes.LANE_COUNT) add("lane di luar 0-3")
    }
}

/**
 * Settings a brand-new account starts with: direct connection, network
 * on, auto-reconnect on, and NEVER emergency-disconnected. Stamped with
 * the creation time so it wins any merge against a stale slot-store
 * entry — a new account must open straight to the login page
 * (bug reported 13 Dec 2026: first open was held by emergency
 * disconnect the owner never pressed).
 */
fun freshAccountNetworkSettings(
    accountId: String,
    lane: Int,
    nowMillis: Long,
): AccountNetworkSettings = AccountNetworkSettings(
    accountId = accountId,
    mode = AccountNetworkMode.NORMAL,
    networkOn = true,
    autoReconnect = true,
    emergencyDisconnected = false,
    updatedAtMillis = nowMillis,
    lane = lane,
)

/**
 * Newer desired settings win between the account-card store (main
 * process) and the browser-slot store, so a change made in either place
 * is the one restored. Equal timestamps: the emergency latch wins (fail
 * closed) — but only when both sides were actually stamped by an owner
 * action (updatedAtMillis > 0). An unstamped default must never let a
 * stale latch hold a brand-new account. Runtime claims are never
 * merged — only desired settings.
 */
fun mergeAccountNetworkSettings(
    a: AccountNetworkSettings?,
    b: AccountNetworkSettings?,
): AccountNetworkSettings? = when {
    a == null -> b
    b == null -> a
    a.updatedAtMillis > b.updatedAtMillis -> a
    b.updatedAtMillis > a.updatedAtMillis -> b
    a.updatedAtMillis == 0L && a.emergencyDisconnected && !b.emergencyDisconnected -> b
    a.updatedAtMillis == 0L && b.emergencyDisconnected && !a.emergencyDisconnected -> a
    a.emergencyDisconnected -> a
    else -> b
}

/**
 * Pure codec for the whole settings map, so persistence is JVM-testable
 * without Android's org.json. Format: one account per line,
 * tab-separated, accountId percent-escaped. Unknown/corrupt lines are
 * skipped on decode — one damaged line must not wipe other accounts.
 */
object AccountNetworkSettingsCodec {
    private const val HEADER = "vamos-account-network-v2"
    private const val HEADER_V1 = "vamos-account-network-v1"

    fun encode(settings: Collection<AccountNetworkSettings>): String {
        val lines = settings
            .filter { it.validate().isEmpty() }
            .sortedBy { it.accountId }
            .map { s ->
                listOf(
                    escape(s.accountId),
                    s.mode.name,
                    if (s.networkOn) "1" else "0",
                    if (s.autoReconnect) "1" else "0",
                    if (s.emergencyDisconnected) "1" else "0",
                    s.updatedAtMillis.toString(),
                    s.lane.toString(),
                ).joinToString("\t")
            }
        return (listOf(HEADER) + lines).joinToString("\n")
    }

    fun decode(raw: String?): Map<String, AccountNetworkSettings> {
        if (raw.isNullOrBlank()) return emptyMap()
        val lines = raw.lines()
        if (lines.firstOrNull() != HEADER && lines.firstOrNull() != HEADER_V1) {
            return emptyMap()
        }
        val result = linkedMapOf<String, AccountNetworkSettings>()
        lines.drop(1).forEach { line ->
            val parts = line.split("\t")
            if (parts.size != 6 && parts.size != 7) return@forEach
            val accountId = unescape(parts[0])
            val mode = runCatching { AccountNetworkMode.valueOf(parts[1]) }
                .getOrNull() ?: return@forEach
            val settings = AccountNetworkSettings(
                accountId = accountId,
                mode = mode,
                networkOn = parts[2] == "1",
                autoReconnect = parts[3] == "1",
                emergencyDisconnected = parts[4] == "1",
                updatedAtMillis = parts[5].toLongOrNull() ?: 0L,
                lane = if (parts.size == 7) parts[6].toIntOrNull() ?: -1 else -1,
            )
            if (settings.validate().isEmpty()) result[accountId] = settings
        }
        return result
    }

    private fun escape(value: String): String = value
        .replace("%", "%25")
        .replace("\t", "%09")
        .replace("\n", "%0A")
        .replace("\r", "%0D")

    private fun unescape(value: String): String = value
        .replace("%09", "\t")
        .replace("%0A", "\n")
        .replace("%0D", "\r")
        .replace("%25", "%")
}
