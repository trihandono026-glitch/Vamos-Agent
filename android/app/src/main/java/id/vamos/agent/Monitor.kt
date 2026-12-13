package id.vamos.agent

import android.app.ActivityManager
import android.content.Context

/** Small honest monitor strip: real numbers from this device, nothing invented. */
data class MonitorSnapshot(
    val appHeapUsedMb: Long,
    val appHeapMaxMb: Long,
    val deviceRamUsedPercent: Int,
    val profileCount: Int,
    val activeWebViews: Int,
)

/**
 * [profileCount] is the number of accounts (each owns one isolated profile
 * in its browser slot). The main process must not query ProfileStore: since
 * P4.1 profiles live in the browser processes' data directories.
 */
fun readMonitor(context: Context, activeWebViews: Int, profileCount: Int): MonitorSnapshot {
    val runtime = Runtime.getRuntime()
    val heapUsed = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
    val heapMax = runtime.maxMemory() / (1024 * 1024)

    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val memoryInfo = ActivityManager.MemoryInfo()
    activityManager.getMemoryInfo(memoryInfo)
    val ramPercent = if (memoryInfo.totalMem > 0) {
        ((memoryInfo.totalMem - memoryInfo.availMem) * 100 / memoryInfo.totalMem).toInt()
    } else {
        0
    }

    return MonitorSnapshot(
        appHeapUsedMb = heapUsed,
        appHeapMaxMb = heapMax,
        deviceRamUsedPercent = ramPercent,
        profileCount = profileCount,
        activeWebViews = activeWebViews,
    )
}
