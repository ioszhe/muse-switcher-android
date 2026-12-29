package ai.muse.switcher.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Muse 订阅额度查询：通过 Next.js Server Action 读取额度（仅发送 muse.ai 域名 Cookie），缓存到 data/quotas.json。
 */
object QuotaService {
    private const val BASE_URL = "https://muse.ai"
    private const val DEFAULT_ACTION_ID = "40c985ea28ddf1a46e03882544f090568fddef8571"

    private val scriptSrcRegex = Regex("<script[^>]+src=\"([^\"]+\\.js)\"", RegexOption.IGNORE_CASE)
    private val actionRefRegex = Regex("createServerReference\\(\"([0-9a-f]{32,64})\"[^)]*?\"fetchSubscriptionAction\"")
    private val actionIdFormatRegex = Regex("^[0-9a-f]{32,64}$")
    private val rscPrefixRegex = Regex("^\\d+:")

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    fun loadCached(): MutableMap<String, QuotaInfo> {
        val file = AppPaths.quotasFile
        if (!file.exists()) return mutableMapOf()
        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val map = mutableMapOf<String, QuotaInfo>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val o = root.optJSONObject(key) ?: continue
                map[key] = QuotaInfo(
                    ok = o.optBoolean("ok", false),
                    plan = o.optString("plan", ""),
                    text = o.optString("text", ""),
                    percent = if (o.has("percent") && !o.isNull("percent")) o.optInt("percent") else null,
                    detail = o.optString("detail", ""),
                    extra = o.optString("extra", ""),
                    status = o.optString("status", ""),
                    source = o.optString("source", ""),
                    ts = o.optLong("ts", 0L),
                    error = o.optString("error", "").takeIf { it.isNotBlank() }
                )
            }
            map
        }.getOrDefault(mutableMapOf())
    }

    fun saveCached(quotas: Map<String, QuotaInfo>) {
        val root = JSONObject()
        for ((email, q) in quotas) {
            val o = JSONObject().apply {
                put("ok", q.ok)
                put("plan", q.plan)
                put("text", q.text)
                if (q.percent != null) put("percent", q.percent) else put("percent", JSONObject.NULL)
                put("detail", q.detail)
                put("extra", q.extra)
                put("status", q.status)
                if (q.source.isNotBlank()) put("source", q.source)
                put("ts", q.ts)
                if (!q.error.isNullOrBlank()) put("error", q.error)
            }
            root.put(email, o)
        }
        AppPaths.quotasFile.writeText(root.toString(2), Charsets.UTF_8)
    }

    private fun loadActionId(): String {
        return runCatching {
            val f = AppPaths.actionCacheFile
            if (f.exists()) {
                val v = f.readText(Charsets.UTF_8).trim()
                if (actionIdFormatRegex.matches(v)) return v
            }
            DEFAULT_ACTION_ID
        }.getOrDefault(DEFAULT_ACTION_ID)
    }

    private fun saveActionId(aid: String) {
        runCatching { AppPaths.actionCacheFile.writeText(aid, Charsets.UTF_8) }
    }

    private fun buildRequest(
        method: String,
        url: String,
        cookie: String,
        accept: String,
        body: String? = null,
        nextAction: String? = null
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Origin", BASE_URL)
            .header("Referer", "$BASE_URL/")
            .header("Accept", accept)
            .header("Sec-Fetch-Site", "same-origin")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Dest", "empty")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36"
            )
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        if (!nextAction.isNullOrBlank()) builder.header("Next-Action", nextAction)
        if (method == "POST") {
            builder.post((body ?: "").toRequestBody("text/plain; charset=utf-8".toMediaType()))
        } else {
            builder.get()
        }
        return builder.build()
    }

    private fun send(req: Request): Pair<Int, String> {
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                Pair(resp.code, resp.body?.string().orEmpty())
            }
        }.getOrElse { ex ->
            Pair(-1, ex.message ?: "network error")
        }
    }

    private fun discoverActionId(cookie: String): String? {
        val (st, html) = send(buildRequest("GET", "$BASE_URL/", cookie, "text/html"))
        if (st != 200) return null
        val scripts = scriptSrcRegex.findAll(html)
            .map { it.groupValues[1] }
            .distinct()
            .take(120)
            .toList()
        for (sp in scripts) {
            val url = if (sp.startsWith("/")) "$BASE_URL$sp" else sp
            val (jsStatus, js) = send(buildRequest("GET", url, cookie, "*/*"))
            if (jsStatus != 200) continue
            val m = actionRefRegex.find(js)
            if (m != null) {
                val aid = m.groupValues[1]
                saveActionId(aid)
                return aid
            }
        }
        return null
    }

    private fun extractSubscription(body: String): QuotaInfo? {
        for (rawLine in body.split('\n')) {
            var s = rawLine.trim()
            val prefix = rscPrefixRegex.find(s)
            if (prefix != null) s = s.substring(prefix.value.length)
            if (!s.startsWith("{")) continue

            val parsed = runCatching {
                val obj = JSONObject(s)
                val sub = obj.optJSONObject("subscription") ?: return@runCatching null
                val usage = sub.optJSONObject("usage") ?: return@runCatching null
                formatResult(sub, usage)
            }.getOrNull()

            if (parsed != null) return parsed
        }
        return null
    }

    private fun formatResult(sub: JSONObject, usage: JSONObject): QuotaInfo {
        val state = usage.optString("state", "")
        val status = usage.optString("quotaStatus", "")
        val tierName = sub.optJSONObject("tier")?.optString("name", "") ?: ""
        val plan = sub.optString("usageRowLabel", "").ifBlank { tierName.ifBlank { "订阅额度" } }

        val text: String
        var percent: Int? = null
        when {
            state == "UNLIMITED" -> {
                text = "无限额度"
            }
            usage.has("percentUsed") && !usage.isNull("percentUsed") -> {
                val pct = usage.optDouble("percentUsed", 0.0).roundToInt().coerceIn(0, 100)
                val label = sub.optString("usageRowValueLabel", "")
                text = label.ifBlank { "$pct% used" }
                percent = (100 - pct).coerceAtLeast(0)
            }
            status == "DEPLETED" -> {
                val label = sub.optString("usageRowValueLabel", "")
                text = label.ifBlank { "已用尽" }
                percent = 0
            }
            else -> {
                val label = sub.optString("usageRowValueLabel", "")
                text = label.ifBlank { "额度充足" }
            }
        }

        return QuotaInfo(
            ok = true,
            plan = plan,
            text = text,
            percent = percent,
            detail = sub.optString("statusSubtitle", ""),
            extra = sub.optString("topupRowValueLabel", ""),
            status = status.ifBlank { state },
            ts = System.currentTimeMillis() / 1000L
        )
    }

    suspend fun fetchQuota(cookieFile: File?): QuotaInfo = withContext(Dispatchers.IO) {
        if (cookieFile == null || !cookieFile.exists()) {
            return@withContext QuotaInfo(ok = false, error = "无 cookie 文件")
        }
        val cookies = StoreService.loadCookies(cookieFile)
        if (cookies.isEmpty()) {
            return@withContext QuotaInfo(ok = false, error = "无有效 cookie")
        }
        val museCookies = cookies.filter {
            it.domain.isBlank() || it.domain.contains("muse.ai", ignoreCase = true)
        }
        if (museCookies.isEmpty()) {
            return@withContext QuotaInfo(ok = false, error = "无有效 muse.ai cookie")
        }

        val cookieHeader = museCookies.joinToString("; ") { "${it.name}=${it.value}" }
        var aid = loadActionId()
        var lastStatus = -1

        for (attempt in 0 until 3) {
            val req = buildRequest(
                method = "POST",
                url = "$BASE_URL/",
                cookie = cookieHeader,
                accept = "text/x-component",
                body = "[{\"includeAgreement\":true}]",
                nextAction = aid
            )
            val (st, body) = send(req)
            lastStatus = st
            if (st == 200) {
                return@withContext extractSubscription(body)
                    ?: QuotaInfo(ok = false, error = "额度响应解析失败")
            }
            if (st == 401 || st == 403) {
                return@withContext QuotaInfo(ok = false, error = "登录态已失效")
            }
            if (st == 409 && attempt == 0) {
                val fresh = discoverActionId(cookieHeader)
                aid = if (!fresh.isNullOrBlank() && fresh != aid) fresh else DEFAULT_ACTION_ID
                continue
            }
            delay(400)
        }
        QuotaInfo(ok = false, error = "额度请求失败 (HTTP $lastStatus)")
    }

    suspend fun refreshAll(accounts: List<Account>): Triple<Map<String, QuotaInfo>, Int, Int> = coroutineScope {
        val cached = loadCached()
        val targets = accounts
            .filter { it.type == "cookie" && StoreService.effectiveSite(it) == "muse" }
            .map { it.email to AppPaths.ensureRuntimeCookie(it) }

        val semaphore = Semaphore(4)
        val results = targets.map { (email, file) ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    email to fetchQuota(file)
                }
            }
        }.awaitAll()

        var updated = 0
        var failed = 0
        for ((email, res) in results) {
            if (res.ok) {
                cached[email] = res
                updated++
            } else {
                failed++
            }
        }
        saveCached(cached)
        Triple(cached, updated, failed)
    }
}
