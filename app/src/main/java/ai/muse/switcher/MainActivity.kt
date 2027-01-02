package ai.muse.switcher

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import ai.muse.switcher.data.Account
import ai.muse.switcher.data.AccountSite
import ai.muse.switcher.data.AccountSortMode
import ai.muse.switcher.data.AppConfig
import ai.muse.switcher.data.AppPaths
import ai.muse.switcher.data.AppUpdater
import ai.muse.switcher.data.GoogleSubFilter
import ai.muse.switcher.data.QuotaInfo
import ai.muse.switcher.data.QuotaService
import ai.muse.switcher.data.StoreService
import ai.muse.switcher.data.UpdateInfo
import ai.muse.switcher.data.MuseSyncCrypto
import ai.muse.switcher.data.WebDavConfig
import ai.muse.switcher.data.WebDavSyncService
import ai.muse.switcher.session.IsolatedSession
import ai.muse.switcher.session.PopupSession
import ai.muse.switcher.session.SessionPool
import ai.muse.switcher.ui.components.AccountMetaDialog
import ai.muse.switcher.ui.components.BlankProxyDialog
import ai.muse.switcher.ui.components.ChangeEmailDialog
import ai.muse.switcher.ui.components.ConfirmActionDialog
import ai.muse.switcher.ui.components.ImportDialog
import ai.muse.switcher.ui.components.LogViewerDialog
import ai.muse.switcher.ui.components.PromoteBlankDialog
import ai.muse.switcher.ui.components.RenameDialog
import ai.muse.switcher.ui.components.SettingsDialog
import ai.muse.switcher.ui.components.UpdateDialog
import ai.muse.switcher.ui.components.UpdateDialogState
import ai.muse.switcher.ui.components.WebDavSyncDialog
import ai.muse.switcher.ui.screens.AccountListScreen
import ai.muse.switcher.ui.screens.AccountUiState
import ai.muse.switcher.ui.screens.BrowserScreen
import ai.muse.switcher.ui.screens.GroupCounts
import ai.muse.switcher.ui.screens.PopupDialog
import ai.muse.switcher.ui.screens.SOURCE_NONE_KEY
import ai.muse.switcher.ui.screens.SourceOption
import ai.muse.switcher.ui.screens.formatExpiryShort
import ai.muse.switcher.ui.theme.MuseSwitcherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Collections

class MainActivity : ComponentActivity() {
    private lateinit var sessionPool: SessionPool
    private var poolTick by mutableIntStateOf(0)
    private val loginStatusMap = mutableStateMapOf<String, Boolean>()
    private val popupStack = mutableStateListOf<PopupSession>()
    private var statusMessage by mutableStateOf("就绪")
    private var pendingFileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private val webFileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileChooserCallback
        pendingFileChooserCallback = null
        if (callback == null) return@registerForActivityResult

        val uris = if (result.resultCode == Activity.RESULT_OK) {
            val parsed = runCatching {
                WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            }.getOrNull()
            if (parsed != null && parsed.isNotEmpty()) {
                parsed
            } else {
                val data = result.data
                val list = mutableListOf<Uri>()
                data?.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { list.add(it) }
                    }
                }
                if (list.isEmpty()) {
                    data?.data?.let { list.add(it) }
                }
                if (list.isEmpty()) null else list.toTypedArray()
            }
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    private val webPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        val req = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (req == null) return@registerForActivityResult
        grantAllowedWebResources(req)
    }

    private fun handleWebFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams?
    ): Boolean {
        // 避免上一次回调未释放导致 WebView 后续点击上传完全无反应
        pendingFileChooserCallback?.onReceiveValue(null)
        pendingFileChooserCallback = callback

        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val rawTypes = params?.acceptTypes
            ?.flatMap { it.split(",") }
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        val mimeTypes = rawTypes.filter { it.contains("/") }.distinct()

        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimeTypes.size == 1) mimeTypes.first() else "*/*"
            if (mimeTypes.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
            if (allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        val title = params?.title?.toString()?.takeIf { it.isNotBlank() } ?: "选择文件"
        val chooser = Intent.createChooser(intent, title)

        return runCatching {
            webFileChooserLauncher.launch(chooser)
            true
        }.getOrElse { err ->
            pendingFileChooserCallback?.onReceiveValue(null)
            pendingFileChooserCallback = null
            AppPaths.log("fileChooser launch failed: ${err.message}")
            Toast.makeText(this, "无法打开文件选择器：${err.message ?: "未找到可用应用"}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    private fun handleWebPermissionRequest(request: PermissionRequest) {
        val resources = request.resources ?: emptyArray()
        val neededAndroidPerms = mutableListOf<String>()
        for (res in resources) {
            when (res) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> neededAndroidPerms.add(Manifest.permission.RECORD_AUDIO)
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> neededAndroidPerms.add(Manifest.permission.CAMERA)
            }
        }
        val missing = neededAndroidPerms.distinct().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            grantAllowedWebResources(request)
        } else {
            pendingWebPermissionRequest?.let { runCatching { it.deny() } }
            pendingWebPermissionRequest = request
            runCatching {
                webPermissionLauncher.launch(missing.toTypedArray())
            }.onFailure { err ->
                pendingWebPermissionRequest = null
                runCatching { request.deny() }
                Toast.makeText(this, "申请权限失败：${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun grantAllowedWebResources(request: PermissionRequest) {
        val granted = mutableListOf<String>()
        for (res in request.resources ?: emptyArray()) {
            when (res) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        granted.add(res)
                    }
                }
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        granted.add(res)
                    }
                }
                PermissionRequest.RESOURCE_MIDI_SYSEX -> granted.add(res)
            }
        }
        if (granted.isNotEmpty()) {
            runCatching { request.grant(granted.toTypedArray()) }
        } else {
            runCatching { request.deny() }
            Toast.makeText(this, "请在系统设置中允许上号器访问麦克风/相机权限", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPaths.init(this)

        val config = StoreService.loadConfig()
        sessionPool = SessionPool(
            context = this,
            onStateChanged = { poolTick++ },
            onLoginChecked = { email, ok ->
                loginStatusMap[email] = ok
                poolTick++
            },
            onStatus = { msg ->
                statusMessage = msg
            },
            onError = { msg ->
                statusMessage = msg
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            },
            onOpenPopup = { _, popup ->
                popupStack.add(popup)
            },
            onClosePopup = { _, popup ->
                popupStack.remove(popup)
            },
            onFileChooser = { cb, params ->
                handleWebFileChooser(cb, params)
            },
            onPermissionRequest = { req ->
                runOnUiThread { handleWebPermissionRequest(req) }
            }
        )
        sessionPool.keepAlive = config.keepAlive

        setContent {
            MuseSwitcherTheme {
                MuseSwitcherApp(initialConfig = config)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::sessionPool.isInitialized) {
            sessionPool.persistAll()
        }
    }

    override fun onDestroy() {
        pendingFileChooserCallback?.onReceiveValue(null)
        pendingFileChooserCallback = null
        pendingWebPermissionRequest?.let { runCatching { it.deny() } }
        pendingWebPermissionRequest = null
        if (::sessionPool.isInitialized) {
            sessionPool.disposeAll(persist = true)
        }
        super.onDestroy()
    }

    private fun copyToClipboard(text: String) {
        if (text.isBlank()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", text))
        Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
    }

    private fun readDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun getWebViewVersionLabel(): String {
        val pkg = WebViewCompat.getCurrentWebViewPackage(this) ?: return "未知"
        return "${pkg.packageName} (${pkg.versionName ?: pkg.versionCode})"
    }

    private fun extractDesktopSidecarLoopback(normalizedUrl: String): String? {
        return runCatching {
            val uri = java.net.URI(normalizedUrl)
            val host = uri.host?.lowercase() ?: return null
            val port = uri.port
            if ((host == "127.0.0.1" || host == "localhost") && port in 27891..28200) {
                "$host:$port"
            } else {
                null
            }
        }.getOrNull()
    }

    private fun applyWebViewProxy(rawProxy: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return
        val trimmed = rawProxy.trim()
        runCatching {
            if (trimmed.isEmpty()) {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
                return
            }
            val normalized = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            val macLoopback = extractDesktopSidecarLoopback(normalized)
            if (macLoopback != null) {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
                AppPaths.log("applyWebViewProxy skipped Mac sidecar loopback '$macLoopback'")
                Toast.makeText(
                    this,
                    "已忽略 Mac 本地节点 $macLoopback（手机端不可直连），当前走手机网络",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            val userInfo = runCatching { java.net.URI(normalized).userInfo }.getOrNull()
            if (!userInfo.isNullOrBlank()) {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
                Toast.makeText(
                    this,
                    "Android WebView 不支持带账号密码的代理，已改为跟随手机网络",
                    Toast.LENGTH_LONG
                ).show()
                return
            }
            val cfg = ProxyConfig.Builder().addProxyRule(normalized).build()
            ProxyController.getInstance().setProxyOverride(cfg, { it.run() }, {})
        }.onFailure { err ->
            AppPaths.log("applyWebViewProxy failed for '$trimmed': ${err.message}")
            Toast.makeText(this, "代理设置未生效：${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    @Composable
    private fun MuseSwitcherApp(initialConfig: AppConfig) {
        val scope = rememberCoroutineScope()
        val accounts = remember {
            mutableStateListOf<Account>().apply { addAll(StoreService.loadAccounts()) }
        }
        val quotas = remember {
            mutableStateMapOf<String, QuotaInfo>().apply { putAll(QuotaService.loadCached()) }
        }

        var keepAlive by remember { mutableIntStateOf(initialConfig.keepAlive) }
        var appConfig by remember { mutableStateOf(initialConfig) }
        val uiPrefs = remember {
            getSharedPreferences("muse_ui_state", Context.MODE_PRIVATE)
        }
        var searchQuery by remember { mutableStateOf("") }
        var selectedGroup by remember {
            mutableStateOf(
                uiPrefs.getString("group", null)?.takeIf { it.isNotBlank() }?.let { AccountSite.parse(it) }
            )
        }
        var selectedGoogleSub by remember {
            mutableStateOf(
                runCatching {
                    GoogleSubFilter.valueOf(uiPrefs.getString("google_sub", GoogleSubFilter.ALL.name) ?: GoogleSubFilter.ALL.name)
                }.getOrDefault(GoogleSubFilter.ALL)
            )
        }
        var selectedSource by remember {
            mutableStateOf(uiPrefs.getString("source", null)?.takeIf { it.isNotBlank() })
        }
        var sortMode by remember {
            mutableStateOf(
                runCatching {
                    AccountSortMode.valueOf(uiPrefs.getString("sort_mode", AccountSortMode.MANUAL.name) ?: AccountSortMode.MANUAL.name)
                }.getOrDefault(AccountSortMode.MANUAL)
            )
        }
        var activeSessionKey by remember { mutableStateOf<String?>(null) }
        var isRefreshingQuotas by remember { mutableStateOf(false) }

        var showImportDialog by remember { mutableStateOf(false) }
        var showWebDavDialog by remember { mutableStateOf(false) }
        var webDavConfig by remember { mutableStateOf(WebDavConfig.load(this@MainActivity)) }
        var webDavWorking by remember { mutableStateOf(false) }
        var webDavStatus by remember { mutableStateOf("") }
        var webDavIsError by remember { mutableStateOf(false) }
        var showSettingsDialog by remember { mutableStateOf(false) }
        var showLogsDialog by remember { mutableStateOf(false) }
        var logText by remember { mutableStateOf("") }
        var metaTarget by remember { mutableStateOf<Account?>(null) }
        var renameTarget by remember { mutableStateOf<Account?>(null) }
        var changeEmailTarget by remember { mutableStateOf<Account?>(null) }
        var promoteTargetSession by remember { mutableStateOf<IsolatedSession?>(null) }
        var blankProxyTarget by remember { mutableStateOf<IsolatedSession?>(null) }
        val blankProxyMap = remember { mutableStateMapOf<String, String>() }
        var resetTarget by remember { mutableStateOf<Account?>(null) }
        var deleteTarget by remember { mutableStateOf<Account?>(null) }
        var exportTarget by remember { mutableStateOf<Account?>(null) }
        var exportTargetSession by remember { mutableStateOf<IsolatedSession?>(null) }
        var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
        var updateDialogState by remember { mutableStateOf<UpdateDialogState?>(null) }
        var updateDownloadJob by remember { mutableStateOf<Job?>(null) }

        fun checkForUpdates(silent: Boolean) {
            if (!silent) {
                updateDialogState = UpdateDialogState.Checking
            }
            scope.launch {
                val res = AppUpdater.checkLatest()
                res.onSuccess { info ->
                    availableUpdate = info
                    if (!silent) {
                        updateDialogState = if (info != null) {
                            UpdateDialogState.Available(info)
                        } else {
                            UpdateDialogState.UpToDate
                        }
                    }
                }.onFailure { err ->
                    if (!silent) {
                        updateDialogState = UpdateDialogState.Error(err.message ?: "检查更新失败")
                    }
                }
            }
        }

        fun startUpdateDownload(info: UpdateInfo) {
            updateDownloadJob?.cancel()
            updateDialogState = UpdateDialogState.Downloading(info, 0)
            updateDownloadJob = scope.launch {
                val res = AppUpdater.downloadApk(
                    context = this@MainActivity,
                    info = info,
                    onProgress = { pct ->
                        if (updateDialogState is UpdateDialogState.Downloading) {
                            updateDialogState = UpdateDialogState.Downloading(info, pct)
                        }
                    }
                )
                res.onSuccess { file ->
                    val started = runCatching { AppUpdater.installApk(this@MainActivity, file) }.getOrDefault(false)
                    updateDialogState = UpdateDialogState.ReadyToInstall(
                        info = info,
                        apkFile = file,
                        needPermissionHint = !started
                    )
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) {
                        updateDialogState = UpdateDialogState.Available(info)
                    } else {
                        updateDialogState = UpdateDialogState.Error(err.message ?: "下载安装包失败")
                    }
                }
            }
        }

        LaunchedEffect(Unit) {
            checkForUpdates(silent = true)
        }

        // 触发重组引用
        val tick = poolTick

        fun saveAccounts() {
            StoreService.saveAccounts(accounts.toList())
        }

        fun upsertCookieAccount(email: String, rawJson: String): Boolean {
            val cookies = StoreService.parseCookiesJson(rawJson, filterExpired = false)
            if (cookies.isEmpty()) return false
            val cleanEmail = email.trim()
            if (cleanEmail.isEmpty()) return false

            val impFile = AppPaths.importedCookieFile(cleanEmail)
            val rtFile = AppPaths.runtimeCookieFile(cleanEmail)
            StoreService.saveCookies(impFile, cookies)
            StoreService.saveCookies(rtFile, cookies)

            val nowSec = System.currentTimeMillis() / 1000L
            val devName = WebDavConfig.load(this@MainActivity).effectiveDeviceName
            StoreService.clearDeleted(cleanEmail)
            val idx = accounts.indexOfFirst { it.email.equals(cleanEmail, ignoreCase = true) }
            if (idx >= 0) {
                accounts[idx] = accounts[idx].copy(type = "cookie", secret = impFile.absolutePath, updatedAt = nowSec)
            } else {
                accounts.add(Account(email = cleanEmail, type = "cookie", secret = impFile.absolutePath, updatedAt = nowSec, createdBy = devName))
            }
            saveAccounts()
            return true
        }

        fun importFromText(emailHint: String, rawText: String) {
            val cleaned = rawText.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (cleaned.startsWith("[")) {
                val email = emailHint.ifBlank {
                    "acct_${System.currentTimeMillis() % 100000}@cookie"
                }
                if (upsertCookieAccount(email, cleaned)) {
                    statusMessage = "已导入 $email"
                    Toast.makeText(this@MainActivity, "已导入 $email", Toast.LENGTH_SHORT).show()
                    showImportDialog = false
                } else {
                    Toast.makeText(this@MainActivity, "未解析到有效 Cookie JSON", Toast.LENGTH_SHORT).show()
                }
                return
            }

            var added = 0
            for (line in rawText.lines()) {
                val parsed = StoreService.parseAccountLine(line) ?: continue
                val existingIdx = accounts.indexOfFirst { it.email.equals(parsed.email, ignoreCase = true) }
                if (existingIdx >= 0) {
                    accounts[existingIdx] = parsed
                } else {
                    accounts.add(parsed)
                }
                added++
            }
            if (added > 0) {
                saveAccounts()
                statusMessage = "已导入 $added 条账号"
                Toast.makeText(this@MainActivity, "已导入 $added 条账号", Toast.LENGTH_SHORT).show()
                showImportDialog = false
            } else {
                Toast.makeText(this@MainActivity, "未识别到有效的 Cookie JSON 或账号行", Toast.LENGTH_SHORT).show()
            }
        }

        val openFileLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenMultipleDocuments()
        ) { uris ->
            if (uris.isEmpty()) return@rememberLauncherForActivityResult
            var imported = 0
            for (uri in uris) {
                val raw = runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }.getOrDefault("")
                if (raw.isBlank()) continue
                val fileName = readDisplayName(uri) ?: "imported_${System.currentTimeMillis()}.txt"
                val stem = fileName.substringBeforeLast(".").trim()
                val cleaned = raw.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
                if (cleaned.startsWith("[")) {
                    if (upsertCookieAccount(stem, cleaned)) imported++
                } else {
                    for (line in raw.lines()) {
                        val parsed = StoreService.parseAccountLine(line) ?: continue
                        val idx = accounts.indexOfFirst { it.email.equals(parsed.email, ignoreCase = true) }
                        if (idx >= 0) accounts[idx] = parsed else accounts.add(parsed)
                        imported++
                    }
                }
            }
            if (imported > 0) {
                saveAccounts()
                statusMessage = "文件导入成功：$imported 个"
                Toast.makeText(this@MainActivity, "成功导入 $imported 个", Toast.LENGTH_SHORT).show()
                showImportDialog = false
            } else {
                Toast.makeText(this@MainActivity, "未解析到有效账号或 Cookie", Toast.LENGTH_SHORT).show()
            }
        }

        val exportFileLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("text/plain")
        ) { uri ->
            val target = exportTarget
            val targetSession = exportTargetSession
            exportTarget = null
            exportTargetSession = null
            if (uri == null) return@rememberLauncherForActivityResult
            val cookies = when {
                target != null -> {
                    sessionPool.persistAll()
                    val rtFile = AppPaths.ensureRuntimeCookie(target)
                    StoreService.loadCookies(rtFile)
                }
                targetSession != null -> targetSession.exportCookies()
                else -> return@rememberLauncherForActivityResult
            }
            val serialized = StoreService.serializeCookies(cookies)
            runCatching {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(serialized.toByteArray(Charsets.UTF_8))
                }
                Toast.makeText(this@MainActivity, "已导出 ${cookies.size} 条 Cookie", Toast.LENGTH_SHORT).show()
            }.onFailure { ex ->
                Toast.makeText(this@MainActivity, "导出失败: ${ex.message}", Toast.LENGTH_SHORT).show()
            }
        }

        fun refreshSingleQuota(account: Account) {
            if (StoreService.effectiveSite(account) != "muse") {
                Toast.makeText(this@MainActivity, "当前仅 Muse 分组支持在 Android 自动刷额度", Toast.LENGTH_SHORT).show()
                return
            }
            scope.launch {
                sessionPool.persistAll()
                statusMessage = "正在查询 ${account.displayName} 额度…"
                val res = QuotaService.fetchQuota(AppPaths.ensureRuntimeCookie(account))
                if (res.ok) {
                    quotas[account.email] = res
                    QuotaService.saveCached(quotas.toMap())
                    statusMessage = "${account.displayName}: ${res.text}"
                } else {
                    statusMessage = "${account.displayName}: ${res.error ?: "失败"}"
                    Toast.makeText(this@MainActivity, res.error ?: "额度查询失败", Toast.LENGTH_SHORT).show()
                }
            }
        }

        fun refreshSingleQuotaSilently(account: Account) {
            if (account.type != "cookie" || StoreService.effectiveSite(account) != "muse") return
            scope.launch {
                val res = QuotaService.fetchQuota(AppPaths.ensureRuntimeCookie(account))
                if (res.ok) {
                    quotas[account.email] = res
                    QuotaService.saveCached(quotas.toMap())
                }
            }
        }

        fun refreshAccountsStatus() {
            sessionPool.persistAll()
            val reloaded = StoreService.loadAccounts()
            accounts.clear()
            accounts.addAll(reloaded)
            poolTick++
            statusMessage = "已刷新账号状态"
        }

        fun refreshAllQuotas() {
            if (isRefreshingQuotas) return
            scope.launch {
                isRefreshingQuotas = true
                sessionPool.persistAll()
                statusMessage = "正在批量查询额度…"
                val (updatedMap, okCount, failCount) = QuotaService.refreshAll(accounts.toList())
                quotas.clear()
                quotas.putAll(updatedMap)
                statusMessage = "额度刷新完成：成功 $okCount，失败 $failCount"
                isRefreshingQuotas = false
            }
        }

        val currentSession = activeSessionKey?.let { sessionPool.getSession(it) }

        // 返回键层级：弹窗 -> WebView 后退 -> 账号列表
        BackHandler(enabled = currentSession != null && popupStack.isEmpty()) {
            if (currentSession?.goBack() != true) {
                val leavingAccount = currentSession?.let { s -> accounts.firstOrNull { it.email == s.email } }
                currentSession?.autoPersist()
                activeSessionKey = null
                poolTick++
                if (leavingAccount != null) refreshSingleQuotaSilently(leavingAccount)
            }
        }

        if (currentSession != null) {
            val currentAccount = accounts.firstOrNull { it.email == currentSession.email }
            val currentSite = currentAccount?.let { AccountSite.parse(StoreService.effectiveSite(it)) }
            val quickOpenItems = buildList {
                if (currentSite == AccountSite.GOOGLE) {
                    add("Gemini" to "https://gemini.google.com/app")
                    add("AGY" to "https://antigravity.google.com/")
                    add("Gmail" to "https://mail.google.com/")
                }
                add("IP 检测" to "https://ip.net.coffee/ip/")
            }
            BrowserScreen(
                session = currentSession,
                showQuotaAction = currentSite == AccountSite.MUSE,
                quickOpenItems = quickOpenItems,
                onBackToList = {
                    currentSession.autoPersist()
                    activeSessionKey = null
                    poolTick++
                    if (currentAccount != null) refreshSingleQuotaSilently(currentAccount)
                },
                onCopyUrl = { url -> copyToClipboard(url) },
                onResetAccount = {
                    if (currentAccount != null) resetTarget = currentAccount
                },
                onRefreshQuota = {
                    if (currentAccount != null) refreshSingleQuota(currentAccount)
                },
                onExportCookie = {
                    if (currentAccount != null) {
                        exportTarget = currentAccount
                        exportTargetSession = null
                        exportFileLauncher.launch("${currentAccount.email}.txt")
                    } else if (currentSession.isBlank) {
                        exportTarget = null
                        exportTargetSession = currentSession
                        exportFileLauncher.launch("${currentSession.email}.txt")
                    }
                },
                onPromoteBlank = {
                    if (currentSession.isBlank) {
                        promoteTargetSession = currentSession
                    }
                },
                onChangeEmail = {
                    if (currentAccount != null) {
                        changeEmailTarget = currentAccount
                    }
                },
                onConfigureProxy = {
                    if (currentSession.isBlank) {
                        blankProxyTarget = currentSession
                    } else if (currentAccount != null) {
                        metaTarget = currentAccount
                    }
                },
                onCloseSession = {
                    if (currentSession.isBlank) blankProxyMap.remove(currentSession.email)
                    sessionPool.closeSession(currentSession.email, persist = !currentSession.isBlank)
                    activeSessionKey = null
                    poolTick++
                    if (currentAccount != null && !currentSession.isBlank) {
                        refreshSingleQuotaSilently(currentAccount)
                    }
                }
            )
        } else {
            // 引用 tick 保证状态点、分组统计与已开数实时更新
            val allStates = remember(accounts.toList(), quotas.toMap(), tick) {
                accounts.map { acc ->
                    val domains = StoreService.readCookieDomains(acc)
                    val siteStr = StoreService.effectiveSite(acc, cachedDomains = domains)
                    val siteEnum = AccountSite.parse(siteStr)
                    val apps = if (siteEnum == AccountSite.GOOGLE) {
                        StoreService.inferGoogleApps(acc, cachedDomains = domains)
                    } else {
                        emptyList()
                    }
                    val home = StoreService.resolveHomeUrl(acc, site = siteStr, cachedDomains = domains)
                    val exp = if (siteEnum == AccountSite.MUSE) {
                        val rtFile = AppPaths.ensureRuntimeCookie(acc)
                        StoreService.deviceExpiry(rtFile)?.first?.let { formatExpiryShort(it) }
                    } else null
                    AccountUiState(
                        account = acc,
                        site = siteEnum,
                        googleApps = apps,
                        resolvedHomeUrl = home,
                        quota = quotas[acc.email],
                        isActive = sessionPool.hasSession(acc.email),
                        loginOk = loginStatusMap[acc.email],
                        deviceExpiryText = exp,
                        hasDeviceId = siteEnum == AccountSite.MUSE && !StoreService.getSavedDeviceId(acc.email).isNullOrBlank()
                    )
                }
            }

            val groupCounts = remember(allStates) {
                val googleList = allStates.filter { it.site == AccountSite.GOOGLE }
                GroupCounts(
                    all = allStates.size,
                    muse = allStates.count { it.site == AccountSite.MUSE },
                    google = googleList.size,
                    mail = allStates.count { it.site == AccountSite.MAIL },
                    gemini = googleList.count { "gemini" in it.googleApps },
                    agy = googleList.count { "antigravity" in it.googleApps },
                    untagged = googleList.count { it.googleApps.isEmpty() }
                )
            }

            val sourceOptions = remember(allStates) {
                val map = linkedMapOf<String, Int>()
                var noneCount = 0
                for (st in allStates) {
                    val cb = st.account.createdBy?.trim().orEmpty()
                    if (cb.isEmpty()) {
                        noneCount++
                    } else {
                        map[cb] = (map[cb] ?: 0) + 1
                    }
                }
                val named = map.entries
                    .sortedBy { it.key.lowercase() }
                    .map { SourceOption(key = it.key, label = it.key, count = it.value) }
                if (noneCount > 0) {
                    named + SourceOption(key = SOURCE_NONE_KEY, label = "无来源", count = noneCount)
                } else {
                    named
                }
            }

            val effectiveSource = remember(selectedSource, sourceOptions) {
                val cur = selectedSource
                if (cur != null && sourceOptions.any { it.key == cur }) cur else null
            }

            LaunchedEffect(selectedSource, effectiveSource, accounts.size) {
                if (accounts.isNotEmpty() && selectedSource != null && effectiveSource == null) {
                    selectedSource = null
                    uiPrefs.edit().remove("source").apply()
                }
            }

            val filteredItems = remember(allStates, searchQuery, selectedGroup, selectedGoogleSub, effectiveSource, sortMode) {
                val q = searchQuery.trim().lowercase()
                val base = allStates.filter { st ->
                    val matchSearch = q.isEmpty() ||
                        st.account.email.lowercase().contains(q) ||
                        st.account.displayName.lowercase().contains(q)
                    val matchGroup = selectedGroup == null || st.site == selectedGroup
                    val matchSub = selectedGroup != AccountSite.GOOGLE || when (selectedGoogleSub) {
                        GoogleSubFilter.ALL -> true
                        GoogleSubFilter.GEMINI -> "gemini" in st.googleApps
                        GoogleSubFilter.ANTIGRAVITY -> "antigravity" in st.googleApps
                        GoogleSubFilter.UNTAGGED -> st.googleApps.isEmpty()
                    }
                    val cb = st.account.createdBy?.trim().orEmpty()
                    val matchSource = when (effectiveSource) {
                        null -> true
                        SOURCE_NONE_KEY -> cb.isEmpty()
                        else -> cb == effectiveSource
                    }
                    matchSearch && matchGroup && matchSub && matchSource
                }
                when (sortMode) {
                    AccountSortMode.MANUAL -> base
                    AccountSortMode.QUOTA_HIGH -> base.sortedWith(
                        compareByDescending<AccountUiState> { it.quota?.percent ?: -1 }
                            .thenBy { it.account.email.lowercase() }
                    )
                    AccountSortMode.RESET_SOON -> base.sortedWith(
                        compareBy<AccountUiState> {
                            if (it.site == AccountSite.MUSE || it.site == AccountSite.GOOGLE) {
                                it.quota?.weeklyResetDaysRemaining() ?: Int.MAX_VALUE
                            } else {
                                Int.MAX_VALUE
                            }
                        }.thenBy { it.account.email.lowercase() }
                    )
                    AccountSortMode.RECENT_USED -> base.sortedWith(
                        compareByDescending<AccountUiState> { it.account.lastUsed }
                            .thenBy { it.account.email.lowercase() }
                    )
                }
            }

            AccountListScreen(
                items = filteredItems,
                totalCount = accounts.size,
                activeCount = sessionPool.activeCount,
                groupCounts = groupCounts,
                sourceOptions = sourceOptions,
                selectedGroup = selectedGroup,
                selectedGoogleSub = selectedGoogleSub,
                selectedSource = effectiveSource,
                sortMode = sortMode,
                searchQuery = searchQuery,
                multiProfileSupported = sessionPool.multiProfileSupported,
                isRefreshingQuotas = isRefreshingQuotas,
                statusMessage = statusMessage,
                availableUpdateVersion = availableUpdate?.version,
                onCheckUpdate = {
                    val cached = availableUpdate
                    if (cached != null) {
                        updateDialogState = UpdateDialogState.Available(cached)
                    } else {
                        checkForUpdates(silent = false)
                    }
                },
                onSelectGroup = { next ->
                    selectedGroup = next
                    val editor = uiPrefs.edit()
                    if (next != null) editor.putString("group", next.raw) else editor.remove("group")
                    if (next != AccountSite.GOOGLE) {
                        selectedGoogleSub = GoogleSubFilter.ALL
                        editor.putString("google_sub", GoogleSubFilter.ALL.name)
                    }
                    editor.apply()
                },
                onSelectGoogleSub = { next ->
                    selectedGoogleSub = next
                    uiPrefs.edit().putString("google_sub", next.name).apply()
                },
                onSelectSource = { next ->
                    selectedSource = next
                    val editor = uiPrefs.edit()
                    if (!next.isNullOrBlank()) editor.putString("source", next) else editor.remove("source")
                    editor.apply()
                },
                onSelectSortMode = { next ->
                    sortMode = next
                    uiPrefs.edit().putString("sort_mode", next.name).apply()
                },
                onSearchChange = { searchQuery = it },
                onOpenAccount = { acc ->
                    applyWebViewProxy(acc.proxy)
                    val s = sessionPool.openAccount(acc)
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    if (idx >= 0) {
                        accounts[idx] = acc.copy(lastUsed = System.currentTimeMillis() / 1000L)
                        saveAccounts()
                    }
                    activeSessionKey = s.email
                },
                onOpenBlank = {
                    applyWebViewProxy("")
                    val s = sessionPool.openBlank()
                    activeSessionKey = s.email
                },
                onOpenImport = { showImportDialog = true },
                onOpenSync = {
                    webDavConfig = WebDavConfig.load(this@MainActivity)
                    webDavStatus = ""
                    webDavIsError = false
                    showWebDavDialog = true
                },
                onOpenSettings = { showSettingsDialog = true },
                onRefreshAccounts = { refreshAccountsStatus() },
                onRefreshSingleQuota = { refreshSingleQuota(it) },
                onResetAccount = { resetTarget = it },
                onExportCookie = { acc ->
                    exportTarget = acc
                    exportFileLauncher.launch("${acc.email}.txt")
                },
                onEditMeta = { metaTarget = it },
                onRenameAccount = { renameTarget = it },
                onChangeEmail = { changeEmailTarget = it },
                onDeleteAccount = { deleteTarget = it },
                onMoveAccount = { acc, delta ->
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    val target = idx + delta
                    if (idx >= 0 && target in accounts.indices) {
                        Collections.swap(accounts, idx, target)
                        saveAccounts()
                        StoreService.saveOrderUpdatedAt()
                    }
                }
            )
        }

        // 隔离弹窗层（支持嵌套弹窗，显示栈顶）
        val topPopup = popupStack.lastOrNull()
        if (topPopup != null) {
            PopupDialog(
                popup = topPopup,
                onCopyUrl = { copyToClipboard(it) },
                onDismiss = {
                    val owner = activeSessionKey?.let { sessionPool.getSession(it) }
                    if (owner != null) {
                        owner.closePopup(topPopup)
                    } else {
                        popupStack.remove(topPopup)
                        topPopup.dispose()
                    }
                }
            )
        }

        if (showImportDialog) {
            ImportDialog(
                onDismiss = { showImportDialog = false },
                onPickFile = {
                    runCatching {
                        openFileLauncher.launch(arrayOf("text/plain", "application/json", "*/*"))
                    }.onFailure { err ->
                        Toast.makeText(
                            this@MainActivity,
                            "无法打开文件选择器：${err.message ?: "未找到可用应用"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onImportPaste = { emailHint, raw -> importFromText(emailHint, raw) }
            )
        }

        metaTarget?.let { acc ->
            val domains = StoreService.readCookieDomains(acc)
            val initSite = AccountSite.parse(StoreService.effectiveSite(acc, cachedDomains = domains))
            val initApps = if (initSite == AccountSite.GOOGLE) StoreService.inferGoogleApps(acc, cachedDomains = domains) else emptyList()
            AccountMetaDialog(
                email = acc.email,
                initialSite = initSite,
                initialGoogleApps = initApps,
                initialHomeUrl = acc.homeUrl,
                initialCreatedBy = acc.createdBy.orEmpty(),
                initialProxy = acc.proxy,
                onDismiss = { metaTarget = null },
                onConfirm = { newSite, newApps, newHomeUrl, newCreatedBy, newProxy ->
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    if (idx >= 0) {
                        val normalizedHome = if (newHomeUrl.isNotBlank() && !newHomeUrl.contains("://")) {
                            "https://$newHomeUrl"
                        } else {
                            newHomeUrl
                        }
                        accounts[idx] = acc.copy(
                            site = newSite.raw,
                            googleApps = if (newSite == AccountSite.GOOGLE) newApps else emptyList(),
                            hasExplicitApps = newSite == AccountSite.GOOGLE,
                            homeUrl = normalizedHome,
                            createdBy = newCreatedBy.takeIf { it.isNotBlank() },
                            proxy = newProxy.trim(),
                            updatedAt = System.currentTimeMillis() / 1000L
                        )
                        saveAccounts()
                        poolTick++
                        if (activeSessionKey == acc.email) {
                            applyWebViewProxy(newProxy.trim())
                            sessionPool.getSession(acc.email)?.reload()
                        }
                        statusMessage = "已更新「${acc.displayName}」设置"
                    }
                    metaTarget = null
                }
            )
        }

        blankProxyTarget?.let { blankSession ->
            BlankProxyDialog(
                initialProxy = blankProxyMap[blankSession.email].orEmpty(),
                onDismiss = { blankProxyTarget = null },
                onConfirm = { newProxy ->
                    val cleaned = newProxy.trim()
                    if (cleaned.isEmpty()) {
                        blankProxyMap.remove(blankSession.email)
                    } else {
                        blankProxyMap[blankSession.email] = cleaned
                    }
                    if (activeSessionKey == blankSession.email) {
                        applyWebViewProxy(cleaned)
                        blankSession.reload()
                    }
                    statusMessage = if (cleaned.isEmpty()) "空白页已切回手机网络" else "已应用空白页代理：$cleaned"
                    blankProxyTarget = null
                }
            )
        }

        renameTarget?.let { acc ->
            RenameDialog(
                email = acc.email,
                currentName = acc.name.orEmpty(),
                onDismiss = { renameTarget = null },
                onConfirm = { newName ->
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    if (idx >= 0) {
                        accounts[idx] = acc.copy(
                            name = newName.takeIf { it.isNotBlank() },
                            updatedAt = System.currentTimeMillis() / 1000L
                        )
                        saveAccounts()
                    }
                    renameTarget = null
                }
            )
        }

        changeEmailTarget?.let { acc ->
            ChangeEmailDialog(
                currentEmail = acc.email,
                existingEmails = accounts.map { it.email }.toSet(),
                onDismiss = { changeEmailTarget = null },
                onConfirm = { newEmail ->
                    changeEmailTarget = null
                    val oldEmail = acc.email
                    if (oldEmail == newEmail) return@ChangeEmailDialog
                    val live = sessionPool.getSession(oldEmail)
                    val wasOpen = live != null
                    val resumeUrl = live?.currentUrl?.trim()?.takeIf {
                        it.startsWith("http://", ignoreCase = true) ||
                            it.startsWith("https://", ignoreCase = true)
                    } ?: StoreService.resolveHomeUrl(acc)
                    val finishRename: (List<ai.muse.switcher.data.CookieItem>?, String?) -> Unit = { liveCookies, lsJson ->
                        val oldImp = AppPaths.importedCookieFile(oldEmail)
                        val newImp = AppPaths.importedCookieFile(newEmail)
                        val oldRt = AppPaths.runtimeCookieFile(oldEmail)
                        val newRt = AppPaths.runtimeCookieFile(newEmail)
                        var newSecret = acc.secret

                        if (acc.type == "cookie") {
                            if (oldImp.exists()) {
                                oldImp.copyTo(newImp, overwrite = true)
                            } else if (!liveCookies.isNullOrEmpty()) {
                                StoreService.saveCookies(newImp, liveCookies)
                            }
                            if (!liveCookies.isNullOrEmpty()) {
                                StoreService.saveCookies(newRt, liveCookies)
                            } else if (oldRt.exists()) {
                                oldRt.copyTo(newRt, overwrite = true)
                            } else if (newImp.exists()) {
                                newImp.copyTo(newRt, overwrite = true)
                            }
                            if (acc.secret == oldImp.absolutePath || acc.secret.isBlank()) {
                                newSecret = newImp.absolutePath
                            }
                        }

                        if (!lsJson.isNullOrBlank()) {
                            StoreService.saveLocalStorageJson(newEmail, lsJson)
                        } else {
                            val oldLs = AppPaths.localStorageFile(oldEmail)
                            if (oldLs.exists()) oldLs.copyTo(AppPaths.localStorageFile(newEmail), overwrite = true)
                        }

                        sessionPool.deleteProfileData(oldEmail)
                        val nowSec = System.currentTimeMillis() / 1000L
                        StoreService.recordDeleted(oldEmail, nowSec)
                        StoreService.clearDeleted(newEmail)
                        val updated = acc.copy(email = newEmail, secret = newSecret, updatedAt = nowSec)
                        val idx = accounts.indexOfFirst { it.email == oldEmail }
                        if (idx >= 0) {
                            accounts[idx] = updated
                            saveAccounts()
                        }
                        quotas.remove(oldEmail)?.let {
                            quotas[newEmail] = it
                            QuotaService.saveCached(quotas.toMap())
                        }
                        loginStatusMap.remove(oldEmail)
                        if (wasOpen && acc.type == "cookie") {
                            val reopened = sessionPool.openAccount(updated, initialUrl = resumeUrl)
                            activeSessionKey = reopened.email
                        } else if (activeSessionKey == oldEmail) {
                            activeSessionKey = null
                        }
                        poolTick++
                        statusMessage = "已将邮箱修改为 $newEmail"
                        Toast.makeText(this@MainActivity, "已将邮箱修改为 $newEmail", Toast.LENGTH_SHORT).show()
                    }

                    if (live != null) {
                        val liveCookies = live.exportCookies()
                        live.captureLocalStorageIfMuse { lsJson ->
                            finishRename(liveCookies, lsJson)
                        }
                    } else {
                        finishRename(null, null)
                    }
                }
            )
        }

        promoteTargetSession?.let { blankSession ->
            PromoteBlankDialog(
                existingEmails = accounts.map { it.email }.toSet(),
                onDismiss = { promoteTargetSession = null },
                onConfirm = { newEmail, customName ->
                    promoteTargetSession = null
                    val cookies = blankSession.exportCookies()
                    val cur = blankSession.currentUrl.trim()
                    val resumeUrl = if (
                        cur.startsWith("http://", ignoreCase = true) ||
                        cur.startsWith("https://", ignoreCase = true)
                    ) cur else IsolatedSession.MUSE_URL
                    blankSession.captureLocalStorageIfMuse { lsJson ->
                        val impFile = AppPaths.importedCookieFile(newEmail)
                        val rtFile = AppPaths.runtimeCookieFile(newEmail)
                        StoreService.saveCookies(impFile, cookies)
                        StoreService.saveCookies(rtFile, cookies)
                        if (!lsJson.isNullOrBlank()) {
                            StoreService.saveLocalStorageJson(newEmail, lsJson)
                        }
                        val nowSec = System.currentTimeMillis() / 1000L
                        StoreService.clearDeleted(newEmail)
                        val carriedProxy = blankProxyMap.remove(blankSession.email).orEmpty()
                        val newAcc = Account(
                            email = newEmail,
                            type = "cookie",
                            secret = impFile.absolutePath,
                            lastUsed = nowSec,
                            updatedAt = nowSec,
                            name = customName.takeIf { it.isNotBlank() },
                            createdBy = WebDavConfig.load(this@MainActivity).effectiveDeviceName,
                            proxy = carriedProxy
                        )
                        accounts.add(newAcc)
                        saveAccounts()
                        sessionPool.closeSession(blankSession.email, persist = false)
                        val opened = sessionPool.openAccount(newAcc, initialUrl = resumeUrl)
                        activeSessionKey = opened.email
                        statusMessage = "已转为正式账号 $newEmail（${cookies.size} 条 Cookie）"
                        Toast.makeText(
                            this@MainActivity,
                            "已转为正式账号 $newEmail（${cookies.size} 条 Cookie）",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }

        resetTarget?.let { acc ->
            ConfirmActionDialog(
                title = "清空重登",
                message = "确定要清空「${acc.displayName}」的本地会话 Cookie 与缓存，并重新注入初始 Cookie 吗？\n\n设备 ID（hatch:debug:device-id）与设备凭证 Cookie（datr、hatch_native_auth_device、__Host-hatch_one_tap、ig_did）将被保留。",
                confirmText = "清空重登",
                isDestructive = false,
                onDismiss = { resetTarget = null },
                onConfirm = {
                    resetTarget = null
                    sessionPool.resetAccount(acc)
                    loginStatusMap.remove(acc.email)
                    val s = sessionPool.openAccount(acc)
                    activeSessionKey = s.email
                }
            )
        }

        deleteTarget?.let { acc ->
            ConfirmActionDialog(
                title = "删除账号",
                message = "确定删除「${acc.displayName}」及其本地隔离 Profile 数据吗？此操作不可撤销。",
                confirmText = "删除",
                isDestructive = true,
                onDismiss = { deleteTarget = null },
                onConfirm = {
                    deleteTarget = null
                    if (activeSessionKey == acc.email) activeSessionKey = null
                    sessionPool.deleteProfileData(acc.email)
                    StoreService.recordDeleted(acc.email)
                    accounts.removeAll { it.email == acc.email }
                    quotas.remove(acc.email)
                    loginStatusMap.remove(acc.email)
                    saveAccounts()
                    QuotaService.saveCached(quotas.toMap())
                    statusMessage = "已删除 ${acc.displayName}"
                }
            )
        }

        if (showWebDavDialog) {
            val missingCount = accounts.count { it.type != "blank" && it.createdBy.isNullOrBlank() }
            WebDavSyncDialog(
                initialConfig = webDavConfig,
                missingCreatedByCount = missingCount,
                isWorking = webDavWorking,
                statusText = webDavStatus,
                isError = webDavIsError,
                onSaveConfig = { next ->
                    webDavConfig = next
                    WebDavConfig.save(this@MainActivity, next)
                    webDavIsError = false
                    webDavStatus = "配置已保存在本机"
                },
                onBackfillCreatedBy = { devName ->
                    val nowSec = System.currentTimeMillis() / 1000L
                    var updatedCount = 0
                    for (i in accounts.indices) {
                        val a = accounts[i]
                        if (a.type != "blank" && a.createdBy.isNullOrBlank()) {
                            accounts[i] = a.copy(createdBy = devName, updatedAt = nowSec)
                            updatedCount++
                        }
                    }
                    if (updatedCount > 0) {
                        saveAccounts()
                        poolTick++
                        webDavIsError = false
                        webDavStatus = "已将 $updatedCount 个无来源老账号标记为「$devName」"
                        statusMessage = webDavStatus
                    }
                },
                onTest = { cfg ->
                    webDavWorking = true
                    webDavIsError = false
                    webDavStatus = "正在测试连接..."
                    scope.launch {
                        val res = WebDavSyncService.testConnection(cfg)
                        webDavWorking = false
                        res.onSuccess {
                            webDavIsError = false
                            webDavStatus = it
                        }.onFailure {
                            webDavIsError = true
                            webDavStatus = it.message ?: "连接失败"
                        }
                    }
                },
                onPull = { cfg ->
                    webDavWorking = true
                    webDavIsError = false
                    webDavStatus = "正在从 WebDAV 拉取..."
                    scope.launch {
                        val dlRes = WebDavSyncService.download(cfg)
                        if (dlRes.isFailure) {
                            webDavWorking = false
                            webDavIsError = true
                            webDavStatus = dlRes.exceptionOrNull()?.message ?: "下载失败"
                            return@launch
                        }
                        val blob = dlRes.getOrNull()
                        if (blob == null) {
                            webDavWorking = false
                            webDavIsError = true
                            webDavStatus = "远端尚无同步文件（请先在一台设备上点「推送合并」）"
                            return@launch
                        }
                        val mergeRes = runCatching {
                            withContext(Dispatchers.IO) {
                                val jsonBytes = MuseSyncCrypto.decrypt(blob, cfg.syncPassword)
                                val remote = JSONObject(String(jsonBytes, Charsets.UTF_8))
                                WebDavSyncService.mergeManifest(
                                    remote = remote,
                                    localAccounts = accounts.toList(),
                                    localConfig = appConfig,
                                    localQuotas = quotas.toMap(),
                                    applyRemoteOrderIfUntracked = true
                                )
                            }
                        }
                        webDavWorking = false
                        mergeRes.onSuccess { r ->
                            for (em in r.changedEmails) {
                                if (sessionPool.hasSession(em)) {
                                    sessionPool.closeSession(em, persist = false)
                                    if (activeSessionKey == em) activeSessionKey = null
                                }
                            }
                            accounts.clear()
                            accounts.addAll(r.accounts)
                            appConfig = r.config
                            keepAlive = r.config.keepAlive
                            quotas.clear()
                            quotas.putAll(r.quotas)
                            poolTick++
                            val updatedCfg = cfg.copy(lastSyncAt = r.lastSyncAt)
                            webDavConfig = updatedCfg
                            WebDavConfig.save(this@MainActivity, updatedCfg)
                            webDavIsError = false
                            webDavStatus = "拉取成功（${r.summary}）"
                            statusMessage = "同步完成：${r.summary}"
                        }.onFailure {
                            webDavIsError = true
                            webDavStatus = it.message ?: "拉取合并失败"
                        }
                    }
                },
                onPush = { cfg, forceOverwrite ->
                    webDavWorking = true
                    webDavIsError = false
                    webDavStatus = if (forceOverwrite) "正在覆盖上传..." else "正在保存 Cookie 并合并上传..."
                    sessionPool.persistAll()
                    scope.launch {
                        val pushRes = runCatching {
                            var prefix = "首次上传成功："
                            if (!forceOverwrite) {
                                val dlRes = WebDavSyncService.download(cfg)
                                val existingBlob = dlRes.getOrThrow()
                                if (existingBlob != null) {
                                    val r = withContext(Dispatchers.IO) {
                                        val jsonBytes = MuseSyncCrypto.decrypt(existingBlob, cfg.syncPassword)
                                        val remote = JSONObject(String(jsonBytes, Charsets.UTF_8))
                                        WebDavSyncService.mergeManifest(
                                            remote = remote,
                                            localAccounts = accounts.toList(),
                                            localConfig = appConfig,
                                            localQuotas = quotas.toMap()
                                        )
                                    }
                                    for (em in r.changedEmails) {
                                        if (sessionPool.hasSession(em)) {
                                            sessionPool.closeSession(em, persist = false)
                                            if (activeSessionKey == em) activeSessionKey = null
                                        }
                                    }
                                    accounts.clear()
                                    accounts.addAll(r.accounts)
                                    appConfig = r.config
                                    keepAlive = r.config.keepAlive
                                    quotas.clear()
                                    quotas.putAll(r.quotas)
                                    poolTick++
                                    prefix = "合并（${r.summary}）并"
                                }
                            } else {
                                prefix = "覆盖上传成功："
                            }
                            val (encrypted, count, exportedAt) = withContext(Dispatchers.IO) {
                                val manifest = WebDavSyncService.buildManifest(
                                    accounts = accounts.toList(),
                                    config = appConfig,
                                    quotas = quotas.toMap(),
                                    deviceName = cfg.effectiveDeviceName,
                                    bumpOrder = forceOverwrite
                                )
                                val raw = manifest.toString().toByteArray(Charsets.UTF_8)
                                val enc = MuseSyncCrypto.encrypt(raw, cfg.syncPassword)
                                Triple(enc, manifest.optJSONArray("accounts")?.length() ?: 0, manifest.optLong("exportedAt", System.currentTimeMillis() / 1000L))
                            }
                            WebDavSyncService.upload(cfg, encrypted).getOrThrow()
                            val kb = String.format(java.util.Locale.US, "%.1f KB", encrypted.size / 1024.0)
                            Pair("${prefix}已上传 $count 个账号（$kb）", exportedAt)
                        }
                        webDavWorking = false
                        pushRes.onSuccess { (msg, ts) ->
                            val updatedCfg = cfg.copy(lastSyncAt = ts)
                            webDavConfig = updatedCfg
                            WebDavConfig.save(this@MainActivity, updatedCfg)
                            webDavIsError = false
                            webDavStatus = msg
                            statusMessage = msg
                        }.onFailure {
                            webDavIsError = true
                            webDavStatus = it.message ?: "上传失败"
                        }
                    }
                },
                onDismiss = { showWebDavDialog = false }
            )
        }

        if (showSettingsDialog) {
            SettingsDialog(
                keepAlive = keepAlive,
                multiProfileSupported = sessionPool.multiProfileSupported,
                webViewVersionText = getWebViewVersionLabel(),
                isRefreshingQuotas = isRefreshingQuotas,
                onKeepAliveChange = { next ->
                    keepAlive = next
                    sessionPool.keepAlive = next
                    appConfig = appConfig.copy(keepAlive = next)
                    StoreService.saveConfig(appConfig)
                },
                onRefreshAllQuotas = { refreshAllQuotas() },
                onOpenLogs = {
                    showSettingsDialog = false
                    logText = AppPaths.readRecentLogs()
                    showLogsDialog = true
                },
                onDismiss = { showSettingsDialog = false }
            )
        }

        if (showLogsDialog) {
            LogViewerDialog(
                logText = logText,
                onClearLogs = {
                    AppPaths.clearLogs()
                    logText = "暂无日志"
                },
                onDismiss = { showLogsDialog = false }
            )
        }

        updateDialogState?.let { state ->
            UpdateDialog(
                state = state,
                onDismiss = {
                    updateDownloadJob?.cancel()
                    updateDialogState = null
                },
                onRetry = { checkForUpdates(silent = false) },
                onStartDownload = { startUpdateDownload(it) },
                onCancelDownload = {
                    updateDownloadJob?.cancel()
                    updateDownloadJob = null
                },
                onInstallApk = { info, file ->
                    val started = runCatching { AppUpdater.installApk(this@MainActivity, file) }.getOrDefault(false)
                    if (!started) {
                        updateDialogState = UpdateDialogState.ReadyToInstall(info, file, needPermissionHint = true)
                        Toast.makeText(this@MainActivity, "请先允许安装未知应用，返回后再点立即安装", Toast.LENGTH_LONG).show()
                    }
                }
            )
        }
    }
}
