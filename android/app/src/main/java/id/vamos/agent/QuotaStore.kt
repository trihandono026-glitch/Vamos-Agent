package id.vamos.agent

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * One account's Muse token quota, read from that account's own logged-in
 * muse.ai session inside its isolated WebView (see AccountBrowserActivity).
 *
 * Percentages are USED percentages as muse.ai reports them; the remaining
 * share is derived for display. [additionalLeftText] is muse.ai's own
 * wording for the remaining additional tokens (e.g. "14M tokens left"),
 * kept verbatim apart from light normalisation in [label]. Nothing here is
 * estimated: a field muse.ai did not report stays null/blank and is simply
 * left out of the label.
 */
data class AccountQuota(
    val planName: String = "",
    val weeklyUsedPercent: Int? = null,
    val weeklyResetText: String = "",
    val additionalUsedPercent: Int? = null,
    val additionalLeftText: String = "",
    val additionalPermanent: Boolean = false,
    val additionalTotalTokens: Long? = null,
    val additionalBalanceTokens: Long? = null,
    val syncedAtMillis: Long = 0L,
) {
    val weeklyRemainingPercent: Int?
        get() = weeklyUsedPercent?.let { (100 - it).coerceIn(0, 100) }

    val additionalRemainingPercent: Int?
        get() = additionalUsedPercent?.let { (100 - it).coerceIn(0, 100) }

    /** Additional tokens already used, when muse.ai reported numbers. */
    val additionalUsedTokens: Long?
        get() = if (additionalTotalTokens != null && additionalBalanceTokens != null)
            (additionalTotalTokens - additionalBalanceTokens).coerceAtLeast(0) else null

    /**
     * Short label for account cards, e.g.
     * "Sisa 42% · reset Dec 20 · sisa 14M token".
     * Null when nothing usable was reported.
     */
    fun label(): String? {
        val parts = mutableListOf<String>()
        weeklyRemainingPercent?.let { parts += "Sisa $it%" }
        if (weeklyResetText.isNotBlank()) parts += "reset ${weeklyResetText.trim()}"
        val left = additionalLeftText.trim()
            .removeSuffix("left").trim()
            .replace("tokens", "token")
        when {
            left.isNotBlank() -> parts += "sisa $left"
            additionalRemainingPercent != null ->
                parts += "additional sisa $additionalRemainingPercent%"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun toQuotaState(): QuotaState =
        label()?.let {
            QuotaState.Known(
                label = it,
                weeklyRemainingPercent = weeklyRemainingPercent,
                weeklyUsedPercent = weeklyUsedPercent,
                weeklyResetText = weeklyResetText,
                additionalUsedPercent = additionalUsedPercent,
                additionalLeftText = additionalLeftText,
                additionalTotalTokens = additionalTotalTokens,
                additionalBalanceTokens = additionalBalanceTokens,
                syncedAtMillis = syncedAtMillis,
            )
        } ?: QuotaState.Unavailable
}

/**
 * Parse the JSON payload the quota script in AccountBrowserActivity sends
 * through the JavascriptInterface bridge. Returns null for malformed input
 * or a payload with no percentage at all, so a bad read never overwrites a
 * good stored quota.
 */
fun parseAccountQuotaJson(json: String, nowMillis: Long): AccountQuota? =
    runCatching {
        val obj = JSONObject(json)
        fun percent(key: String): Int? =
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optInt(key).coerceIn(0, 100)
            } else {
                null
            }
        AccountQuota(
            planName = obj.optString("planName", "").trim(),
            weeklyUsedPercent = percent("weeklyUsedPercent"),
            weeklyResetText = obj.optString("weeklyResetText", "").trim(),
            additionalUsedPercent = percent("additionalUsedPercent"),
            additionalLeftText = obj.optString("additionalLeftText", "").trim(),
            additionalPermanent = obj.optBoolean("additionalPermanent", false),
            additionalTotalTokens = if (obj.has("additionalTotalTokens") &&
                !obj.isNull("additionalTotalTokens"))
                obj.optLong("additionalTotalTokens").takeIf { it > 0 } else null,
            additionalBalanceTokens = if (obj.has("additionalBalanceTokens") &&
                !obj.isNull("additionalBalanceTokens"))
                obj.optLong("additionalBalanceTokens").takeIf { it >= 0 } else null,
            syncedAtMillis = nowMillis,
        )
    }.getOrNull()?.takeIf {
        it.weeklyUsedPercent != null || it.additionalUsedPercent != null
    }

/**
 * Per-account quota in SharedPreferences (metadata only, no credentials).
 *
 * Written from the account's browser process, read from the main process.
 * MODE_MULTI_PROCESS is deprecated but still the flag that makes Android
 * re-check the file for changes made by another process before reads;
 * without it the main process could keep serving its cached copy.
 */
class QuotaStore(context: Context) {
    @Suppress("DEPRECATION")
    private val prefs = context.getSharedPreferences(
        PREFS,
        Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS,
    )
    private val dir = File(context.filesDir, "quota")

    private fun fileFor(accountId: String): File =
        File(dir, accountId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

    fun save(accountId: String, quota: AccountQuota) {
        if (accountId.isBlank()) return
        val obj = JSONObject()
            .put("planName", quota.planName)
            .put("weeklyResetText", quota.weeklyResetText)
            .put("additionalLeftText", quota.additionalLeftText)
            .put("additionalPermanent", quota.additionalPermanent)
            .put("syncedAtMillis", quota.syncedAtMillis)
        quota.weeklyUsedPercent?.let { obj.put("weeklyUsedPercent", it) }
        quota.additionalUsedPercent?.let { obj.put("additionalUsedPercent", it) }
        quota.additionalTotalTokens?.let { obj.put("additionalTotalTokens", it) }
        quota.additionalBalanceTokens?.let { obj.put("additionalBalanceTokens", it) }
        val raw = obj.toString()
        // File first: written by the browser process, read by the main
        // process. A plain file is always re-read fresh, unlike
        // SharedPreferences whose multi-process mode is unreliable on
        // modern Android (quota saved but Monitor kept showing blank).
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, fileFor(accountId).name + ".tmp")
            tmp.writeText(raw)
            if (!tmp.renameTo(fileFor(accountId))) {
                fileFor(accountId).writeText(raw)
                tmp.delete()
            }
        }
        prefs.edit().putString(KEY_PREFIX + accountId, raw).apply()
        runCatching { errorFileFor(accountId).delete() }
    }

    private fun errorFileFor(accountId: String): File =
        File(dir, accountId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".error")

    /** Why the last quota read failed, shown honestly in Monitor. */
    fun saveError(accountId: String, reason: String) {
        if (accountId.isBlank() || reason.isBlank()) return
        runCatching {
            dir.mkdirs()
            errorFileFor(accountId).writeText(reason.take(200))
        }
    }

    fun loadError(accountId: String): String? {
        if (accountId.isBlank()) return null
        return runCatching {
            errorFileFor(accountId).takeIf { it.isFile }
                ?.readText()?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun load(accountId: String): AccountQuota? {
        if (accountId.isBlank()) return null
        val raw = runCatching {
            fileFor(accountId).takeIf { it.isFile }?.readText()
        }.getOrNull() ?: prefs.getString(KEY_PREFIX + accountId, null)
            ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            parseAccountQuotaJson(raw, obj.optLong("syncedAtMillis", 0L))
        }.getOrNull()
    }

    fun remove(accountId: String) {
        runCatching { fileFor(accountId).delete() }
        runCatching { errorFileFor(accountId).delete() }
        prefs.edit().remove(KEY_PREFIX + accountId).apply()
    }

    private companion object {
        const val PREFS = "vamos_quota"
        const val KEY_PREFIX = "quota_"
    }
}

/**
 * Ready-to-show quota label for one account, or null when no quota has
 * been read from that account's session yet. MainActivity can call this
 * per account card; a null must be shown honestly as unavailable.
 */
fun quotaLabelFor(context: Context, accountId: String): String? =
    QuotaStore(context).load(accountId)?.label()

/** Structured per-account quota state for UI that wants more than a label. */
fun quotaStateFor(context: Context, accountId: String): QuotaState =
    QuotaStore(context).load(accountId)?.toQuotaState() ?: QuotaState.Unavailable


/** 14_000_000 -> "14M", 1_500 -> "1,5K", 900 -> "900". */
fun formatTokens(n: Long): String = when {
    n >= 1_000_000 -> trimZero(n / 1_000_000.0) + "M"
    n >= 1_000 -> trimZero(n / 1_000.0) + "K"
    else -> n.toString()
}

private fun trimZero(v: Double): String {
    val s = String.format(java.util.Locale.US, "%.1f", v)
    return (if (s.endsWith(".0")) s.dropLast(2) else s).replace('.', ',')
}
