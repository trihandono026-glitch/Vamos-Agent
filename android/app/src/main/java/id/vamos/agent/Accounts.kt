package id.vamos.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * One Muse account owned by the user.
 *
 * Metadata only. This app never stores a password, cookie, or session token:
 * the login session lives inside the account's isolated WebView profile,
 * managed by AndroidX WebKit ProfileStore (see ProfileGate).
 *
 * [taskLabel] is the hidden GM layer: an optional small label for the job the
 * owner assigned to this account. It never turns the home screen into a
 * control panel.
 */
data class MuseAccount(
    val id: String,
    val displayName: String,
    val taskLabel: String = "",
    val createdAtMillis: Long,
    val lastOpenedAtMillis: Long = 0L,
    /** Avatar symbol chosen by the owner; blank = badge letter. */
    val avatarSymbol: String = "",
    /** Colour theme index (see VamosThemes in MainActivity). */
    val colorTheme: Int = 0,
) {
    val avatarText: String get() = avatarSymbol.ifBlank { badgeLetter }

    /** Stable WebView profile name for this account; never reused by another. */
    val profileName: String get() = profileNameFor(id)

    val badgeLetter: String
        get() = displayName.trim().firstOrNull()?.uppercase() ?: "V"

    companion object {
        fun profileNameFor(id: String): String =
            "vamos_" + id.lowercase().filter { it.isLetterOrDigit() || it == '_' || it == '-' }

        fun new(
            displayName: String,
            taskLabel: String,
            nowMillis: Long,
            avatarSymbol: String = "",
            colorTheme: Int = 0,
        ): MuseAccount =
            MuseAccount(
                id = UUID.randomUUID().toString(),
                displayName = displayName.trim(),
                taskLabel = taskLabel.trim(),
                createdAtMillis = nowMillis,
                avatarSymbol = avatarSymbol,
                colorTheme = colorTheme,
            )
    }
}

/**
 * Quota is only ever shown from a proven source: the account's own
 * muse.ai session, read in its WebView and stored by QuotaStore.
 * [Known] carries the ready label plus the structured fields behind it.
 */
sealed interface QuotaState {
    data object Unavailable : QuotaState
    data class Known(
        val label: String,
        val weeklyRemainingPercent: Int? = null,
        val weeklyResetText: String = "",
        val weeklyUsedPercent: Int? = null,
        val additionalUsedPercent: Int? = null,
        val additionalLeftText: String = "",
        val additionalTotalTokens: Long? = null,
        val additionalBalanceTokens: Long? = null,
        val syncedAtMillis: Long = 0L,
    ) : QuotaState
}

/**
 * Account-less quota state: always unavailable, because quota is per
 * account. Per-account UI should use quotaLabelFor/quotaStateFor
 * (QuotaStore.kt) with the account id instead.
 */
fun currentQuotaState(): QuotaState = QuotaState.Unavailable

/**
 * Local metadata store (SharedPreferences + JSON). Holds no credentials.
 * allowBackup=false in the manifest keeps this out of device backups.
 */
class AccountStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<MuseAccount> {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                MuseAccount(
                    id = o.getString("id"),
                    displayName = o.getString("displayName"),
                    taskLabel = o.optString("taskLabel", ""),
                    createdAtMillis = o.optLong("createdAtMillis", 0L),
                    lastOpenedAtMillis = o.optLong("lastOpenedAtMillis", 0L),
                    avatarSymbol = o.optString("avatarSymbol", ""),
                    colorTheme = o.optInt("colorTheme", 0),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(accounts: List<MuseAccount>) {
        val array = JSONArray()
        accounts.forEach { account ->
            array.put(
                JSONObject()
                    .put("id", account.id)
                    .put("displayName", account.displayName)
                    .put("taskLabel", account.taskLabel)
                    .put("createdAtMillis", account.createdAtMillis)
                    .put("lastOpenedAtMillis", account.lastOpenedAtMillis)
                    .put("avatarSymbol", account.avatarSymbol)
                    .put("colorTheme", account.colorTheme)
            )
        }
        prefs.edit().putString(KEY_ACCOUNTS, array.toString()).apply()
    }

    private companion object {
        const val PREFS = "vamos_accounts"
        const val KEY_ACCOUNTS = "accounts_json"
    }
}

/**
 * Real open-history per account (timestamps only, no content), feeding the
 * Monitor screen's 7-day activity chart. Counts only opens recorded by
 * this version; nothing is back-filled or invented.
 */
class ActivityStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun recordOpen(accountId: String, nowMillis: Long) {
        val kept = (load(accountId) + nowMillis)
            .filter { it > nowMillis - KEEP_MILLIS }
            .takeLast(MAX_EVENTS)
        prefs.edit()
            .putString(KEY_PREFIX + accountId, kept.joinToString(","))
            .apply()
    }

    fun load(accountId: String): List<Long> =
        prefs.getString(KEY_PREFIX + accountId, null)
            ?.split(",")
            ?.mapNotNull { it.toLongOrNull() }
            ?: emptyList()

    fun remove(accountId: String) {
        prefs.edit().remove(KEY_PREFIX + accountId).apply()
    }

    private companion object {
        const val PREFS = "vamos_activity"
        const val KEY_PREFIX = "opens_"
        const val KEEP_MILLIS = 30L * 24 * 60 * 60 * 1000
        const val MAX_EVENTS = 500
    }
}

/** Small owner preferences for the shell UI. No credentials, ever. */
class AppSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var confirmEmergency: Boolean
        get() = prefs.getBoolean(KEY_CONFIRM_EMERGENCY, true)
        set(value) = prefs.edit().putBoolean(KEY_CONFIRM_EMERGENCY, value).apply()

    var openAfterAdd: Boolean
        get() = prefs.getBoolean(KEY_OPEN_AFTER_ADD, true)
        set(value) = prefs.edit().putBoolean(KEY_OPEN_AFTER_ADD, value).apply()

    private companion object {
        const val PREFS = "vamos_settings"
        const val KEY_CONFIRM_EMERGENCY = "confirm_emergency"
        const val KEY_OPEN_AFTER_ADD = "open_after_add"
    }
}
