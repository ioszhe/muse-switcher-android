package ai.muse.switcher.session

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.MediaStore
import android.util.Base64
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PopupSession(
    val id: String = UUID.randomUUID().toString(),
    val webView: WebView,
    val accountLabel: String,
    initialUrl: String = "",
    val onDownloadMedia: ((String) -> Unit)? = null
) {
    var currentUrl by mutableStateOf(initialUrl)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    var progress by mutableIntStateOf(0)

    fun isLikelyDirectMedia(): Boolean {
        val u = currentUrl.trim()
        if (!u.startsWith("http://") && !u.startsWith("https://") && !u.startsWith("blob:")) return false
        val path = runCatching { Uri.parse(u).lastPathSegment.orEmpty().lowercase(Locale.US) }.getOrDefault("")
        return listOf(".mp4", ".mov", ".webm", ".m4v", ".mkv", ".avi").any { path.endsWith(it) }
    }

    fun downloadCurrentMedia() {
        onDownloadMedia?.invoke(currentUrl)
    }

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
            webView.removeJavascriptInterface(IsolatedSession.DOWNLOAD_BRIDGE_NAME)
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

class SessionTab(
    val id: String = UUID.randomUUID().toString(),
    val webView: WebView,
    isNewTabPage: Boolean = false,
    initialTitle: String = "新标签页"
) {
    var isNewTabPage by mutableStateOf(isNewTabPage)
    var title by mutableStateOf(initialTitle)
    var currentUrl by mutableStateOf("")
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    var progress by mutableIntStateOf(0)

    val displayTitle: String
        get() {
            if (isNewTabPage) return "新标签页"
            val t = title.trim()
            if (t.isNotEmpty() && !t.equals("about:blank", ignoreCase = true)) return t
            val u = currentUrl.trim()
            if (u.isNotEmpty()) {
                val host = runCatching { Uri.parse(u).host.orEmpty() }.getOrDefault("")
                if (host.isNotEmpty()) return host
            }
            return initialTitle.ifBlank { "标签页" }
        }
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
    val site: String = "muse",
    private val initialUrl: String = MUSE_URL,
    val multiProfileSupported: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE),
    private val onLoginChecked: (Boolean) -> Unit = {},
    private val onStatus: (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val onOpenPopup: (PopupSession) -> Unit = {},
    private val onClosePopup: (PopupSession) -> Unit = {},
    private val onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean = { _, _ -> false },
    private val onPermissionRequest: (PermissionRequest) -> Unit = { it.deny() }
) {
    private val isMuse: Boolean get() = !isBlank && site == "muse"
    companion object {
        const val MUSE_URL = "https://muse.ai/"
        const val DOWNLOAD_BRIDGE_NAME = "MuseDownloadBridge"
        private const val BLANK_URL = "about:blank"
        private val COOKIE_URLS = listOf(
            "https://muse.ai/" to ".muse.ai",
            "https://meta.com/" to ".meta.com",
            "https://accountscenter.meta.com/" to ".meta.com"
        )
        private val MUSE_ALLOWED_ORIGINS = setOf("https://muse.ai", "https://*.muse.ai")

        private val DOWNLOAD_HOOK_SCRIPT = """
(function() {
  if (window.__museDownloadHookInstalled) return;
  window.__museDownloadHookInstalled = true;
  var __museLocHref = '';
  try { __museLocHref = String((window.location && window.location.href) || ''); } catch (e) {}
  if (/^(blob:|data:|about:)/i.test(__museLocHref)) return;

  var activeBlobURLs = new Set();
  var origRevokeObjectURL = URL.revokeObjectURL ? URL.revokeObjectURL.bind(URL) : null;
  var pendingRevokes = new Set();

  if (origRevokeObjectURL) {
    URL.revokeObjectURL = function(url) {
      if (typeof url === 'string' && activeBlobURLs.has(url)) {
        pendingRevokes.add(url);
        return;
      }
      return origRevokeObjectURL(url);
    };
  }

  function finishBlobUse(url) {
    activeBlobURLs.delete(url);
    if (pendingRevokes.has(url)) {
      pendingRevokes.delete(url);
      if (origRevokeObjectURL) {
        try { origRevokeObjectURL(url); } catch (e) {}
      }
    }
  }

  function readChunkAsBase64(blobSlice) {
    return new Promise(function(resolve, reject) {
      var reader = new FileReader();
      reader.onload = function() {
        var r = String(reader.result || '');
        var idx = r.indexOf(',');
        resolve(idx >= 0 ? r.slice(idx + 1) : r);
      };
      reader.onerror = function() {
        reject(reader.error || new Error('FileReader error'));
      };
      reader.readAsDataURL(blobSlice);
    });
  }

  function guessFilename(rawName, href, mime) {
    var name = (rawName || '').trim();
    if (!name && href && /^https?:/i.test(href)) {
      try {
        var u = new URL(href);
        var seg = u.pathname.split('/').pop() || '';
        if (seg) name = decodeURIComponent(seg);
      } catch (e) {}
    }
    if (!name) {
      if (mime && mime.indexOf('video/webm') === 0) name = 'muse-video.webm';
      else if (mime && mime.indexOf('video/quicktime') === 0) name = 'muse-video.mov';
      else if (mime && mime.indexOf('video/') === 0) name = 'muse-video.mp4';
      else if (mime && mime.indexOf('image/png') === 0) name = 'muse-image.png';
      else if (mime && mime.indexOf('image/jpeg') === 0) name = 'muse-image.jpg';
      else if (mime && mime.indexOf('image/webp') === 0) name = 'muse-image.webp';
      else name = 'download';
    }
    return name;
  }

  function streamUrlToNative(href, filename) {
    var bridge = window.MuseDownloadBridge;
    if (!bridge) return;
    var id = 'dl_' + Date.now() + '_' + Math.random().toString(36).slice(2, 10);
    var isBlob = typeof href === 'string' && href.indexOf('blob:') === 0;
    if (isBlob) activeBlobURLs.add(href);

    fetch(href).then(function(resp) {
      if (!resp.ok) throw new Error('HTTP ' + resp.status);
      return resp.blob();
    }).then(async function(blob) {
      var mime = blob.type || '';
      var finalName = guessFilename(filename, href, mime);
      bridge.onDownloadStart(id, finalName, mime);
      var chunkSize = 512 * 1024;
      for (var offset = 0; offset < blob.size; offset += chunkSize) {
        var b64 = await readChunkAsBase64(blob.slice(offset, offset + chunkSize));
        bridge.onDownloadChunk(id, b64);
      }
      bridge.onDownloadFinish(id);
    }).catch(function(err) {
      bridge.onDownloadError(id, String(err && err.message ? err.message : err));
    }).finally(function() {
      if (isBlob) finishBlobUse(href);
    });
  }

  window.__museStreamDownload = streamUrlToNative;

  function maybeHandleAnchor(a) {
    if (!a || !a.href) return false;
    var rawHref = a.getAttribute('href') || a.href;
    if (!rawHref) return false;
    var hasDownload = a.hasAttribute('download');
    var downloadName = hasDownload ? (a.getAttribute('download') || '') : '';

    if (hasDownload && (rawHref.indexOf('blob:') === 0 || rawHref.indexOf('data:') === 0)) {
      streamUrlToNative(rawHref, downloadName);
      return true;
    }

    if (hasDownload && /^https?:/i.test(a.href)) {
      try {
        var u = new URL(a.href, location.href);
        if (u.origin !== location.origin && window.MuseDownloadBridge) {
          window.MuseDownloadBridge.onDownloadUrl(u.href, guessFilename(downloadName, u.href, ''));
          return true;
        }
      } catch (e) {}
    }
    return false;
  }

  var origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function() {
    if (maybeHandleAnchor(this)) return;
    return origClick.apply(this, arguments);
  };

  document.addEventListener('click', function(e) {
    if (!e || !e.target || typeof e.target.closest !== 'function') return;
    var a = e.target.closest('a');
    if (!a) return;
    if (maybeHandleAnchor(a)) {
      e.preventDefault();
      e.stopPropagation();
    }
  }, true);

  function extractVideoSrc(video) {
    if (!video) return '';
    if (video.currentSrc) return video.currentSrc;
    if (video.src) return video.src;
    var source = video.querySelector('source[src]');
    return source ? (source.src || source.getAttribute('src') || '') : '';
  }

  window.__museGetContextVideoSrc = function() {
    var videos = document.querySelectorAll('video');
    for (var i = videos.length - 1; i >= 0; i--) {
      var s = extractVideoSrc(videos[i]);
      if (s) return s;
    }
    return '';
  };
})();
""".trimIndent()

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
    private val streamedDownloads = ConcurrentHashMap<String, StreamedDownload>()

    private data class StreamedDownload(
        val fileName: String,
        val mimeType: String,
        val tempFile: File,
        val output: FileOutputStream
    )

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

    private val primaryTab: SessionTab = SessionTab(
        webView = createConfiguredWebView(isPopup = false),
        isNewTabPage = isBlank,
        initialTitle = if (isBlank) "新标签页" else when (site) {
            "muse" -> "Muse"
            "google" -> "Google"
            "mail" -> "邮箱"
            else -> "标签页"
        }
    )

    val tabs = mutableStateListOf<SessionTab>().apply { add(primaryTab) }

    var activeTabId by mutableStateOf(primaryTab.id)
        private set

    val activeTab: SessionTab
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull() ?: primaryTab

    val webView: WebView
        get() = activeTab.webView

    private fun syncActiveTabState() {
        val t = activeTab
        currentUrl = if (t.isNewTabPage) "" else t.currentUrl
        canGoBack = !t.isNewTabPage && t.canGoBack
        canGoForward = !t.isNewTabPage && t.canGoForward
        isLoading = !t.isNewTabPage && t.isLoading
        progress = if (t.isNewTabPage) 0 else t.progress
    }

    private fun tabForWebView(view: WebView?): SessionTab? {
        if (view == null) return null
        return tabs.firstOrNull { it.webView === view }
    }

    fun newTab(url: String? = null): SessionTab {
        val target = url?.trim().orEmpty()
        val tab = SessionTab(
            webView = createConfiguredWebView(isPopup = false),
            isNewTabPage = target.isEmpty(),
            initialTitle = if (target.isEmpty()) "新标签页" else "加载中"
        )
        tabs.add(tab)
        activeTabId = tab.id
        if (target.isNotEmpty()) {
            navigate(target)
        } else {
            syncActiveTabState()
        }
        AppPaths.log("$email: newTab id=${tab.id.take(8)} total=${tabs.size} url=$target")
        return tab
    }

    fun selectTab(tabId: String) {
        if (tabs.any { it.id == tabId }) {
            activeTabId = tabId
            syncActiveTabState()
        }
    }

    fun closeTab(tabId: String) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val tab = tabs[idx]
        if (tabs.size == 1) {
            tab.isNewTabPage = true
            tab.title = "新标签页"
            tab.currentUrl = ""
            tab.canGoBack = false
            tab.canGoForward = false
            tab.isLoading = false
            tab.progress = 0
            runCatching {
                tab.webView.stopLoading()
                tab.webView.loadUrl(BLANK_URL)
            }
            syncActiveTabState()
            return
        }
        val wasActive = (tab.id == activeTabId)
        tabs.removeAt(idx)
        runCatching {
            tab.webView.removeJavascriptInterface(DOWNLOAD_BRIDGE_NAME)
            (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
            tab.webView.stopLoading()
            tab.webView.destroy()
        }
        if (wasActive) {
            val nextIdx = idx.coerceAtMost(tabs.lastIndex)
            activeTabId = tabs[nextIdx].id
        }
        syncActiveTabState()
    }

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

        if (isMuse) {
            installLocalStorageRestoreScript(wv)
        }
        installDownloadSupport(wv)

        if (!isPopup) {
            wv.webViewClient = MainWebViewClient()
            wv.webChromeClient = MainWebChromeClient()
        }

        return wv
    }

    private fun emitDownloadStatus(message: String, showToast: Boolean = false) {
        AppPaths.log("$email: $message")
        handler.post {
            onStatus(message)
            if (showToast) {
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun sanitizeFileName(raw: String, mimeType: String?, url: String?): String {
        var name = raw.trim().replace(Regex("[/\\\\:*?\"<>|\\x00]"), "_")
        if (name.isBlank() || name == "blob" || name == "download" || name == "Unknown") {
            val seg = runCatching { Uri.parse(url).lastPathSegment }.getOrNull().orEmpty()
                .replace(Regex("[/\\\\:*?\"<>|\\x00]"), "_")
            name = seg.ifBlank {
                if (mimeType?.startsWith("video/", ignoreCase = true) == true) "muse-video" else "download"
            }
        }
        if (!name.contains(".")) {
            val m = mimeType?.lowercase(Locale.US).orEmpty()
            val ext = when {
                m.startsWith("video/mp4") -> "mp4"
                m.startsWith("video/webm") -> "webm"
                m.startsWith("video/quicktime") -> "mov"
                m.startsWith("video/x-m4v") -> "m4v"
                m.startsWith("image/png") -> "png"
                m.startsWith("image/jpeg") -> "jpg"
                m.startsWith("image/webp") -> "webp"
                m.startsWith("image/gif") -> "gif"
                m.startsWith("audio/mpeg") -> "mp3"
                m.startsWith("audio/mp4") -> "m4a"
                m.startsWith("audio/wav") -> "wav"
                else -> null
            }
            if (ext != null) name = "$name.$ext"
        }
        return name
    }

    private fun enqueueHttpDownload(
        wv: WebView,
        url: String,
        suggestedName: String = "",
        contentDisposition: String? = null,
        mimeType: String? = null,
        userAgent: String? = null
    ) {
        runCatching {
            val uri = Uri.parse(url)
            val guessed = suggestedName.ifBlank {
                URLUtil.guessFileName(url, contentDisposition, mimeType)
            }
            val fileName = sanitizeFileName(guessed, mimeType, url)
            val req = DownloadManager.Request(uri).apply {
                setTitle(fileName)
                setDescription("上号器2.0 下载")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                val effectiveMime = mimeType?.takeIf { it.isNotBlank() }
                if (effectiveMime != null) setMimeType(effectiveMime)
                val ua = userAgent?.takeIf { it.isNotBlank() } ?: wv.settings.userAgentString
                if (!ua.isNullOrBlank()) addRequestHeader("User-Agent", ua)
                val cookies = cookieManager.getCookie(url)
                if (!cookies.isNullOrBlank()) addRequestHeader("Cookie", cookies)
                val referer = wv.url
                if (!referer.isNullOrBlank()) addRequestHeader("Referer", referer)
                runCatching {
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                }.onFailure {
                    setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
                }
            }
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            emitDownloadStatus("开始下载: $fileName", showToast = true)
        }.onFailure { ex ->
            emitDownloadStatus("下载失败: ${ex.message}", showToast = true)
        }
    }

    private fun saveTempFileToDownloads(tempFile: File, fileName: String, mimeType: String) {
        val safeMime = mimeType.ifBlank {
            when {
                fileName.endsWith(".mp4", true) -> "video/mp4"
                fileName.endsWith(".webm", true) -> "video/webm"
                fileName.endsWith(".mov", true) -> "video/quicktime"
                fileName.endsWith(".png", true) -> "image/png"
                fileName.endsWith(".jpg", true) || fileName.endsWith(".jpeg", true) -> "image/jpeg"
                else -> "application/octet-stream"
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, safeMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("无法创建下载文件")
                resolver.openOutputStream(destUri)?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                } ?: throw IllegalStateException("无法写入下载文件")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(destUri, values, null, null)
            } else {
                val targetDir = runCatching {
                    @Suppress("DEPRECATION")
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
                }.getOrNull()?.takeIf { it.exists() && it.canWrite() }
                    ?: context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.apply { mkdirs() }
                    ?: File(context.filesDir, "downloads").apply { mkdirs() }
                var dest = File(targetDir, fileName)
                if (dest.exists()) {
                    val base = fileName.substringBeforeLast('.', fileName)
                    val ext = fileName.substringAfterLast('.', "")
                    val suffix = System.currentTimeMillis()
                    dest = File(targetDir, if (ext.isNotEmpty() && ext != fileName) "${base}_$suffix.$ext" else "${base}_$suffix")
                }
                tempFile.inputStream().use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out) }
                }
            }
            emitDownloadStatus("已保存到下载目录: $fileName", showToast = true)
        } catch (ex: Exception) {
            emitDownloadStatus("保存失败: ${ex.message}", showToast = true)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun startDownloadInWebView(wv: WebView, url: String, suggestedName: String = "") {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            emitDownloadStatus("未检测到可保存的视频", showToast = true)
            return
        }
        if (trimmed.startsWith("blob:") || trimmed.startsWith("data:")) {
            val u = JSONObject.quote(trimmed)
            val n = JSONObject.quote(suggestedName)
            handler.post {
                wv.evaluateJavascript("window.__museStreamDownload && window.__museStreamDownload($u, $n);", null)
            }
        } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            enqueueHttpDownload(wv, trimmed, suggestedName = suggestedName)
        } else {
            emitDownloadStatus("不支持的下载地址", showToast = true)
        }
    }

    fun downloadCurrentVideo(targetWebView: WebView = webView) {
        targetWebView.evaluateJavascript(
            "window.__museGetContextVideoSrc ? window.__museGetContextVideoSrc() : ''"
        ) { raw ->
            val src = runCatching {
                if (raw.isNullOrBlank() || raw == "null") "" else JSONObject("{\"v\":$raw}").getString("v")
            }.getOrDefault("")
            if (src.isBlank()) {
                emitDownloadStatus("当前页面未检测到可保存的视频", showToast = true)
            } else {
                startDownloadInWebView(targetWebView, src)
            }
        }
    }

    private fun installDownloadSupport(wv: WebView) {
        wv.addJavascriptInterface(DownloadJsBridge(wv), DOWNLOAD_BRIDGE_NAME)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                // 仅注入 muse.ai 域，避免影响第三方/沙箱隔离的空间 iframe
                WebViewCompat.addDocumentStartJavaScript(wv, DOWNLOAD_HOOK_SCRIPT, MUSE_ALLOWED_ORIGINS)
            }.onFailure { ex ->
                AppPaths.log("$email: addDocumentStartJavaScript(download) failed: ${ex.message}")
            }
        }
        wv.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            if (url.isNullOrBlank()) return@setDownloadListener
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                val suggested = sanitizeFileName("", mimetype, url)
                startDownloadInWebView(wv, url, suggestedName = suggested)
            } else {
                enqueueHttpDownload(
                    wv = wv,
                    url = url,
                    contentDisposition = contentDisposition,
                    mimeType = mimetype,
                    userAgent = userAgent
                )
            }
        }
    }

    private inner class DownloadJsBridge(private val targetWebView: WebView) {
        @JavascriptInterface
        fun onDownloadUrl(url: String, filename: String) {
            handler.post {
                enqueueHttpDownload(targetWebView, url, suggestedName = filename)
            }
        }

        @JavascriptInterface
        fun onDownloadStart(id: String, filename: String, mime: String) {
            val safeName = sanitizeFileName(filename, mime, null)
            val tmp = File(context.cacheDir, "muse_dl_${UUID.randomUUID()}.tmp")
            runCatching {
                val fos = FileOutputStream(tmp)
                streamedDownloads[id] = StreamedDownload(safeName, mime, tmp, fos)
                emitDownloadStatus("正在读取: $safeName")
            }.onFailure { ex ->
                emitDownloadStatus("下载失败: ${ex.message}", showToast = true)
            }
        }

        @JavascriptInterface
        fun onDownloadChunk(id: String, base64Data: String) {
            val dl = streamedDownloads[id] ?: return
            runCatching {
                val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                dl.output.write(bytes)
            }
        }

        @JavascriptInterface
        fun onDownloadFinish(id: String) {
            val dl = streamedDownloads.remove(id) ?: return
            runCatching { dl.output.flush() }
            runCatching { dl.output.close() }
            saveTempFileToDownloads(dl.tempFile, dl.fileName, dl.mimeType)
        }

        @JavascriptInterface
        fun onDownloadError(id: String, message: String) {
            val dl = streamedDownloads.remove(id)
            if (dl != null) {
                runCatching { dl.output.close() }
                runCatching { dl.tempFile.delete() }
            }
            emitDownloadStatus("下载失败: $message", showToast = true)
        }
    }

    private fun buildRestoreScript(): String? {
        if (!isMuse) return null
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
            activeTab.isNewTabPage = true
            activeTab.currentUrl = ""
            syncActiveTabState()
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
        val fileCookies = StoreService.loadCookies(cookieFile)

        if (!isMuse) {
            val targetUrl = initialUrl.trim()
            val isGoogle = site == "google"
            val existingHeader = if (isGoogle) {
                val h1 = cookieManager.getCookie("https://gemini.google.com/").orEmpty()
                val h2 = cookieManager.getCookie("https://accounts.google.com/").orEmpty()
                val h3 = cookieManager.getCookie("https://google.com/").orEmpty()
                "$h1; $h2; $h3"
            } else if (targetUrl.startsWith("http://", true) || targetUrl.startsWith("https://", true)) {
                cookieManager.getCookie(targetUrl).orEmpty()
            } else {
                ""
            }
            val hasGoogleAuth = isGoogle && (
                existingHeader.contains("__Secure-1PSID=") ||
                    existingHeader.contains("__Secure-3PSID=") ||
                    existingHeader.contains("SID=") ||
                    existingHeader.contains("SAPISID=")
                )
            val fileHasGoogleAuth = isGoogle && fileCookies.any {
                it.name == "__Secure-1PSID" || it.name == "__Secure-3PSID" ||
                    it.name == "SID" || it.name == "SAPISID"
            }
            val shouldInject = when {
                fileCookies.isEmpty() -> false
                isGoogle && fileHasGoogleAuth && !hasGoogleAuth -> true
                existingHeader.isBlank() -> true
                else -> false
            }
            if (shouldInject) {
                AppPaths.log("$email ($site): inject ${fileCookies.size} cookies (hasAuth=$hasGoogleAuth)")
                injectCookies(fileCookies) { loadInitial() }
            } else {
                AppPaths.log("$email ($site): reuse persisted cookies (existing=${existingHeader.isNotBlank()}, hasAuth=$hasGoogleAuth)")
                loadInitial()
            }
            return
        }

        val existingMuseHeader = cookieManager.getCookie("https://muse.ai/").orEmpty()
        val existingMetaHeader = cookieManager.getCookie("https://meta.com/").orEmpty()
        val hasLogin = existingMuseHeader.contains("hatch_sess=") ||
            existingMuseHeader.contains("hatch_gw=") ||
            existingMuseHeader.contains("datr=")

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
                injectCookies(toInject) { loadInitial() }
            } else {
                AppPaths.log("$email: reuse persisted WebView profile")
                loadInitial()
            }
            return
        }

        if (fileCookies.isNotEmpty()) {
            injectCookies(fileCookies) { loadInitial() }
        } else {
            AppPaths.log("$email: no initial cookies to inject")
            loadInitial()
        }
    }

    private fun loadInitial() {
        val target = initialUrl.trim()
        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)) {
            if (!navigate(target)) {
                if (isMuse) loadMuse()
            }
        } else if (isMuse) {
            loadMuse()
        } else {
            activeTab.isNewTabPage = true
            activeTab.currentUrl = ""
            syncActiveTabState()
        }
    }

    /**
     * 从当前会话的 CookieManager 读取 muse.ai / meta.com Cookie（兼容空白隔离页导出或转为正式账号）。
     */
    private fun collectCookieTargets(): List<Pair<String, String>> {
        if (isMuse) return COOKIE_URLS
        val targets = LinkedHashMap<String, String>()
        val existing = StoreService.loadCookies(cookieFile, filterExpired = false)
        for (c in existing) {
            val host = c.domain.trim().trimStart('.').lowercase(Locale.US)
            if (host.isNotEmpty()) {
                targets.putIfAbsent("https://$host/", if (c.domain.startsWith(".")) c.domain else host)
            }
        }
        val cur = currentUrl.trim()
        if (cur.startsWith("http://", true) || cur.startsWith("https://", true)) {
            val host = runCatching { Uri.parse(cur).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
            if (host.isNotEmpty()) targets.putIfAbsent("https://$host/", host)
        }
        return targets.entries.map { it.key to it.value }
    }

    fun exportCookies(): List<CookieItem> {
        if (disposed) return emptyList()
        val seen = LinkedHashMap<String, CookieItem>()
        runCatching {
            cookieManager.flush()
            val urlTargets = if (isBlank) COOKIE_URLS else collectCookieTargets()
            for ((url, domain) in urlTargets) {
                val header = cookieManager.getCookie(url) ?: continue
                for (pair in header.split(";")) {
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isEmpty()) continue
                    val key = "${domain.trimStart('.').lowercase(Locale.US)}|$name"
                    seen[key] = CookieItem(
                        name = name,
                        value = value,
                        domain = domain,
                        path = "/",
                        expires = -1.0,
                        httpOnly = false,
                        secure = true,
                        sameSite = "Lax"
                    )
                }
            }
            val cur = currentUrl.trim()
            if (cur.startsWith("http://", ignoreCase = true) || cur.startsWith("https://", ignoreCase = true)) {
                val host = runCatching { Uri.parse(cur).host.orEmpty() }.getOrDefault("")
                if (host.isNotBlank() &&
                    !urlTargets.any { it.second.trimStart('.').equals(host, ignoreCase = true) }) {
                    val header = cookieManager.getCookie(cur)
                    if (!header.isNullOrBlank()) {
                        for (pair in header.split(";")) {
                            val idx = pair.indexOf('=')
                            if (idx <= 0) continue
                            val name = pair.substring(0, idx).trim()
                            val value = pair.substring(idx + 1).trim()
                            if (name.isEmpty()) continue
                            val key = "${host.lowercase(Locale.US)}|$name"
                            seen[key] = CookieItem(
                                name = name,
                                value = value,
                                domain = host,
                                path = "/",
                                expires = -1.0,
                                httpOnly = false,
                                secure = cur.startsWith("https://", ignoreCase = true),
                                sameSite = "Lax"
                            )
                        }
                    }
                }
            }
        }.onFailure { ex ->
            AppPaths.log("$email: exportCookies error: ${ex.message}")
        }
        return seen.values.toList()
    }

    fun captureLocalStorageIfMuse(onResult: (String?) -> Unit) {
        if (disposed) {
            onResult(null)
            return
        }
        val url = webView.url ?: currentUrl
        val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
        if (!host.contains("muse.ai", ignoreCase = true)) {
            onResult(null)
            return
        }
        webView.evaluateJavascript(
            "JSON.stringify(Object.fromEntries(Object.entries(localStorage)))"
        ) { raw ->
            if (disposed || raw.isNullOrBlank() || raw == "null") {
                onResult(null)
                return@evaluateJavascript
            }
            val parsed = runCatching {
                JSONObject("{\"v\":$raw}").getString("v")
                    .takeIf { it.isNotBlank() && it != "{}" }
            }.getOrNull()
            onResult(parsed)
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
                val name = c.name.trim()
                if (name.isEmpty()) return@runCatching
                val rawDomain = c.domain.trim()
                val isDomainCookie = rawDomain.startsWith(".")
                val isHostPrefix = name.startsWith("__Host-")
                val isSecurePrefix = name.startsWith("__Secure-")
                val host = rawDomain.trimStart('.').ifBlank { "muse.ai" }
                val path = if (isHostPrefix) "/" else c.path.ifBlank { "/" }
                val sameSite = when (c.sameSite?.trim()?.lowercase(Locale.US)) {
                    "strict" -> "Strict"
                    "none" -> "None"
                    "lax" -> "Lax"
                    else -> null
                }
                val secure = isHostPrefix || isSecurePrefix || c.secure || sameSite == "None"

                val sb = StringBuilder()
                sb.append("$name=${c.value}; Path=$path")
                // RFC 6265: 仅对带前导点的 domain cookie 设置 Domain=；
                // 对无前导点的 host-only cookie（如 Google 的 LSID/OSID/ACCOUNT_CHOOSER/__Host-*）省略 Domain=，
                // 避免 Chromium 将其转为域 cookie 触发 accounts.google.com/CookieMismatch。
                if (!isHostPrefix && isDomainCookie) {
                    sb.append("; Domain=$rawDomain")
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
        val tab = activeTab
        tab.isNewTabPage = false
        tab.currentUrl = normalized
        syncActiveTabState()
        AppPaths.log("$email: navigate $normalized (tab=${tab.id.take(8)})")
        tab.webView.loadUrl(normalized)
        return true
    }

    fun reload() {
        if (disposed) return
        val tab = activeTab
        if (tab.isNewTabPage) return
        if (!tab.webView.url.isNullOrBlank() && tab.webView.url != BLANK_URL) {
            tab.webView.reload()
        } else if (tab.currentUrl.isNotBlank()) {
            navigate(tab.currentUrl)
        } else if (!isBlank) {
            loadMuse()
        }
    }

    fun goBack(): Boolean {
        val tab = activeTab
        if (!disposed && !tab.isNewTabPage && tab.webView.canGoBack()) {
            tab.webView.goBack()
            return true
        }
        return false
    }

    fun goForward() {
        val tab = activeTab
        if (!disposed && !tab.isNewTabPage && tab.webView.canGoForward()) {
            tab.webView.goForward()
        }
    }

    fun persistCookiesOnly() {
        if (disposed || isBlank) return
        runCatching {
            cookieManager.flush()
            for ((url, domain) in collectCookieTargets()) {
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

        if (!isMuse) return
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
        if (!isMuse) return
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
            initialUrl = "",
            onDownloadMedia = { url ->
                if (url.isNotBlank()) {
                    startDownloadInWebView(popupWebView, url)
                } else {
                    downloadCurrentVideo(popupWebView)
                }
            }
        )

        popupWebView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                popup.isLoading = true
                if (!url.isNullOrBlank()) popup.currentUrl = url
                popup.syncNavState()
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                    url?.contains("muse.ai", ignoreCase = true) == true) {
                    view?.evaluateJavascript(DOWNLOAD_HOOK_SCRIPT, null)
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
                val allowed = u.startsWith("https://") || u.startsWith("http://") ||
                    u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:")
                if (!allowed) {
                    AppPaths.log("$email: popup blocked non-http scheme: $u")
                }
                return !allowed
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                val isMain = request?.isForMainFrame == true
                val url = request?.url?.toString().orEmpty()
                AppPaths.log("$email: popup error(main=$isMain) ${error?.errorCode} ${error?.description} $url")
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                val code = errorResponse?.statusCode ?: return
                if (code >= 400) {
                    val isMain = request?.isForMainFrame == true
                    val url = request?.url?.toString().orEmpty()
                    AppPaths.log("$email: popup httpError(main=$isMain) $code $url")
                }
            }
        }

        popupWebView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                popup.progress = newProgress
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    AppPaths.log("$email: popup console.error ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})")
                }
                return super.onConsoleMessage(consoleMessage)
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

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                val cb = filePathCallback ?: return false
                return this@IsolatedSession.onFileChooser(cb, fileChooserParams)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                val req = request ?: return
                this@IsolatedSession.onPermissionRequest(req)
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

        for (tab in tabs.toList()) {
            runCatching {
                tab.webView.removeJavascriptInterface(DOWNLOAD_BRIDGE_NAME)
                (tab.webView.parent as? ViewGroup)?.removeView(tab.webView)
                tab.webView.stopLoading()
                tab.webView.destroy()
            }
        }
        tabs.clear()

        if (isBlank && multiProfileSupported) {
            runCatching {
                ProfileStore.getInstance().deleteProfile(profileKey)
            }
        }
    }

    private inner class MainWebViewClient : WebViewClient() {
        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            if (disposed) return
            val tab = tabForWebView(view)
            val isRealUrl = !url.isNullOrBlank() && !url.equals(BLANK_URL, ignoreCase = true)
            if (tab != null) {
                tab.isLoading = isRealUrl
                if (isRealUrl && url != null) {
                    tab.isNewTabPage = false
                    tab.currentUrl = url
                }
                tab.canGoBack = view?.canGoBack() == true
                tab.canGoForward = view?.canGoForward() == true
                if (tab.id == activeTabId) syncActiveTabState()
            }
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
                url?.contains("muse.ai", ignoreCase = true) == true) {
                view?.evaluateJavascript(DOWNLOAD_HOOK_SCRIPT, null)
                if (!isBlank) {
                    buildRestoreScript()?.let { view?.evaluateJavascript(it, null) }
                }
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (disposed) return
            val tab = tabForWebView(view)
            val isRealUrl = !url.isNullOrBlank() && !url.equals(BLANK_URL, ignoreCase = true)
            if (tab != null) {
                tab.isLoading = false
                if (isRealUrl && url != null) {
                    tab.isNewTabPage = false
                    tab.currentUrl = url
                }
                tab.canGoBack = view?.canGoBack() == true
                tab.canGoForward = view?.canGoForward() == true
                if (tab.id == activeTabId) syncActiveTabState()
            }
            if (url?.contains("CookieMismatch", ignoreCase = true) == true) {
                val gNames = cookieManager.getCookie("https://google.com/").orEmpty()
                    .split(";").mapNotNull { it.substringBefore("=", "").trim().takeIf(String::isNotEmpty) }
                val aNames = cookieManager.getCookie("https://accounts.google.com/").orEmpty()
                    .split(";").mapNotNull { it.substringBefore("=", "").trim().takeIf(String::isNotEmpty) }
                val mNames = cookieManager.getCookie("https://gemini.google.com/").orEmpty()
                    .split(";").mapNotNull { it.substringBefore("=", "").trim().takeIf(String::isNotEmpty) }
                AppPaths.log("$email: CookieMismatch! google.com=$gNames accounts=$aNames gemini=$mNames")
            }
            if (!isBlank && isRealUrl) {
                autoPersist()
                scheduleLoginCheck()
            }
        }

        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
            if (disposed) return
            val tab = tabForWebView(view)
            val isRealUrl = !url.isNullOrBlank() && !url.equals(BLANK_URL, ignoreCase = true)
            if (tab != null) {
                if (isRealUrl && url != null) {
                    tab.isNewTabPage = false
                    tab.currentUrl = url
                }
                tab.canGoBack = view?.canGoBack() == true
                tab.canGoForward = view?.canGoForward() == true
                if (tab.id == activeTabId) syncActiveTabState()
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val u = request?.url?.toString() ?: return false
            if (u.startsWith("http://") || u.startsWith("https://") ||
                u.startsWith("about:") || u.startsWith("blob:") || u.startsWith("data:")) {
                return false
            }
            AppPaths.log("$email: blocked non-http scheme: $u")
            return true
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            val isMain = request?.isForMainFrame == true
            val url = request?.url?.toString().orEmpty()
            AppPaths.log("$email: webError(main=$isMain) ${error?.errorCode} ${error?.description} $url")
        }

        override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
            val code = errorResponse?.statusCode ?: return
            if (code >= 400) {
                val isMain = request?.isForMainFrame == true
                val url = request?.url?.toString().orEmpty()
                AppPaths.log("$email: httpError(main=$isMain) $code $url")
            }
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            AppPaths.log("$email: renderProcessGone didCrash=${detail?.didCrash()}")
            return false
        }
    }

    private inner class MainWebChromeClient : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            if (disposed) return
            val tab = tabForWebView(view)
            if (tab != null) {
                tab.progress = newProgress
                if (tab.id == activeTabId) syncActiveTabState()
            }
        }

        override fun onReceivedTitle(view: WebView?, title: String?) {
            if (disposed) return
            val tab = tabForWebView(view)
            if (tab != null && !title.isNullOrBlank() && !title.equals(BLANK_URL, ignoreCase = true)) {
                tab.title = title.trim()
            }
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
            if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                AppPaths.log("$email: console.error ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})")
            }
            return super.onConsoleMessage(consoleMessage)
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

        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean {
            val cb = filePathCallback ?: return false
            return this@IsolatedSession.onFileChooser(cb, fileChooserParams)
        }

        override fun onPermissionRequest(request: PermissionRequest?) {
            val req = request ?: return
            this@IsolatedSession.onPermissionRequest(req)
        }
    }
}
