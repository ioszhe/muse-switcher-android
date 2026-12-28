package ai.muse.switcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import ai.muse.switcher.data.Account
import ai.muse.switcher.data.AppConfig
import ai.muse.switcher.data.AppPaths
import ai.muse.switcher.data.QuotaInfo
import ai.muse.switcher.data.QuotaService
import ai.muse.switcher.data.StoreService
import ai.muse.switcher.session.IsolatedSession
import ai.muse.switcher.session.PopupSession
import ai.muse.switcher.session.SessionPool
import ai.muse.switcher.ui.components.ChangeEmailDialog
import ai.muse.switcher.ui.components.ConfirmActionDialog
import ai.muse.switcher.ui.components.ImportDialog
import ai.muse.switcher.ui.components.LogViewerDialog
import ai.muse.switcher.ui.components.PromoteBlankDialog
import ai.muse.switcher.ui.components.RenameDialog
import ai.muse.switcher.ui.components.SettingsDialog
import ai.muse.switcher.ui.screens.AccountListScreen
import ai.muse.switcher.ui.screens.AccountUiState
import ai.muse.switcher.ui.screens.BrowserScreen
import ai.muse.switcher.ui.screens.PopupDialog
import ai.muse.switcher.ui.screens.formatExpiryShort
import ai.muse.switcher.ui.theme.MuseSwitcherTheme
import kotlinx.coroutines.launch
import java.util.Collections

class MainActivity : ComponentActivity() {
    private lateinit var sessionPool: SessionPool
    private var poolTick by mutableIntStateOf(0)
    private val loginStatusMap = mutableStateMapOf<String, Boolean>()
    private val popupStack = mutableStateListOf<PopupSession>()
    private var statusMessage by mutableStateOf("就绪")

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
        var searchQuery by remember { mutableStateOf("") }
        var activeSessionKey by remember { mutableStateOf<String?>(null) }
        var isRefreshingQuotas by remember { mutableStateOf(false) }

        var showImportDialog by remember { mutableStateOf(false) }
        var showSettingsDialog by remember { mutableStateOf(false) }
        var showLogsDialog by remember { mutableStateOf(false) }
        var logText by remember { mutableStateOf("") }
        var renameTarget by remember { mutableStateOf<Account?>(null) }
        var changeEmailTarget by remember { mutableStateOf<Account?>(null) }
        var promoteTargetSession by remember { mutableStateOf<IsolatedSession?>(null) }
        var resetTarget by remember { mutableStateOf<Account?>(null) }
        var deleteTarget by remember { mutableStateOf<Account?>(null) }
        var exportTarget by remember { mutableStateOf<Account?>(null) }
        var exportTargetSession by remember { mutableStateOf<IsolatedSession?>(null) }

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

            val idx = accounts.indexOfFirst { it.email.equals(cleanEmail, ignoreCase = true) }
            if (idx >= 0) {
                accounts[idx] = accounts[idx].copy(type = "cookie", secret = impFile.absolutePath)
            } else {
                accounts.add(Account(email = cleanEmail, type = "cookie", secret = impFile.absolutePath))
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
                activeSessionKey = null
            }
        }

        if (currentSession != null) {
            val currentAccount = accounts.firstOrNull { it.email == currentSession.email }
            BrowserScreen(
                session = currentSession,
                onBackToList = {
                    currentSession.autoPersist()
                    activeSessionKey = null
                    poolTick++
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
                onCloseSession = {
                    sessionPool.closeSession(currentSession.email, persist = !currentSession.isBlank)
                    activeSessionKey = null
                }
            )
        } else {
            // 引用 tick 保证状态点与已开数实时更新
            val filteredItems = remember(accounts.toList(), quotas.toMap(), searchQuery, tick) {
                val q = searchQuery.trim().lowercase()
                accounts
                    .filter {
                        q.isEmpty() ||
                            it.email.lowercase().contains(q) ||
                            it.displayName.lowercase().contains(q)
                    }
                    .map { acc ->
                        val rtFile = AppPaths.ensureRuntimeCookie(acc)
                        val exp = StoreService.deviceExpiry(rtFile)?.first?.let { formatExpiryShort(it) }
                        AccountUiState(
                            account = acc,
                            quota = quotas[acc.email],
                            isActive = sessionPool.hasSession(acc.email),
                            loginOk = loginStatusMap[acc.email],
                            deviceExpiryText = exp,
                            hasDeviceId = !StoreService.getSavedDeviceId(acc.email).isNullOrBlank()
                        )
                    }
            }

            AccountListScreen(
                items = filteredItems,
                totalCount = accounts.size,
                activeCount = sessionPool.activeCount,
                searchQuery = searchQuery,
                multiProfileSupported = sessionPool.multiProfileSupported,
                isRefreshingQuotas = isRefreshingQuotas,
                statusMessage = statusMessage,
                onSearchChange = { searchQuery = it },
                onOpenAccount = { acc ->
                    val s = sessionPool.openAccount(acc)
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    if (idx >= 0) {
                        accounts[idx] = acc.copy(lastUsed = System.currentTimeMillis() / 1000L)
                        saveAccounts()
                    }
                    activeSessionKey = s.email
                },
                onOpenBlank = {
                    val s = sessionPool.openBlank()
                    activeSessionKey = s.email
                },
                onOpenImport = { showImportDialog = true },
                onOpenSettings = { showSettingsDialog = true },
                onRefreshAccounts = { refreshAccountsStatus() },
                onRefreshSingleQuota = { refreshSingleQuota(it) },
                onResetAccount = { resetTarget = it },
                onExportCookie = { acc ->
                    exportTarget = acc
                    exportFileLauncher.launch("${acc.email}.txt")
                },
                onRenameAccount = { renameTarget = it },
                onChangeEmail = { changeEmailTarget = it },
                onDeleteAccount = { deleteTarget = it },
                onMoveAccount = { acc, delta ->
                    val idx = accounts.indexOfFirst { it.email == acc.email }
                    val target = idx + delta
                    if (idx >= 0 && target in accounts.indices) {
                        Collections.swap(accounts, idx, target)
                        saveAccounts()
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
                    openFileLauncher.launch(arrayOf("text/plain", "application/json", "*/*"))
                },
                onImportPaste = { emailHint, raw -> importFromText(emailHint, raw) }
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
                        accounts[idx] = acc.copy(name = newName.takeIf { it.isNotBlank() })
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
                    } ?: IsolatedSession.MUSE_URL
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
                        val updated = acc.copy(email = newEmail, secret = newSecret)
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
                        val newAcc = Account(
                            email = newEmail,
                            type = "cookie",
                            secret = impFile.absolutePath,
                            lastUsed = System.currentTimeMillis() / 1000L,
                            name = customName.takeIf { it.isNotBlank() }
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
                    accounts.removeAll { it.email == acc.email }
                    quotas.remove(acc.email)
                    loginStatusMap.remove(acc.email)
                    saveAccounts()
                    QuotaService.saveCached(quotas.toMap())
                    statusMessage = "已删除 ${acc.displayName}"
                }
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
                    StoreService.saveConfig(AppConfig(keepAlive = next))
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
    }
}
