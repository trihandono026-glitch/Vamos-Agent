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
) {
    /** Stable WebView profile name for this account; never reused by another. */
    val profileName: String get() = profileNameFor(id)

    val badgeLetter: String
        get() = displayName.trim().firstOrNull()?.uppercase() ?: "V"

    companion object {
        fun profileNameFor(id: String): String =
            "vamos_" + id.lowercase().filter { it.isLetterOrDigit() || it == '_' || it == '-' }

        fun new(displayName: String, taskLabel: String, nowMillis: Long): MuseAccount =
            MuseAccount(
                id = UUID.randomUUID().toString(),
                displayName = displayName.trim(),
                taskLabel = taskLabel.trim(),
                createdAtMillis = nowMillis,
            )
    }
}

/** Quota is only ever shown from a proven source; until then it is unavailable. */
sealed interface QuotaState {
    data object Unavailable : QuotaState
    data class Known(val label: String) : QuotaState
}

/** No official quota source is connected yet, so the UI must say so honestly. */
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
            )
        }
        prefs.edit().putString(KEY_ACCOUNTS, array.toString()).apply()
    }

    private companion object {
        const val PREFS = "vamos_accounts"
        const val KEY_ACCOUNTS = "accounts_json"
    }
}
