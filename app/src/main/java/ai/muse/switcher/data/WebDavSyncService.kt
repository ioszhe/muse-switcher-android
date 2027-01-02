package ai.muse.switcher.data

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = "MuseSwitcher/accounts.musesync",
    val syncPassword: String = "",
    val deviceName: String = defaultDeviceName(),
    val lastSyncAt: Long = 0L
) {
    val effectiveDeviceName: String
        get() = deviceName.trim().ifEmpty { defaultDeviceName() }

    val isReady: Boolean
        get() = url.trim().isNotEmpty() && remotePath.trim().isNotEmpty() && syncPassword.length >= 4

    fun normalizedBaseUrl(): String? {
        var raw = url.trim()
        if (raw.isEmpty()) return null
        if (!raw.contains("://")) raw = "https://$raw"
        if (!raw.endsWith("/")) raw += "/"
        return raw
    }

    fun pathSegments(): List<String> = remotePath
        .trim()
        .replace("\\", "/")
        .split("/")
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != "." && it != ".." }

    fun targetUrl(): String? {
        val base = normalizedBaseUrl() ?: return null
        val segs = pathSegments()
        if (segs.isEmpty()) return null
        return base + segs.joinToString("/") { encodeSegment(it) }
    }

    fun parentDirUrls(): List<String> {
        val base = normalizedBaseUrl() ?: return emptyList()
        val segs = pathSegments()
        if (segs.size <= 1) return emptyList()
        var cur = base
        return segs.dropLast(1).map { s ->
            cur += "${encodeSegment(s)}/"
            cur
        }
    }

    private fun encodeSegment(seg: String): String {
        return java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
    }

    companion object {
        private const val PREF_NAME = "webdav_sync"

        fun defaultDeviceName(): String {
            val mfr = android.os.Build.MANUFACTURER.orEmpty().trim()
            val model = android.os.Build.MODEL.orEmpty().trim()
            val combined = if (model.startsWith(mfr, ignoreCase = true)) model else "$mfr $model".trim()
            return combined.ifEmpty { "Android" }.take(60)
        }

        fun load(context: Context): WebDavConfig {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            return WebDavConfig(
                url = sp.getString("url", "") ?: "",
                username = sp.getString("username", "") ?: "",
                password = sp.getString("password", "") ?: "",
                remotePath = sp.getString("remotePath", "MuseSwitcher/accounts.musesync")
                    .takeUnless { it.isNullOrBlank() } ?: "MuseSwitcher/accounts.musesync",
                syncPassword = sp.getString("syncPassword", "") ?: "",
                deviceName = sp.getString("deviceName", "")
                    .takeUnless { it.isNullOrBlank() } ?: defaultDeviceName(),
                lastSyncAt = sp.getLong("lastSyncAt", 0L)
            )
        }

        fun save(context: Context, cfg: WebDavConfig) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString("url", cfg.url.trim())
                .putString("username", cfg.username.trim())
                .putString("password", cfg.password)
                .putString("remotePath", cfg.remotePath.trim().ifEmpty { "MuseSwitcher/accounts.musesync" })
                .putString("syncPassword", cfg.syncPassword)
                .putString("deviceName", cfg.effectiveDeviceName)
                .putLong("lastSyncAt", cfg.lastSyncAt)
                .apply()
        }
    }
}

/**
 * 与 Mac 端 WebDavSync.swift 字节级一致的加密信封：
 * "MSYNC01\0" (8B) + salt (16B) + nonce (12B) + AES-256-GCM(gzip(json)) + tag (16B)
 * KDF: PBKDF2-HMAC-SHA256, 100000 iterations, 256-bit key, AAD = magic
 */
object MuseSyncCrypto {
    private val MAGIC = byteArrayOf(0x4D, 0x53, 0x59, 0x4E, 0x43, 0x30, 0x31, 0x00) // "MSYNC01\0"
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val TAG_LEN = 16
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val bytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    private fun gzip(input: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(input) }
        return bos.toByteArray()
    }

    private fun gunzip(input: ByteArray): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(input)).use { it.readBytes() }
    }

    fun encrypt(jsonBytes: ByteArray, password: String): ByteArray {
        require(password.length >= 4) { "请先设置至少 4 位的同步加密密码" }
        val compressed = gzip(jsonBytes)
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val nonce = ByteArray(NONCE_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LEN * 8, nonce))
        cipher.updateAAD(MAGIC)
        val cipherAndTag = cipher.doFinal(compressed)

        return ByteArrayOutputStream(MAGIC.size + SALT_LEN + NONCE_LEN + cipherAndTag.size).apply {
            write(MAGIC)
            write(salt)
            write(nonce)
            write(cipherAndTag)
        }.toByteArray()
    }

    fun decrypt(blob: ByteArray, password: String): ByteArray {
        require(password.length >= 4) { "请先设置至少 4 位的同步加密密码" }
        val minLen = MAGIC.size + SALT_LEN + NONCE_LEN + TAG_LEN
        require(blob.size > minLen) { "远端文件不是有效的 .musesync 同步包" }
        for (i in MAGIC.indices) {
            if (blob[i] != MAGIC[i]) {
                throw IllegalArgumentException("远端文件不是有效的 .musesync 同步包")
            }
        }
        var idx = MAGIC.size
        val salt = blob.copyOfRange(idx, idx + SALT_LEN)
        idx += SALT_LEN
        val nonce = blob.copyOfRange(idx, idx + NONCE_LEN)
        idx += NONCE_LEN
        val cipherAndTag = blob.copyOfRange(idx, blob.size)
        val key = deriveKey(password, salt)

        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LEN * 8, nonce))
            cipher.updateAAD(MAGIC)
            val compressed = cipher.doFinal(cipherAndTag)
            gunzip(compressed)
        } catch (e: Exception) {
            throw IllegalStateException("解密失败：同步加密密码不正确或文件已损坏", e)
        }
    }
}

data class SyncMergeResult(
    val accounts: List<Account>,
    val config: AppConfig,
    val quotas: MutableMap<String, QuotaInfo>,
    val added: Int,
    val updated: Int,
    val removed: Int,
    val skipped: Int,
    val orderChanged: Boolean,
    val changedEmails: List<String>,
    val lastSyncAt: Long
) {
    val summary: String
        get() = "新增 $added · 更新 $updated · 删除 $removed · 无变化 $skipped" + if (orderChanged) " · 顺序已更新" else ""
}

object WebDavSyncService {
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun authHeader(cfg: WebDavConfig): String? {
        val user = cfg.username.trim()
        if (user.isEmpty() && cfg.password.isEmpty()) return null
        val raw = "$user:${cfg.password}".toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    private fun statusError(code: Int, action: String): String = when (code) {
        401 -> "HTTP 401：用户名或应用密码错误（坚果云需使用「应用密码」）"
        403 -> "HTTP 403：没有访问权限"
        404 -> "HTTP 404：路径不存在"
        409 -> "HTTP 409：远端目录冲突，请检查 WebDAV 地址"
        else -> "HTTP $code：${action}失败"
    }

    suspend fun testConnection(cfg: WebDavConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = cfg.normalizedBaseUrl() ?: error("WebDAV 地址无效")
            val req = Request.Builder()
                .url(base)
                .method("PROPFIND", null)
                .header("Depth", "0")
                .header("User-Agent", "MuseSwitcher-Android/2.0")
                .apply { authHeader(cfg)?.let { header("Authorization", it) } }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code in 200..299) {
                    "连接成功（HTTP ${resp.code}）"
                } else {
                    error(statusError(resp.code, "连接检查"))
                }
            }
        }
    }

    suspend fun download(cfg: WebDavConfig): Result<ByteArray?> = withContext(Dispatchers.IO) {
        runCatching {
            val target = cfg.targetUrl() ?: error("WebDAV 地址或远程路径无效")
            val req = Request.Builder()
                .url(target)
                .get()
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "MuseSwitcher-Android/2.0")
                .apply { authHeader(cfg)?.let { header("Authorization", it) } }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@use null
                if (resp.code !in 200..299) error(statusError(resp.code, "下载"))
                resp.body?.bytes() ?: error("远端响应为空")
            }
        }
    }

    suspend fun upload(cfg: WebDavConfig, data: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val target = cfg.targetUrl() ?: error("WebDAV 地址或远程路径无效")
            for (dir in cfg.parentDirUrls()) {
                val mkReq = Request.Builder()
                    .url(dir)
                    .method("MKCOL", ByteArray(0).toRequestBody(null))
                    .header("User-Agent", "MuseSwitcher-Android/2.0")
                    .apply { authHeader(cfg)?.let { header("Authorization", it) } }
                    .build()
                httpClient.newCall(mkReq).execute().use { resp ->
                    if (resp.code !in 200..399 && resp.code != 405 && resp.code != 409) {
                        error(statusError(resp.code, "创建目录"))
                    }
                }
            }
            val putReq = Request.Builder()
                .url(target)
                .put(data.toRequestBody("application/octet-stream".toMediaType()))
                .header("User-Agent", "MuseSwitcher-Android/2.0")
                .apply { authHeader(cfg)?.let { header("Authorization", it) } }
                .build()
            httpClient.newCall(putReq).execute().use { resp ->
                if (resp.code !in 200..299) error(statusError(resp.code, "上传"))
            }
        }
    }

    fun buildManifest(
        accounts: List<Account>,
        config: AppConfig,
        quotas: Map<String, QuotaInfo>,
        deviceName: String = "",
        bumpOrder: Boolean = false
    ): JSONObject {
        val now = System.currentTimeMillis() / 1000L
        val effDevice = deviceName.trim().ifEmpty { WebDavConfig.defaultDeviceName() }
        val deleted = StoreService.loadDeletedMap()
        var orderTs = StoreService.loadOrderUpdatedAt()
        if (bumpOrder || orderTs <= 0L) {
            orderTs = now
            StoreService.saveOrderUpdatedAt(orderTs)
        }
        val accArr = JSONArray()
        val orderArr = JSONArray()

        for (a in accounts) {
            if (a.type == "blank") continue
            orderArr.put(a.email)
            val site = a.site.ifBlank { "muse" }
            val o = JSONObject().apply {
                put("email", a.email)
                put("type", a.type)
                put("profileId", a.profileId)
                put("lastUsed", a.lastUsed)
                put("updatedAt", if (a.updatedAt > 0L) a.updatedAt else a.lastUsed)
                put("site", site)
                if (!a.name.isNullOrBlank()) put("name", a.name)
                if (!a.createdBy.isNullOrBlank()) put("createdBy", a.createdBy)
                if (a.homeUrl.isNotBlank()) put("homeUrl", a.homeUrl)
                if (a.proxy.isNotBlank()) put("proxy", a.proxy.trim())
                if (site == "google") {
                    put("googleApps", JSONArray().apply { a.googleApps.forEach { put(it) } })
                }
                if (!a.password.isNullOrBlank()) put("password", a.password)
                if (!a.clientId.isNullOrBlank()) put("client_id", a.clientId)
                if (!a.refreshToken.isNullOrBlank()) put("refresh_token", a.refreshToken)
            }

            if (a.type == "cookie") {
                val rt = AppPaths.runtimeCookieFile(a.email)
                val best = if (rt.exists() && rt.length() > 2L) rt else AppPaths.resolveSourceCookieFile(a)
                val cookies = StoreService.loadCookies(best, filterExpired = false)
                val cArr = JSONArray()
                for (c in cookies) {
                    cArr.put(JSONObject().apply {
                        put("name", c.name)
                        put("value", c.value)
                        put("domain", c.domain)
                        put("path", c.path)
                        put("expires", c.expires)
                        put("httpOnly", c.httpOnly)
                        put("secure", c.secure)
                        if (!c.sameSite.isNullOrBlank()) put("sameSite", c.sameSite)
                    })
                }
                o.put("cookies", cArr)
                o.put("cookieUpdatedAt", if (best != null && best.exists()) best.lastModified() / 1000L else 0L)
                if (site == "muse") {
                    val lsRaw = StoreService.readLocalStorageJson(a.email)
                    if (!lsRaw.isNullOrBlank()) {
                        runCatching { o.put("localStorage", JSONObject(lsRaw)) }
                    }
                }
            } else if (a.type == "link" && a.secret.isNotBlank() && !a.secret.startsWith("/")) {
                o.put("secretInline", a.secret)
            }

            quotas[a.email]?.takeIf { it.ts > 0L }?.let { q ->
                o.put("quota", JSONObject().apply {
                    put("ok", q.ok)
                    put("plan", q.plan)
                    put("text", q.text)
                    if (q.percent != null) put("percent", q.percent) else put("percent", JSONObject.NULL)
                    put("detail", q.detail)
                    put("extra", q.extra)
                    put("status", q.status)
                    if (q.source.isNotBlank()) put("source", q.source)
                    put("ts", q.ts)
                })
            }
            accArr.put(o)
        }

        val delObj = JSONObject()
        deleted.forEach { (k, v) -> if (v > 0L) delObj.put(k, v) }

        return JSONObject().apply {
            put("version", 1)
            put("exportedAt", now)
            put("device", "android")
            put("deviceName", effDevice)
            put("config", JSONObject().apply {
                put("KeepAlive", config.keepAlive)
                put("CookieDomains", JSONArray().apply { config.cookieDomains.forEach { put(it) } })
            })
            put("accounts", accArr)
            put("order", orderArr)
            put("orderUpdatedAt", orderTs)
            put("deleted", delObj)
        }
    }

    fun mergeManifest(
        remote: JSONObject,
        localAccounts: List<Account>,
        localConfig: AppConfig,
        localQuotas: Map<String, QuotaInfo>,
        applyRemoteOrderIfUntracked: Boolean = false
    ): SyncMergeResult {
        val now = System.currentTimeMillis() / 1000L
        val remoteArr = remote.optJSONArray("accounts") ?: error("同步包格式无效")
        val remoteDelObj = remote.optJSONObject("deleted")
        val localDeleted = StoreService.loadDeletedMap()
        val remoteDeleted = mutableMapOf<String, Long>()
        if (remoteDelObj != null) {
            val keys = remoteDelObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = remoteDelObj.optLong(k, 0L)
                if (v > 0L) {
                    remoteDeleted[k] = v
                    if (v > (localDeleted[k] ?: 0L)) localDeleted[k] = v
                }
            }
        }

        val quotas = localQuotas.toMutableMap()
        val changedEmails = mutableListOf<String>()
        var added = 0
        var updated = 0
        var removed = 0
        var skipped = 0

        // 1. 应用远端删除记录
        val mergedList = mutableListOf<Account>()
        for (a in localAccounts) {
            val delTs = remoteDeleted[a.email] ?: 0L
            val bestFile = if (a.type == "cookie") {
                val rt = AppPaths.runtimeCookieFile(a.email)
                if (rt.exists()) rt else AppPaths.resolveSourceCookieFile(a)
            } else null
            val localCookieTs = if (bestFile != null && bestFile.exists()) bestFile.lastModified() / 1000L else 0L
            val localTs = maxOf(a.updatedAt, a.lastUsed, localCookieTs)
            if (delTs > 0L && delTs > localTs) {
                quotas.remove(a.email)
                AppPaths.removeAccountData(a.email)
                changedEmails.add(a.email)
                removed++
                continue
            }
            mergedList.add(a)
        }
        val byIndex = mergedList.withIndex().associate { it.value.email to it.index }.toMutableMap()

        // 2. 合并远端账号
        for (i in 0 until remoteArr.length()) {
            val r = remoteArr.optJSONObject(i) ?: continue
            val em = r.optString("email").trim()
            val rType = r.optString("type", "cookie").ifBlank { "cookie" }
            if (em.isEmpty() || rType == "blank") continue

            val rUpdated = r.optLong("updatedAt", 0L).let { if (it > 0L) it else r.optLong("lastUsed", 0L) }
            val rLastUsed = r.optLong("lastUsed", 0L)
            val rCookieTs = r.optLong("cookieUpdatedAt", 0L)
            val lDelTs = localDeleted[em] ?: 0L
            if (lDelTs > 0L && lDelTs > maxOf(rUpdated, rLastUsed, rCookieTs)) {
                skipped++
                continue
            }

            val rSite = r.optString("site", "muse").trim().lowercase(Locale.US).ifBlank { "muse" }
            val rHomeUrl = r.optString("homeUrl", "").trim()
            val rHasProxy = r.has("proxy") && !r.isNull("proxy")
            val rProxy = if (rHasProxy) r.optString("proxy", "").trim().take(300) else ""
            val rAppsArr = r.optJSONArray("googleApps")
            val rApps = buildList {
                if (rAppsArr != null) {
                    for (j in 0 until rAppsArr.length()) {
                        val s = rAppsArr.optString(j).trim().lowercase(Locale.US)
                        if (s.isNotEmpty() && !contains(s)) add(s)
                    }
                }
            }
            val rCookies = parseCookiesFromArray(r.optJSONArray("cookies"))
            val rLs = r.optJSONObject("localStorage")
            val rQuota = r.optJSONObject("quota")?.let { parseQuota(it) }

            val idx = byIndex[em]
            if (idx == null) {
                var newSecret = ""
                if (rType == "cookie") {
                    val imp = AppPaths.importedCookieFile(em)
                    val rt = AppPaths.runtimeCookieFile(em)
                    StoreService.saveCookies(imp, rCookies)
                    StoreService.saveCookies(rt, rCookies)
                    if (rCookieTs > 0L) {
                        imp.setLastModified(rCookieTs * 1000L)
                        rt.setLastModified(rCookieTs * 1000L)
                    }
                    newSecret = imp.absolutePath
                    if (rSite == "muse" && rLs != null && rLs.length() > 0) {
                        StoreService.saveLocalStorageJson(em, rLs.toString())
                    }
                } else if (rType == "link") {
                    newSecret = r.optString("secretInline", r.optString("secret", ""))
                }
                val rHasApps = r.has("googleApps") && !r.isNull("googleApps")
                val newAcc = Account(
                    email = em,
                    type = rType,
                    secret = newSecret,
                    profileId = r.optString("profileId", ""),
                    lastUsed = rLastUsed,
                    updatedAt = if (rUpdated > 0L) rUpdated else now,
                    name = r.optString("name", "").takeIf { it.isNotBlank() },
                    createdBy = r.optString("createdBy", "").takeIf { it.isNotBlank() },
                    site = rSite,
                    homeUrl = rHomeUrl,
                    proxy = rProxy,
                    googleApps = if (rSite == "google") rApps else emptyList(),
                    hasExplicitApps = rSite == "google" && rHasApps,
                    password = r.optString("password", "").takeIf { it.isNotBlank() },
                    clientId = r.optString("client_id", "").takeIf { it.isNotBlank() },
                    refreshToken = r.optString("refresh_token", "").takeIf { it.isNotBlank() }
                )
                byIndex[em] = mergedList.size
                mergedList.add(newAcc)
                if (em in localDeleted && maxOf(rUpdated, rLastUsed, rCookieTs) >= lDelTs) {
                    localDeleted.remove(em)
                }
                if (rQuota != null && rQuota.ts > 0L) quotas[em] = rQuota
                changedEmails.add(em)
                added++
            } else {
                var cur = mergedList[idx]
                var changed = false
                val lUpdated = maxOf(cur.updatedAt, cur.lastUsed)
                val remoteMetaNewer = rUpdated > lUpdated

                if (rLastUsed > cur.lastUsed) {
                    cur = cur.copy(lastUsed = rLastUsed)
                    changed = true
                }
                val rHasApps = r.has("googleApps") && !r.isNull("googleApps")
                val rCreatedBy = r.optString("createdBy", "").trim()
                if (remoteMetaNewer) {
                    cur = cur.copy(
                        name = r.optString("name", "").takeIf { it.isNotBlank() },
                        createdBy = rCreatedBy.takeIf { it.isNotBlank() } ?: cur.createdBy,
                        site = rSite,
                        homeUrl = rHomeUrl,
                        proxy = if (r.has("proxy")) rProxy else cur.proxy,
                        googleApps = if (rSite == "google") rApps else emptyList(),
                        hasExplicitApps = rSite == "google" && rHasApps,
                        profileId = r.optString("profileId", cur.profileId).ifBlank { cur.profileId },
                        password = r.optString("password", "").takeIf { it.isNotBlank() } ?: cur.password,
                        clientId = r.optString("client_id", "").takeIf { it.isNotBlank() } ?: cur.clientId,
                        refreshToken = r.optString("refresh_token", "").takeIf { it.isNotBlank() } ?: cur.refreshToken,
                        updatedAt = rUpdated
                    )
                    changed = true
                } else {
                    if (cur.name.isNullOrBlank() && r.optString("name", "").isNotBlank()) {
                        cur = cur.copy(name = r.optString("name"))
                        changed = true
                    }
                    if (cur.site.isBlank() && rSite.isNotBlank()) {
                        cur = cur.copy(site = rSite)
                        changed = true
                    }
                    if (cur.homeUrl.isBlank() && rHomeUrl.isNotBlank()) {
                        cur = cur.copy(homeUrl = rHomeUrl)
                        changed = true
                    }
                    if (cur.proxy.isBlank() && rProxy.isNotBlank()) {
                        cur = cur.copy(proxy = rProxy)
                        changed = true
                    }
                }
                if (cur.createdBy.isNullOrBlank() && rCreatedBy.isNotBlank()) {
                    cur = cur.copy(createdBy = rCreatedBy)
                    changed = true
                }

                if (rType == "cookie" && rCookies.isNotEmpty()) {
                    val rt = AppPaths.runtimeCookieFile(em)
                    val best = if (rt.exists() && rt.length() > 2L) rt else AppPaths.resolveSourceCookieFile(cur)
                    val lCookieTs = if (best != null && best.exists()) best.lastModified() / 1000L else 0L
                    val lCookies = StoreService.loadCookies(best, filterExpired = false)
                    if (lCookies.isEmpty() || rCookieTs > lCookieTs + 2L) {
                        val imp = AppPaths.importedCookieFile(em)
                        StoreService.saveCookies(imp, rCookies)
                        StoreService.saveCookies(rt, rCookies)
                        if (rCookieTs > 0L) {
                            imp.setLastModified(rCookieTs * 1000L)
                            rt.setLastModified(rCookieTs * 1000L)
                        }
                        cur = cur.copy(secret = imp.absolutePath)
                        changed = true
                    }
                }

                if (rSite == "muse" && rLs != null && rLs.length() > 0) {
                    val curRaw = StoreService.readLocalStorageJson(em)
                    val mergedLs = runCatching {
                        if (!curRaw.isNullOrBlank()) JSONObject(curRaw) else JSONObject()
                    }.getOrDefault(JSONObject())
                    var lsChanged = false
                    val keys = rLs.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = rLs.opt(k)
                        if (!mergedLs.has(k) || (remoteMetaNewer && mergedLs.opt(k)?.toString() != v?.toString())) {
                            mergedLs.put(k, v)
                            lsChanged = true
                        }
                    }
                    if (lsChanged) {
                        StoreService.saveLocalStorageJson(em, mergedLs.toString())
                        changed = true
                    }
                }

                if (rQuota != null && rQuota.ts > (quotas[em]?.ts ?: 0L)) {
                    quotas[em] = rQuota
                    changed = true
                }

                mergedList[idx] = cur
                if (changed) {
                    changedEmails.add(em)
                    updated++
                } else {
                    skipped++
                }
            }
        }

        // 3. 合并账号顺序
        var orderChanged = false
        val rOrderArr = remote.optJSONArray("order")
        val remoteOrder = buildList {
            if (rOrderArr != null && rOrderArr.length() > 0) {
                for (i in 0 until rOrderArr.length()) {
                    val em = rOrderArr.optString(i).trim()
                    if (em.isNotEmpty()) add(em)
                }
            } else {
                for (i in 0 until remoteArr.length()) {
                    val o = remoteArr.optJSONObject(i) ?: continue
                    val em = o.optString("email").trim()
                    if (em.isNotEmpty() && o.optString("type", "cookie") != "blank") add(em)
                }
            }
        }
        val rOrderTs = remote.optLong("orderUpdatedAt", 0L)
        val lOrderTs = StoreService.loadOrderUpdatedAt()
        val shouldApplyOrder = remoteOrder.isNotEmpty() && (
            rOrderTs > lOrderTs || (applyRemoteOrderIfUntracked && rOrderTs == 0L && lOrderTs == 0L)
        )
        val finalAccounts = if (shouldApplyOrder) {
            val before = mergedList.map { it.email }
            val rank = remoteOrder.withIndex().associate { it.value to it.index }
            val nonBlank = mergedList.filter { it.type != "blank" }
            val blanks = mergedList.filter { it.type == "blank" }
            val pos = nonBlank.withIndex().associate { it.value.email to it.index }
            val sorted = nonBlank.sortedWith(
                compareBy(
                    { if (it.email in rank) 0 else 1 },
                    { rank[it.email] ?: (pos[it.email] ?: 0) }
                )
            ) + blanks
            if (sorted.map { it.email } != before) orderChanged = true
            if (rOrderTs > lOrderTs) StoreService.saveOrderUpdatedAt(rOrderTs)
            sorted
        } else {
            mergedList
        }

        // 4. 合并 CookieDomains
        val mergedDomains = localConfig.cookieDomains.toMutableList()
        remote.optJSONObject("config")?.optJSONArray("CookieDomains")?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.optString(i).trim()
                if (d.isNotEmpty() && d !in mergedDomains) mergedDomains.add(d)
            }
        }
        val mergedConfig = localConfig.copy(cookieDomains = mergedDomains.ifEmpty { listOf("muse.ai", "meta.com") })

        StoreService.saveAccounts(finalAccounts)
        StoreService.saveConfig(mergedConfig)
        QuotaService.saveCached(quotas)
        StoreService.saveDeletedMap(localDeleted, lastSyncAt = now)

        return SyncMergeResult(
            accounts = finalAccounts,
            config = mergedConfig,
            quotas = quotas,
            added = added,
            updated = updated,
            removed = removed,
            skipped = skipped,
            orderChanged = orderChanged,
            changedEmails = changedEmails,
            lastSyncAt = now
        )
    }

    private fun parseCookiesFromArray(arr: JSONArray?): List<CookieItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name").trim()
                if (name.isEmpty()) continue
                val exp = if (o.has("expires") && !o.isNull("expires")) o.optDouble("expires", -1.0)
                else o.optDouble("expirationDate", -1.0)
                add(
                    CookieItem(
                        name = name,
                        value = o.optString("value", ""),
                        domain = o.optString("domain", "muse.ai").ifBlank { "muse.ai" },
                        path = o.optString("path", "/").ifBlank { "/" },
                        expires = exp,
                        httpOnly = o.optBoolean("httpOnly", false),
                        secure = o.optBoolean("secure", false),
                        sameSite = o.optString("sameSite", "").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    private fun parseQuota(o: JSONObject): QuotaInfo = QuotaInfo(
        ok = o.optBoolean("ok", true),
        plan = o.optString("plan", ""),
        text = o.optString("text", ""),
        percent = if (o.has("percent") && !o.isNull("percent")) o.optInt("percent") else null,
        detail = o.optString("detail", ""),
        extra = o.optString("extra", ""),
        status = o.optString("status", ""),
        source = o.optString("source", ""),
        ts = o.optLong("ts", 0L)
    )
}
