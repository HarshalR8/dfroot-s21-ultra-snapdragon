package me.weishu.kernelsu.compat

import android.os.FileObserver
import android.util.Log
import java.io.File

/**
 * Android 14+ (API 34) "safer dynamic code loading": ART / app_process refuse to
 * load a dex/jar that is writable. libsu's RootService dumps `main.jar` into our
 * (device-encrypted) cache writable, so the `:root:0` process RootServerMain aborts
 * with: "Writable dex file '.../cache/main.jar' is not allowed" (hit on Android 15).
 *
 * Fix — same pattern as Shizuku (relock rish) and Aster (replace group/other-writable
 * root-process file before each bind): make main.jar read-only before it is loaded.
 * We own the file (our own cache), so no root is needed to chmod it.
 *   - a FileObserver locks it the instant libsu finishes writing it, before
 *     app_process64 can open the dex;
 *   - lock() also covers the case where libsu reuses an existing main.jar.
 *
 * NOTE (p3q): needs on-device validation once the full load/manager flow is stable.
 * If the FileObserver loses the race on first cold bind, the caller should lock() and
 * re-bind (write-once → lock → retry).
 */
object DexReadOnlyGuard {
    private const val TAG = "DexGuard"
    private const val JAR = "main.jar"

    private val observers = java.util.concurrent.ConcurrentHashMap<String, FileObserver>()

    /** Clear all write bits (-> 0444) if the file exists. Returns true if now read-only. */
    fun lock(jar: File): Boolean {
        if (!jar.exists()) return false
        val ok = jar.setReadOnly()
        Log.i(TAG, "lock ${jar.path} readOnly=$ok writable=${jar.canWrite()}")
        return ok && !jar.canWrite()
    }

    /**
     * Delete a stale (possibly already read-only) main.jar so libsu can write a fresh
     * one. MUST be called before the app touches the root service — a left-over 0444
     * main.jar makes libsu's write fail with EACCES and the root service never binds.
     */
    fun clearStale(cacheDir: File) {
        val jar = File(cacheDir, JAR)
        if (jar.exists()) {
            jar.setWritable(true, true)
            val del = jar.delete()
            Log.i(TAG, "clearStale ${jar.path} deleted=$del")
        }
    }

    /**
     * Watch cacheDir and lock main.jar the moment libsu finishes WRITING it (CLOSE_WRITE),
     * before app_process64 reads the dex. Idempotent; call for BOTH the CE cacheDir and
     * createDeviceProtectedStorageContext().cacheDir (libsu uses the DE cache for
     * directBootAware apps). Does NOT lock proactively — that would block libsu's write.
     */
    @Suppress("DEPRECATION")
    fun install(cacheDir: File) {
        val key = cacheDir.absolutePath
        if (observers.containsKey(key)) return
        val mask = FileObserver.CLOSE_WRITE or FileObserver.CREATE or FileObserver.MOVED_TO
        val obs = object : FileObserver(key, mask) {
            override fun onEvent(event: Int, path: String?) {
                if (path == JAR) lock(File(cacheDir, JAR))
            }
        }
        observers[key] = obs
        obs.startWatching()
        Log.i(TAG, "watching $key for $JAR")
    }
}
