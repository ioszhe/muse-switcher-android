package ai.muse.switcher.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import ai.muse.switcher.data.AppPaths
import ai.muse.switcher.data.CookieItem
import ai.muse.switcher.data.StoreService
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class PopupSession(
    val id: String = UUID.randomUUID().toString(),
    val webView: WebView,
    val accountLabel: String,
    initialUrl: String = ""
) {
    var currentUrl by mutableStateOf(initialUrl)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    var progress by mutableIntStateOf(0)

    fun syncNavState() {
        currentUrl = webView.url?.takeIf { it.isNotBlank() } ?: currentUrl
        canGoBack = webView.canGoBack()
        canGoForward = webView.canGoForward()
    }

    fun navigate(input: String) {
        val normalized = normalizeUrl(input) ?: return
        currentUrl = normalized
        webView.loadUrl(normalized)
    }

    fun goBack() {
        if (webView.canGoBack()) webView.goBack()
    }

    fun goForward() {
        if (webView.canGoForward()) webView.goForward()
    }

    fun reload() {
        webView.reload()
    }

    fun dispose() {
        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
    }
}

fun normalizeUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    val uri = Uri.parse(withScheme)
    val scheme = uri.scheme?.lowercase(Locale.US)
    if (scheme != "http" && scheme != "https") return null
    return withScheme
}

/**
 * 单账号隔离 WebView 会话：
 * - 优先使用 androidx.webkit Multi-Profile API（独立 CookieManager 与 WebStorage）
 * - 若系统 WebView 过旧不支持 MULTI_PROFILE，则自动降级为单会话切换模式（共享 CookieManager，切换时清空重注）
 */
class IsolatedSession(
    private val context: Context,
    val email: String,
    val accountLabel: String,
    val cookieFile: File? = null,
    val isBlank: Boolean = false,
    val multiProfileSupported: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE),
    private val onLoginChecked: (Boolean) -> Unit = {},
    private val onStatus: (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val onOpenPopup: (PopupSession) -> Unit = {},
    private val onClosePopup: (PopupSession) -> Unit = {}
) {
    companion object {
        const val MUSE_URL = "https://muse.ai/"
        private const val BLANK_URL = "about:blank"
        private val COOKIE_URLS = listOf(
            "https://muse.ai/" to ".muse.ai",
            "https://meta.com/" to ".meta.com",
            "https://accountscenter.meta.com/" to ".meta.com"
        )
        private val MUSE_ALLOWED_ORIGINS = setOf("https://muse.ai", "https://*.muse.ai")

        fun isMultiProfileSupported(): Boolean =
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        fun markPendingClear(email: String) {
            runCatching {
                AppPaths.pendingClearMarker(email).writeText("1")
            }
        }
    }

    val sessionId: String = UUID.randomUUID().toString()
    val profileKey: String = if (isBlank) {
        "blank_${sessionId.take(12)}"
    } else {
        AppPaths.profileName(email)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var loginCheckAttempt = 0
    private var disposed = false
    private var started = false
    private val popups = mutableListOf<PopupSession>()
    private var pendingPopupClose: Runnable? = null

    private var profile: Profile? = null
    private val cookieManager: CookieManager by lazy {
        if (multiProfileSupported) {
            val store = ProfileStore.getInstance()
            val p = store.getOrCreateProfile(profileKey)
            profile = p
            p.cookieManager
        } else {
            CookieManager.getInstance()
        }
    }

    var currentUrl by mutableStateOf("")
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(0)
        private set

    val webView: WebView = createConfiguredWebView(isPopup = false)

    private val loginCheckRunnable = Runnable { performLoginCheck() }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(isPopup: Boolean): WebView {
        val wv = WebView(context)
        if (multiProfileSupported) {
            runCatching {
                WebViewCompat.setProfile(wv, profileKey)
            }.onFailure { ex ->
                AppPaths.log("$email: setProfile failed: ${ex.message}")
            }
        }

        val cm = cookieManager
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            // 保持标准 Mobile/Desktop 兼容 UA（去掉 wv 标识避免部分 OAuth 登录页拦截）
            val baseUa = userAgentString ?: ""
            userAgentString = baseUa.replace("; wv", "").replace("Version/4.0 ", "")
        }

        if (!isBlank) {
            installLocalStorageRestoreScript(wv)
        }

        if (!isPopup) {
            wv.webViewClient = MainWebViewClient()
            wv.webChromeClient = MainWebChromeClient()
        }

        return wv
    }

    private fun buildRestoreScript(): String? {
        if (isBlank) return null
        val savedLs = StoreService.readLocalStorageJson(email) ?: return null
        val escaped = JSONObject.quote(savedLs)
        return "try{if(location.hostname.indexOf('muse.ai')>=0){var d=JSON.parse($escaped);Object.keys(d).forEach(function(k){localStorage.setItem(k,d[k]);});}}catch(e){}"
    }

    private fun installLocalStorageRestoreScript(wv: WebView) {
        val script = buildRestoreScript() ?: return
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(wv, script, MUSE_ALLOWED_ORIGINS)
            }.onFailure { ex ->
                AppPaths.log("$email: addDocumentStartJavaScript failed: ${ex.message}")
            }
        }
    }

    fun startIfNeeded() {
        if (disposed || started) return
        started = true

        if (isBlank) {
            currentUrl = BLANK_URL
            webView.loadUrl(BLANK_URL)
            return
        }

        val marker = AppPaths.pendingClearMarker(email)
        val shouldClear = marker.exists() || !multiProfileSupported

        if (shouldClear) {
            // 仅清空 Cookie 与缓存，保留 WebStorage(localStorage) 以保护 hatch:debug:device-id
            cookieManager.removeAllCookies {
                cookieManager.flush()
                if (marker.exists()) {
                    runCatching { marker.delete() }
                    webView.clearCache(true)
                    AppPaths.log("$email: cleared cookies/cache (localStorage & device-id preserved)")
                }
                prepareCookiesAndLoad()
            }
        } else {
            prepareCookiesAndLoad()
        }
    }

    private fun prepareCookiesAndLoad() {
        if (disposed) return
        val existingMuseHeader = cookieManager.getCookie("https://muse.ai/").orEmpty()
        val existingMetaHeader = cookieManager.getCookie("https://meta.com/").orEmpty()
        val hasLogin = existingMuseHeader.contains("hatch_sess=") ||
            existingMuseHeader.contains("hatch_gw=") ||
            existingMuseHeader.contains("datr=")

        val fileCookies = StoreService.loadCookies(cookieFile)

        if (hasLogin) {
            val existingHasMetaFs = existingMetaHeader.split(";")
                .any { it.trim().startsWith("fs=") }
            val fileMeta = fileCookies.filter { it.domain.contains("meta.com", ignoreCase = true) }

            val toInject = if (!existingHasMetaFs && fileMeta.isNotEmpty()) {
                fileMeta
            } else {
                val existingMetaNames = existingMetaHeader.split(";")
                    .mapNotNull { it.substringBefore("=", "").trim().takeIf(String::isNotEmpty) }
                    .toSet()
                fileMeta.filterNot { existingMetaNames.contains(it.name) }
            }

            if (toInject.isNotEmpty()) {
                AppPaths.log("$email: supplement ${toInject.size} meta.com cookies")
                injectCookies(toInject) { loadMuse() }
            } else {
                AppPaths.log("$email: reuse persisted WebView profile")
                loadMuse()
            }
            return
        }

        if (fileCookies.isNotEmpty()) {
            injectCookies(fileCookies) { loadMuse() }
        } else {
            AppPaths.log("$email: no initial cookies to inject")
            loadMuse()
        }
    }

    private fun injectCookies(cookies: List<CookieItem>, onDone: () -> Unit) {
        val cm = cookieManager
        val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
        var count = 0
        for (c in cookies) {
            runCatching {
                val isHostPrefix = c.name.startsWith("__Host-")
                val host = c.domain.trim().trimStart('.').ifBlank { "muse.ai" }
                val path = if (isHostPrefix) "/" else c.path.ifBlank { "/" }
                val sameSite = when (c.sameSite?.trim()?.lowercase(Locale.US)) {
                    "strict" -> "Strict"
                    "none" -> "None"
                    "lax" -> "Lax"
                    else -> null
                }
                val secure = isHostPrefix || c.secure || sameSite == "None"

                val sb = StringBuilder()
                sb.append("${c.name}=${c.value}; Path=$path")
                if (!isHostPrefix) {
                    val domAttr = if (c.domain.startsWith(".")) c.domain else host
                    sb.append("; Domain=$domAttr")
                }
                if (secure) sb.append("; Secure")
                if (c.httpOnly) sb.append("; HttpOnly")
                if (sameSite != null) sb.append("; SameSite=$sameSite")
                if (c.expires > 0) {
                    val expDate = Date((c.expires * 1000.0).toLong())
                    sb.append("; Expires=${fmt.format(expDate)}")
                }

                val url = "https://$host/"
                cm.setCookie(url, sb.toString())
                count++
            }.onFailure { ex ->
                AppPaths.log("$email: cookie inject failed ${c.name}: ${ex.message}")
            }
        }
        cm.flush()
        AppPaths.log("$email: injected $count cookies")
        handler.post(onDone)
    }

    fun loadMuse() {
        navigate(MUSE_URL)
    }

    fun navigate(input: String): Boolean {
        if (disposed) return false
        val normalized = normalizeUrl(input) ?: run {
            onError("无效地址: $input")
            return false
        }
        currentUrl = normalized
        AppPaths.log("$email: navigate $normalized")
        webView.loadUrl(normalized)
        return true
    }

    fun reload() {
        if (disposed) return
        if (!webView.url.isNullOrBlank()) {
            webView.reload()
        } else if (currentUrl.isNotBlank()) {
            navigate(currentUrl)
        } else if (!isBlank) {
            loadMuse()
        }
    }

    fun goBack(): Boolean {
        if (!disposed && webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        if (!disposed && webView.canGoForward()) {
            webView.goForward()
        }
    }

    fun persistCookiesOnly() {
        if (disposed || isBlank) return
        runCatching {
            cookieManager.flush()
            for ((url, domain) in COOKIE_URLS) {
                val header = cookieManager.getCookie(url)
                StoreService.mergeWebViewCookiesIntoRuntime(email, domain, header)
            }
        }.onFailure { ex ->
            AppPaths.log("$email: persist cookies error: ${ex.message}")
        }
    }

    fun autoPersist() {
        if (disposed || isBlank) return
        persistCookiesOnly()

        val url = webView.url ?: return
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
        if (!host.contains("muse.ai", ignoreCase = true)) return

        webView.evaluateJavascript(
            "JSON.stringify(Object.fromEntries(Object.entries(localStorage)))"
        ) { raw ->
            if (disposed || raw.isNullOrBlank() || raw == "null") return@evaluateJavascript
            runCatching {
                val unwrapped = JSONObject("{\"v\":$raw}").getString("v")
                if (unwrapped.isNotBlank() && unwrapped != "{}") {
                    StoreService.saveLocalStorageJson(email, unwrapped)
                    AppPaths.log("$email: auto-persist localStorage ${unwrapped.length} chars")
                }
            }
        }
    }

    private fun scheduleLoginCheck() {
        handler.removeCallbacks(loginCheckRunnable)
        loginCheckAttempt = 0
        handler.postDelayed(loginCheckRunnable, 2500L)
    }

    private fun performLoginCheck() {
        if (disposed || isBlank) return
        loginCheckAttempt++
        webView.evaluateJavascript("!!document.querySelector('textarea')") { raw ->
            if (disposed) return@evaluateJavascript
            val ok = raw?.trim()?.equals("true", ignoreCase = true) == true
            if (ok || loginCheckAttempt >= 3) {
                AppPaths.log("$email: loginOk=$ok attempt=$loginCheckAttempt url=$currentUrl")
                if (ok) autoPersist()
                onLoginChecked(ok)
            } else {
                handler.postDelayed(loginCheckRunnable, 3000L)
            }
        }
    }

    fun closePopup(popup: PopupSession) {
        popups.remove(popup)
        popup.dispose()
        onClosePopup(popup)
        persistCookiesOnly()
    }

    private fun handleCreateWindow(resultMsg: Message?): Boolean {
        if (disposed || resultMsg == null) return false
        val popupWebView = createConfiguredWebView(isPopup = true)
        val popup = PopupSession(
            webView = popupWebView,
            accountLabel = accountLabel,
            initialUrl = ""
        )

        popupWebView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                popup.isLoading = true
                if (!url.isNullOrBlank()) popup.currentUrl = url
                popup.syncNavState()
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                    url?.contains("muse.ai", ignoreCase = true) == true
                ) {
                    buildRestoreScript()?.let { view?.evaluateJavascript(it, null) }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                popup.isLoading = false
                popup.syncNavState()
                persistCookiesOnly()
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                return !(u.startsWith("https://") || u.startsWith("http://") || u.startsWith("about:"))
            }
        }

        popupWebView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                popup.progress = newProgress
            }

            override fun onCloseWindow(window: WebView?) {
                closePopup(popup)
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                nestedMsg: Message?
            ): Boolean {
                return handleCreateWindow(nestedMsg)
            }
        }

        popups.add(popup)
        onOpenPopup(popup)

        val transport = resultMsg.obj as? WebView.WebViewTransport ?: run {
            closePopup(popup)
            return false
        }
        transport.webView = popupWebView
        resultMsg.sendToTarget()
        AppPaths.log("$email: open isolated popup")
        return true
    }

    fun dispose(persist: Boolean = true) {
        if (disposed) return
        if (persist && !isBlank) {
            persistCookiesOnly()
        }
        disposed = true
        handler.removeCallbacksAndMessages(null)
        pendingPopupClose?.let { handler.removeCallbacks(it) }

        for (p in popups.toList()) {
            p.dispose()
            onClosePopup(p)
        }
        popups.clear()

        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }

        if (isBlank && multiProfileSupported) {
            runCatching {
                ProfileStore.getInstance().deleteProfile(profileKey)
            }
        }
    }

    private inner class MainWebViewClient : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (disposed) return
            isLoading = true
            if (!url.isNullOrBlank()) currentUrl = url
            canGoBack = view?.canGoBack() == true
            canGoForward = view?.canGoForward() == true
            if (!isBlank &&
                !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                url?.contains("muse.ai", ignoreCase = true) == true
            ) {
                buildRestoreScript()?.let { view?.evaluateJavascript(it, null) }
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (disposed) return
            isLoading = false
            if (!url.isNullOrBlank()) currentUrl = url
            canGoBack = view?.canGoBack() == true
            canGoForward = view?.canGoForward() == true
            if (!isBlank) {
                autoPersist()
                scheduleLoginCheck()
            }
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (disposed) return
            if (!url.isNullOrBlank()) currentUrl = url
            canGoBack = view?.canGoBack() == true
            canGoForward = view?.canGoForward() == true
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val u = request?.url?.toString() ?: return false
            if (u.startsWith("http://") || u.startsWith("https://") || u.startsWith("about:")) {
                return false
            }
            AppPaths.log("$email: blocked non-http scheme: $u")
            return true
        }
    }

    private inner class MainWebChromeClient : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (!disposed) progress = newProgress
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            return handleCreateWindow(resultMsg)
        }

        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
            onStatus(message ?: "")
            return super.onJsAlert(view, url, message, result)
        }
    }
}
