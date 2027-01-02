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

    private val GOOGLE_DOMAIN_HINTS = setOf(
        "google.com", "gemini.google.com", "antigravity.google.com", "antigravity.google"
    )

    private val NON_GOOGLE_MAIL_HINTS = setOf(
        "live.com", "outlook.com", "outlook.live.com", "outlook.office.com",
        "icloud.com", "163.com", "126.com", "qq.com", "proton.me", "protonmail.com", "yahoo.com"
    )

    private val MAIL_HOME_RULES = listOf(
        "mail.google.com" to "https://mail.google.com/",
        "outlook.live.com" to "https://outlook.live.com/mail/",
        "outlook.office.com" to "https://outlook.office.com/mail/",
        "outlook.com" to "https://outlook.live.com/mail/",
        "live.com" to "https://outlook.live.com/mail/",
        "mail.163.com" to "https://mail.163.com/",
        "163.com" to "https://mail.163.com/",
        "mail.126.com" to "https://mail.126.com/",
        "126.com" to "https://mail.126.com/",
        "mail.qq.com" to "https://mail.qq.com/",
        "qq.com" to "https://mail.qq.com/",
        "icloud.com" to "https://www.icloud.com/mail/",
        "mail.proton.me" to "https://mail.proton.me/",
        "proton.me" to "https://mail.proton.me/",
        "protonmail.com" to "https://mail.proton.me/",
        "mail.yahoo.com" to "https://mail.yahoo.com/",
        "yahoo.com" to "https://mail.yahoo.com/",
        "google.com" to "https://mail.google.com/"
    )

    fun normalizeSite(raw: String?): String = when (raw.orEmpty().trim().lowercase(Locale.US)) {
        "muse", "muse.ai" -> "muse"
        "google", "gemini", "gemini.google.com", "antigravity", "agy", "antigravity.google", "antigravity.google.com" -> "google"
        "mail", "email", "generic", "other" -> "mail"
        else -> ""
    }

    fun normalizeGoogleApps(raw: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (item in raw) {
            val k = when (item.trim().lowercase(Locale.US)) {
                "gemini", "gemini.google.com" -> "gemini"
                "antigravity", "agy", "antigravity.google", "antigravity.google.com" -> "antigravity"
                else -> continue
            }
            if (!out.contains(k)) out.add(k)
        }
        return out
    }

    fun readCookieDomains(account: Account): List<String> {
        if (account.type != "cookie") return emptyList()
        val file = AppPaths.runtimeCookieFile(account.email).takeIf { it.exists() && it.length() > 2L }
            ?: AppPaths.resolveSourceCookieFile(account)
            ?: return emptyList()
        return loadCookies(file, filterExpired = false)
            .map { it.domain.trim().trimStart('.').lowercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun effectiveSite(account: Account, cachedDomains: List<String>? = null): String {
        if (account.type == "blank") return "blank"
        val explicit = normalizeSite(account.site)
        if (explicit.isNotEmpty()) return explicit
        if (account.type == "link" || account.type == "oauth") return "mail"
        if (account.type == "cookie") {
            val domains = cachedDomains ?: readCookieDomains(account)
            if (domains.isNotEmpty()) {
                if (domains.any { it == "muse.ai" || it.endsWith(".muse.ai") }) return "muse"
                if (domains.any { d -> GOOGLE_DOMAIN_HINTS.any { h -> d == h || d.endsWith(".$h") } }) return "google"
                if (domains.any { d -> NON_GOOGLE_MAIL_HINTS.any { h -> d == h || d.endsWith(".$h") } }) return "mail"
                return "mail"
            }
        }
        return "muse"
    }

    fun inferGoogleApps(account: Account, cachedDomains: List<String>? = null): List<String> {
        if (account.hasExplicitApps || account.googleApps.isNotEmpty()) {
            return normalizeGoogleApps(account.googleApps)
        }
        val found = mutableListOf<String>()
        fun add(k: String) { if (!found.contains(k)) found.add(k) }
        val rawSite = account.site.trim().lowercase(Locale.US)
        if (rawSite == "gemini" || rawSite == "gemini.google.com") add("gemini")
        if (rawSite in setOf("antigravity", "agy", "antigravity.google", "antigravity.google.com")) add("antigravity")
        val homeLow = account.homeUrl.trim().lowercase(Locale.US)
        if (homeLow.contains("gemini.google.com")) add("gemini")
        if (homeLow.contains("antigravity.google")) add("antigravity")
        val domains = cachedDomains ?: readCookieDomains(account)
        if (domains.any { it == "gemini.google.com" || it.endsWith(".gemini.google.com") }) add("gemini")
        if (domains.any { it == "antigravity.google.com" || it == "antigravity.google" || it.endsWith(".antigravity.google") }) add("antigravity")
        return found
    }

    fun resolveHomeUrl(account: Account, site: String = effectiveSite(account), cachedDomains: List<String>? = null): String {
        val custom = account.homeUrl.trim()
        if (custom.isNotEmpty()) return if (custom.contains("://")) custom else "https://$custom"
        val rawSite = account.site.trim().lowercase(Locale.US)
        if (rawSite in setOf("antigravity", "agy", "antigravity.google", "antigravity.google.com")) return "https://antigravity.google.com/"
        if (rawSite in setOf("gemini", "gemini.google.com")) return "https://gemini.google.com/app"
        if (site == "blank") return ""
        if (site == "muse") return "https://muse.ai/"
        if (site == "google") {
            val domains = cachedDomains ?: readCookieDomains(account)
            if (domains.any { it == "antigravity.google.com" || it == "antigravity.google" || it.endsWith(".antigravity.google") }) {
                return "https://antigravity.google.com/"
            }
            if (domains.any { it == "gemini.google.com" || it.endsWith(".gemini.google.com") }) {
                return "https://gemini.google.com/app"
            }
            return "https://gemini.google.com/app"
        }
        if (account.type == "link") return account.secret.trim()
        val domains = cachedDomains ?: readCookieDomains(account)
        for ((matchDom, targetUrl) in MAIL_HOME_RULES) {
            if (domains.any { it == matchDom || it.endsWith(".$matchDom") }) return targetUrl
        }
        return ""
    }

    fun mailBadgeLabel(resolvedHomeUrl: String): String {
        val low = resolvedHomeUrl.lowercase(Locale.US)
        return when {
            low.contains("163.com") -> "163"
            low.contains("126.com") -> "126"
            low.contains("outlook.") || low.contains("live.com") -> "Outlook"
            low.contains("mail.google.com") -> "Gmail"
            low.contains("qq.com") -> "QQ"
            low.contains("icloud.com") -> "iCloud"
            else -> "Mail"
        }
    }

    fun resetRuntimeCookiePreservingDeviceIds(account: Account): Int {
        val isMuse = effectiveSite(account) == "muse"
        val rtFile = AppPaths.runtimeCookieFile(account.email)
        val savedDeviceCookies = if (isMuse) {
            loadCookies(rtFile).filter { RESET_PRESERVED_DEVICE_COOKIES.contains(it.name) }
        } else {
            emptyList()
        }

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
        AppPaths.log("${account.email}: reset runtime cookie (muse=$isMuse, total=${merged.size})")
        return merged.size
    }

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
                    val hasExplicitApps = o.has("apps") && !o.isNull("apps")
                    val appsArr = o.optJSONArray("apps")
                    val googleApps = buildList {
                        if (appsArr != null) {
                            for (j in 0 until appsArr.length()) {
                                val app = appsArr.optString(j).trim().lowercase(Locale.US)
                                if (app.isNotEmpty() && !contains(app)) add(app)
                            }
                        }
                    }
                    add(
                        Account(
                            email = email,
                            type = o.optString("type", "cookie").ifBlank { "cookie" },
                            secret = o.optString("secret", ""),
                            profileId = o.optString("profileId", ""),
                            lastUsed = o.optLong("lastUsed", 0L),
                            updatedAt = o.optLong("updatedAt", 0L),
                            name = o.optString("name", "").takeIf { it.isNotBlank() },
                            createdBy = o.optString("createdBy", "").takeIf { it.isNotBlank() },
                            site = o.optString("site", ""),
                            homeUrl = o.optString("homeUrl", ""),
                            proxy = o.optString("proxy", "").trim(),
                            googleApps = googleApps,
                            hasExplicitApps = hasExplicitApps,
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
                if (a.updatedAt > 0L) put("updatedAt", a.updatedAt)
                if (!a.name.isNullOrBlank()) put("name", a.name)
                if (!a.createdBy.isNullOrBlank()) put("createdBy", a.createdBy)
                if (a.site.isNotBlank()) put("site", a.site)
                if (a.homeUrl.isNotBlank()) put("homeUrl", a.homeUrl)
                if (a.proxy.isNotBlank()) put("proxy", a.proxy.trim())
                if (a.googleApps.isNotEmpty() || a.hasExplicitApps) {
                    put("apps", JSONArray().apply { a.googleApps.forEach { put(it) } })
                }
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
            val dArr = o.optJSONArray("CookieDomains")
            val domains = buildList {
                if (dArr != null) {
                    for (i in 0 until dArr.length()) {
                        val d = dArr.optString(i).trim()
                        if (d.isNotEmpty() && !contains(d)) add(d)
                    }
                }
            }.ifEmpty { listOf("muse.ai", "meta.com") }
            AppConfig(
                keepAlive = o.optInt("KeepAlive", 2).coerceIn(1, 10),
                cookieDomains = domains
            )
        }.getOrDefault(AppConfig(keepAlive = 2))
    }

    fun saveConfig(config: AppConfig) {
        val o = JSONObject().apply {
            put("KeepAlive", config.keepAlive.coerceIn(1, 10))
            put("CookieDomains", JSONArray().apply {
                config.cookieDomains.ifEmpty { listOf("muse.ai", "meta.com") }.forEach { put(it) }
            })
        }
        AppPaths.configFile.writeText(o.toString(2), Charsets.UTF_8)
    }

    fun loadDeletedMap(): MutableMap<String, Long> {
        val file = AppPaths.syncMetaFile
        if (!file.exists()) return mutableMapOf()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val del = root.optJSONObject("deleted") ?: return@runCatching mutableMapOf()
            val map = mutableMapOf<String, Long>()
            val keys = del.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = del.optLong(k, 0L)
                if (v > 0L) map[k] = v
            }
            map
        }.getOrDefault(mutableMapOf())
    }

    fun saveDeletedMap(deleted: Map<String, Long>, lastSyncAt: Long? = null) {
        val prev = runCatching {
            if (AppPaths.syncMetaFile.exists()) JSONObject(AppPaths.syncMetaFile.readText(Charsets.UTF_8))
            else JSONObject()
        }.getOrDefault(JSONObject())
        val delObj = JSONObject()
        deleted.forEach { (k, v) -> if (v > 0L) delObj.put(k, v) }
        prev.put("deleted", delObj)
        if (lastSyncAt != null && lastSyncAt > 0L) prev.put("lastSyncAt", lastSyncAt)
        AppPaths.syncMetaFile.writeText(prev.toString(2), Charsets.UTF_8)
    }

    fun recordDeleted(email: String, ts: Long = System.currentTimeMillis() / 1000L) {
        if (email.isBlank()) return
        val map = loadDeletedMap()
        map[email] = ts
        saveDeletedMap(map)
    }

    fun clearDeleted(email: String) {
        if (email.isBlank()) return
        val map = loadDeletedMap()
        if (map.remove(email) != null) saveDeletedMap(map)
    }

    fun loadOrderUpdatedAt(): Long {
        val file = AppPaths.syncMetaFile
        if (!file.exists()) return 0L
        return runCatching {
            JSONObject(file.readText(Charsets.UTF_8)).optLong("orderUpdatedAt", 0L)
        }.getOrDefault(0L)
    }

    fun saveOrderUpdatedAt(ts: Long? = null) {
        val prev = runCatching {
            if (AppPaths.syncMetaFile.exists()) JSONObject(AppPaths.syncMetaFile.readText(Charsets.UTF_8))
            else JSONObject()
        }.getOrDefault(JSONObject())
        val prevTs = prev.optLong("orderUpdatedAt", 0L)
        val nextTs = ts ?: maxOf(System.currentTimeMillis() / 1000L, prevTs + 1L)
        prev.put("orderUpdatedAt", nextTs)
        AppPaths.syncMetaFile.writeText(prev.toString(2), Charsets.UTF_8)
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
            val defHost = defaultDomain.trim().trimStart('.').lowercase(Locale.US)
            val match = byKey[exactKey]
                ?: byName[name]?.firstOrNull { cand ->
                    val cd = cand.domain.trim()
                    val candHost = cd.trimStart('.').lowercase(Locale.US)
                    // 仅匹配完全同域，或当前子域命中已有的前导点父域 domain cookie；
                    // 避免把 accounts.google.com / gemini.google.com 的同名 host-only cookie 互相覆盖或重复克隆。
                    candHost == defHost || (cd.startsWith(".") && defHost.endsWith(".$candHost"))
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
            } else if (!byName.containsKey(name) || defaultDomain.startsWith(".")) {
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
                byName.getOrPut(name) { mutableListOf() }.add(created)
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
