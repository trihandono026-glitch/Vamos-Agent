package id.vamos.agent

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.webkit.WebView
import id.vamos.agent.network.BrowserSlots

/**
 * Process bootstrap for the per-account browser spike (P4.1).
 *
 * Android forbids two processes using WebView with the same data directory,
 * and ProxyController overrides are process-wide. So each browser slot runs
 * in its own process (:browser_a / :browser_b) with its own WebView data
 * directory suffix, set here — in Application.onCreate, before any WebView
 * exists in that process. The main process never creates a WebView.
 */
class VamosApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        val suffix = browserSuffixForProcess(currentProcessName())
        if (suffix != null) {
            // Must happen before the first WebView in this process.
            WebView.setDataDirectorySuffix(suffix)
        }
    }

    private fun currentProcessName(): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            val pid = android.os.Process.myPid()
            val manager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            manager.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
        }

    companion object {
        /** "id.vamos.agent:browser_a" -> "browser_a"; main/other -> null. */
        fun browserSuffixForProcess(processName: String?): String? {
            val suffix = processName?.substringAfter(':', "") ?: return null
            return suffix.takeIf {
                it == BrowserSlots.processSuffix(0) || it == BrowserSlots.processSuffix(1)
            }
        }
    }
}
