package ai.muse.switcher.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

object StoreService {
    val DEVICE_CREDENTIAL_NAMES = setOf(
        "__Host-hatch_one_tap",
        "hatch_native_auth_device",
        "hatch_gw",
        "datr"
    )

    val RESET_PRESERVED_DEVICE_COOKIES = setOf(
        "datr",
        "hatch_native_auth_device",
        "__Host-hatch_one_tap",
        "ig_did"
    )

    fun loadAccounts(): List<Account> {
        val file = AppPaths.accountsFile
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val email = o.optString("email").trim()
                    if (email.isEmpty()) continue
                    add(
                        Account(
                            email = email,
                            type = o.optString("type", "cookie").ifBlank { "cookie" },
                            secret = o.optString("secret", ""),
                            profileId = o.optString("profileId", ""),
                            lastUsed = o.optLong("lastUsed", 0L),
                            name = o.optString("name", "").takeIf { it.isNotBlank() },
                            password = o.optString("password", "").takeIf { it.isNotBlank() },
                            clientId = o.optString("client_id", "").takeIf { it.isNotBlank() },
                            refreshToken = o.optString("refresh_token", "").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveAccounts(accounts: List<Account>) {
        val arr = JSONArray()
        for (a in accounts) {
            val o = JSONObject().apply {
                put("email", a.email)
                put("type", a.type)
                put("secret", a.secret)
                put("profileId", a.profileId)
                put("lastUsed", a.lastUsed)
                if (!a.name.isNullOrBlank()) put("name", a.name)
                if (!a.password.isNullOrBlank()) put("password", a.password)
                if (!a.clientId.isNullOrBlank()) put("client_id", a.clientId)
                if (!a.refreshToken.isNullOrBlank()) put("refresh_token", a.refreshToken)
            }
            arr.put(o)
        }
        AppPaths.accountsFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    fun loadConfig(): AppConfig {
        val file = AppPaths.configFile
        if (!file.exists()) return AppConfig(keepAlive = 2)
        return runCatching {
            val o = JSONObject(file.readText(Charsets.UTF_8))
            AppConfig(keepAlive = o.optInt("KeepAlive", 2).coerceIn(1, 10))
        }.getOrDefault(AppConfig(keepAlive = 2))
    }

    fun saveConfig(config: AppConfig) {
        val o = JSONObject().apply {
            put("KeepAlive", config.keepAlive.coerceIn(1, 10))
        }
        AppPaths.configFile.writeText(o.toString(2), Charsets.UTF_8)
    }

    fun parseAccountLine(rawLine: String): Account? {
        val line = rawLine.trim().trim('"')
        if (line.isBlank() || line.startsWith("#")) return null
        val parts = line.split("----").map { it.trim() }
        if (parts.size < 2) return null
        val email = parts[0]
        if (!email.contains("@")) return null

        return when (parts.size) {
            2 -> Account(email = email, type = "link", secret = parts[1].trim('"'))
            4 -> Account(
                email = email,
                type = "oauth",
                password = parts[1],
                clientId = parts[2],
                refreshToken = parts[3],
                secret = ""
            )
            else -> null
        }
    }

    fun parseCookiesJson(rawText: String, filterExpired: Boolean = true): List<CookieItem> {
        val start = rawText.indexOf('[')
        val end = rawText.lastIndexOf(']')
        if (start < 0 || end <= start) return emptyList()
        return runCatching {
            val arr = JSONArray(rawText.substring(start, end + 1))
            val nowSec = System.currentTimeMillis() / 1000.0
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isEmpty()) continue
                    val exp = if (o.has("expires") && !o.isNull("expires")) {
                        o.optDouble("expires", -1.0)
                    } else if (o.has("expirationDate") && !o.isNull("expirationDate")) {
                        o.optDouble("expirationDate", -1.0)
                    } else {
                        -1.0
                    }
                    if (filterExpired && exp > 0 && exp <= nowSec) continue
                    val domain = o.optString("domain", "muse.ai").trim().ifBlank { "muse.ai" }
                    val path = o.optString("path", "/").trim().ifBlank { "/" }
                    val sameSite = o.optString("sameSite", "").takeIf { it.isNotBlank() && it != "null" }
                    add(
                        CookieItem(
                            name = name,
                            value = o.optString("value", ""),
                            domain = domain,
                            path = path,
                            expires = exp,
                            httpOnly = o.optBoolean("httpOnly", false),
                            secure = o.optBoolean("secure", false),
                            sameSite = sameSite
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun loadCookies(file: File?, filterExpired: Boolean = true): List<CookieItem> {
        if (file == null || !file.exists()) return emptyList()
        return runCatching {
            parseCookiesJson(file.readText(Charsets.UTF_8), filterExpired)
        }.getOrDefault(emptyList())
    }

    fun serializeCookies(cookies: List<CookieItem>): String {
        val sorted = cookies.sortedWith(
            compareBy({ it.domain.lowercase(Locale.US) }, { it.name.lowercase(Locale.US) })
        )
        val arr = JSONArray()
        for (c in sorted) {
            val o = JSONObject().apply {
                put("name", c.name)
                put("value", c.value)
                put("domain", c.domain)
                put("path", c.path)
                put("expires", c.expires)
                put("httpOnly", c.httpOnly)
                put("secure", c.secure)
                if (!c.sameSite.isNullOrBlank()) put("sameSite", c.sameSite)
            }
            arr.put(o)
        }
        return arr.toString(2)
    }

    fun saveCookies(file: File, cookies: List<CookieItem>) {
        file.parentFile?.mkdirs()
        file.writeText(serializeCookies(cookies), Charsets.UTF_8)
    }

    fun normalizedDomainKey(domain: String, name: String): String {
        return "${domain.trim().trimStart('.').lowercase(Locale.US)}|$name"
    }

    fun deviceExpiry(file: File?): Pair<Long, String>? {
        val nowSec = System.currentTimeMillis() / 1000.0
        val hit = loadCookies(file)
            .filter { DEVICE_CREDENTIAL_NAMES.contains(it.name) && it.expires > nowSec }
            .minByOrNull { it.expires }
            ?: return null
        return Pair(hit.expires.toLong(), hit.name)
    }

    fun earliestExpiry(file: File?): Long? {
        val nowSec = System.currentTimeMillis() / 1000.0
        val min = loadCookies(file)
            .filter { it.expires > nowSec }
            .minOfOrNull { it.expires }
            ?: return null
        return min.toLong()
    }

    /**
     * 清空重登时重建 runtime_cookies：以原始导入快照为准，若源文件缺失某些设备 ID cookie 则保留原有值。
     * 不会改动 data/webdata/<账号>/localStorage.json（保留 hatch:debug:device-id）。
     */
    fun resetRuntimeCookiePreservingDeviceIds(account: Account): Int {
        val rtFile = AppPaths.runtimeCookieFile(account.email)
        val savedDeviceCookies = loadCookies(rtFile)
            .filter { RESET_PRESERVED_DEVICE_COOKIES.contains(it.name) }

        runCatching { if (rtFile.exists()) rtFile.delete() }

        val srcFile = AppPaths.resolveSourceCookieFile(account)
        val merged = if (srcFile != null) loadCookies(srcFile).toMutableList() else mutableListOf()
        val keys = merged.map { normalizedDomainKey(it.domain, it.name) }.toMutableSet()

        for (dc in savedDeviceCookies) {
            val k = normalizedDomainKey(dc.domain, dc.name)
            if (keys.add(k)) {
                merged.add(dc)
            }
        }

        if (merged.isNotEmpty()) {
            saveCookies(rtFile, merged)
        }
        AppPaths.log("${account.email}: reset runtime cookie (preserved device IDs, total=${merged.size})")
        return merged.size
    }

    /**
     * 将 CookieManager.getCookie(url) 读到的 name=value 合并回运行时 Cookie 文件，
     * 保留原有的 HttpOnly/Expires/SameSite/Domain 属性。
     */
    fun mergeWebViewCookiesIntoRuntime(email: String, defaultDomain: String, cookieHeader: String?) {
        if (cookieHeader.isNullOrBlank()) return
        val rtFile = AppPaths.runtimeCookieFile(email)
        val existing = loadCookies(rtFile, filterExpired = false).toMutableList()
        val byKey = existing.associateBy { normalizedDomainKey(it.domain, it.name) }.toMutableMap()
        val byName = mutableMapOf<String, MutableList<CookieItem>>()
        for (item in existing) {
            byName.getOrPut(item.name) { mutableListOf() }.add(item)
        }

        var changed = false
        for (pair in cookieHeader.split(";")) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val name = pair.substring(0, idx).trim()
            val value = pair.substring(idx + 1).trim()
            if (name.isEmpty()) continue

            val exactKey = normalizedDomainKey(defaultDomain, name)
            val match = byKey[exactKey]
                ?: byName[name]?.firstOrNull {
                    it.domain.contains(defaultDomain.trimStart('.'), ignoreCase = true) ||
                        defaultDomain.contains(it.domain.trimStart('.'), ignoreCase = true)
                }

            if (match != null) {
                if (match.value != value) {
                    val pos = existing.indexOf(match)
                    if (pos >= 0) {
                        val updated = match.copy(value = value)
                        existing[pos] = updated
                        byKey[normalizedDomainKey(updated.domain, updated.name)] = updated
                        changed = true
                    }
                }
            } else {
                val created = CookieItem(
                    name = name,
                    value = value,
                    domain = defaultDomain,
                    path = "/",
                    expires = -1.0,
                    httpOnly = false,
                    secure = true,
                    sameSite = "Lax"
                )
                existing.add(created)
                byKey[exactKey] = created
                changed = true
            }
        }

        if (changed) {
            saveCookies(rtFile, existing)
            AppPaths.log("$email: auto-persist cookies=${existing.size}")
        }
    }

    fun readLocalStorageJson(email: String): String? {
        val file = AppPaths.localStorageFile(email)
        if (!file.exists()) return null
        return runCatching {
            file.readText(Charsets.UTF_8).takeIf { it.isNotBlank() && it != "{}" }
        }.getOrNull()
    }

    fun saveLocalStorageJson(email: String, json: String) {
        if (json.isBlank() || json == "{}") return
        runCatching {
            AppPaths.localStorageFile(email).writeText(json, Charsets.UTF_8)
        }
    }

    fun getSavedDeviceId(email: String): String? {
        val raw = readLocalStorageJson(email) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            o.optString("hatch:debug:device-id").takeIf { it.isNotBlank() }
        }.getOrNull()
    }
}
