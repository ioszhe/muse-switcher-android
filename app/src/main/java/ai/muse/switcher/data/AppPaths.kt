package ai.muse.switcher.data

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AppPaths {
    @Volatile
    private var initialized = false
    private lateinit var rootDir: File

    val dataDir: File
        get() = rootDir.also { it.mkdirs() }

    val accountsFile: File
        get() = File(dataDir, "accounts.json")

    val configFile: File
        get() = File(dataDir, "config.json")

    val quotasFile: File
        get() = File(dataDir, "quotas.json")

    val syncMetaFile: File
        get() = File(dataDir, "sync_meta.json")

    val actionCacheFile: File
        get() = File(dataDir, "quota_action.txt")

    val runtimeCookiesDir: File
        get() = File(dataDir, "runtime_cookies").also { it.mkdirs() }

    val importedCookiesDir: File
        get() = File(dataDir, "imported_cookies").also { it.mkdirs() }

    val webDataDir: File
        get() = File(dataDir, "webdata").also { it.mkdirs() }

    val markersDir: File
        get() = File(dataDir, "markers").also { it.mkdirs() }

    val logFile: File
        get() = File(dataDir, "webview.log")

    fun init(context: Context) {
        if (initialized) return
        rootDir = File(context.applicationContext.filesDir, "data").apply { mkdirs() }
        runtimeCookiesDir
        importedCookiesDir
        webDataDir
        markersDir
        initialized = true
    }

    fun safeKey(email: String): String {
        val raw = email.trim().lowercase(Locale.US)
        val cleaned = raw.replace(Regex("[^a-z0-9._-]"), "_")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .take(4)
            .joinToString("") { "%02x".format(it) }
        val prefix = cleaned.take(48).ifEmpty { "acct" }
        return "${prefix}_$digest"
    }

    fun profileName(email: String): String = "acct_${safeKey(email)}"

    fun runtimeCookieFile(email: String): File = File(runtimeCookiesDir, "${safeKey(email)}.json")

    fun importedCookieFile(email: String): File = File(importedCookiesDir, "${safeKey(email)}.json")

    fun accountWebDataDir(email: String): File = File(webDataDir, safeKey(email)).also { it.mkdirs() }

    fun localStorageFile(email: String): File = File(accountWebDataDir(email), "localStorage.json")

    fun pendingClearMarker(email: String): File = File(markersDir, "${safeKey(email)}.pending_clear")

    fun resolveSourceCookieFile(account: Account): File? {
        if (account.secret.isNotBlank()) {
            val f = File(account.secret)
            if (f.exists()) return f
        }
        val imp = importedCookieFile(account.email)
        return if (imp.exists()) imp else null
    }

    fun ensureRuntimeCookie(account: Account): File? {
        val rt = runtimeCookieFile(account.email)
        if (rt.exists() && rt.length() > 2L) return rt
        val src = resolveSourceCookieFile(account) ?: return null
        return runCatching {
            src.copyTo(rt, overwrite = true)
            rt
        }.getOrNull()
    }

    fun removeAccountData(email: String) {
        runCatching { runtimeCookieFile(email).delete() }
        runCatching { importedCookieFile(email).delete() }
        runCatching { pendingClearMarker(email).delete() }
        runCatching { accountWebDataDir(email).deleteRecursively() }
    }

    @Synchronized
    fun log(message: String) {
        runCatching {
            if (!initialized) return
            if (logFile.exists() && logFile.length() > 512 * 1024) {
                val tail = logFile.readLines().takeLast(400)
                logFile.writeText(tail.joinToString("\n") + "\n")
            }
            val ts = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            logFile.appendText("[$ts] $message\n")
        }
    }

    fun readRecentLogs(maxLines: Int = 200): String {
        return runCatching {
            if (!logFile.exists()) return "暂无日志"
            val lines = logFile.readLines()
            lines.takeLast(maxLines).joinToString("\n").ifBlank { "暂无日志" }
        }.getOrDefault("读取日志失败")
    }

    fun clearLogs() {
        runCatching { if (logFile.exists()) logFile.writeText("") }
    }
}
