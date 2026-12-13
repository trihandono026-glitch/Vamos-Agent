package id.vamos.agent.network

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persists per-account proxy configuration (SharedPreferences + JSON),
 * following the AccountStore pattern. Passwords are never written here:
 * only [ProxyConfig.redacted] copies reach disk, so after a restart the
 * owner re-enters a password if their proxy needs one.
 */
class NetworkStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): List<ProxyConfig> {
        val raw = prefs.getString(KEY_CONFIGS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                ProxyConfig(
                    accountId = o.getString("accountId"),
                    type = ProxyType.valueOf(o.getString("type")),
                    host = o.getString("host"),
                    port = o.optInt("port", 0),
                    username = o.optString("username", ""),
                    regionLabel = o.optString("regionLabel", ""),
                    password = null,
                )
            }.filter { it.validate().isEmpty() }
        }.getOrDefault(emptyList())
    }

    fun save(manager: NetworkManager) {
        val array = JSONArray()
        manager.redactedConfigs().forEach { config ->
            array.put(
                JSONObject()
                    .put("accountId", config.accountId)
                    .put("type", config.type.name)
                    .put("host", config.host)
                    .put("port", config.port)
                    .put("username", config.username)
                    .put("regionLabel", config.regionLabel)
                // Deliberately no password field, ever.
            )
        }
        prefs.edit().putString(KEY_CONFIGS, array.toString()).apply()
    }

    private companion object {
        const val PREFS = "vamos_network"
        const val KEY_CONFIGS = "proxy_configs_json"
    }
}

/**
 * Persists per-account desired network settings (mode/on-off/
 * auto-reconnect/emergency latch) so closing the APK changes nothing.
 *
 * One preferences file per browser slot, written only by that slot's
 * process: SharedPreferences is not multi-process safe, and an account
 * is pinned to its slot, so each file has exactly one writer. Settings
 * for accounts sharing a slot sit side by side keyed by accountId and
 * saving one account rewrites the map with the others untouched.
 */
class AccountNetworkSettingsStore(context: Context, slot: Int) {
    private val prefs = context.getSharedPreferences(
        "vamos_account_network_slot_$slot",
        Context.MODE_PRIVATE,
    )

    fun loadAll(): Map<String, AccountNetworkSettings> =
        AccountNetworkSettingsCodec.decode(prefs.getString(KEY_SETTINGS, null))

    fun load(accountId: String): AccountNetworkSettings? = loadAll()[accountId]

    /** Save one account's settings; every other account is preserved. */
    fun save(settings: AccountNetworkSettings) {
        if (settings.validate().isNotEmpty()) return
        val all = loadAll().toMutableMap()
        all[settings.accountId] = settings
        // commit(), not apply(): the setting must survive the owner
        // closing the APK immediately after changing it.
        prefs.edit()
            .putString(KEY_SETTINGS, AccountNetworkSettingsCodec.encode(all.values))
            .commit()
    }

    private companion object {
        const val KEY_SETTINGS = "account_network_settings_v1"
    }
}

/**
 * Desired per-account network settings edited from the account card in
 * the main process (route/on-off/auto-reconnect/emergency/lane).
 * Persisted with commit() so closing the APK right after a change loses
 * nothing. The browser slot keeps its own store; the newer of the two
 * wins on open (see mergeAccountNetworkSettings). No password, cookie,
 * session, or connected claim is stored here.
 */
class AccountNetworkCardStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun loadAll(): Map<String, AccountNetworkSettings> =
        AccountNetworkSettingsCodec.decode(prefs.getString(KEY_SETTINGS, null))

    fun load(accountId: String): AccountNetworkSettings? = loadAll()[accountId]

    /** Save one account's card settings; other accounts are preserved. */
    fun save(settings: AccountNetworkSettings) {
        if (settings.validate().isNotEmpty()) return
        val all = loadAll().toMutableMap()
        all[settings.accountId] = settings
        prefs.edit()
            .putString(KEY_SETTINGS, AccountNetworkSettingsCodec.encode(all.values))
            .commit()
    }

    fun remove(accountId: String) {
        val all = loadAll().toMutableMap()
        if (all.remove(accountId) != null) {
            prefs.edit()
                .putString(
                    KEY_SETTINGS,
                    AccountNetworkSettingsCodec.encode(all.values),
                )
                .commit()
        }
    }

    private companion object {
        const val PREFS = "vamos_network_cards"
        const val KEY_SETTINGS = "account_network_card_settings_v2"
    }
}
