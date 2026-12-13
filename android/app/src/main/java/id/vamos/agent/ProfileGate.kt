package id.vamos.agent

import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Isolation gate — the one rule this product must never break.
 *
 * Each account gets its own AndroidX WebKit profile, so cookies and site data
 * are isolated by the WebView itself. If the device WebView does not support
 * MULTI_PROFILE we REFUSE to open the account instead of falling back to the
 * shared default profile, which would mix sessions between accounts.
 */
object ProfileGate {

    fun isMultiProfileSupported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /**
     * Attach [account]'s profile to [webView]. Must be called before the first
     * loadUrl. Returns false when isolation cannot be guaranteed; the caller
     * must then show the update-WebView message and load nothing.
     */
    fun attachProfile(webView: WebView, account: MuseAccount): Boolean {
        if (!isMultiProfileSupported()) return false
        ProfileStore.getInstance().getOrCreateProfile(account.profileName)
        WebViewCompat.setProfile(webView, account.profileName)
        return WebViewCompat.getProfile(webView)?.name == account.profileName
    }

    /** Names of profiles that currently exist on this device. */
    fun existingProfileNames(): Set<String> {
        if (!isMultiProfileSupported()) return emptySet()
        return ProfileStore.getInstance().allProfileNames.toSet()
    }

    /**
     * Delete an account's profile and its session data with it.
     * Returns true when the profile is gone (or never existed).
     */
    fun deleteProfile(account: MuseAccount): Boolean {
        if (!isMultiProfileSupported()) return false
        val store = ProfileStore.getInstance()
        if (account.profileName !in store.allProfileNames) return true
        return store.deleteProfile(account.profileName)
    }
}
