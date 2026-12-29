package ai.muse.switcher.session

import android.content.Context
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.webkit.ProfileStore
import ai.muse.switcher.data.Account
import ai.muse.switcher.data.AppPaths
import ai.muse.switcher.data.StoreService

/**
 * 隔离会话池：管理 KeepAlive 账号 WebView 与空白隔离页。
 */
class SessionPool(
    private val context: Context,
    private val onStateChanged: () -> Unit,
    private val onLoginChecked: (String, Boolean) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onOpenPopup: (String, PopupSession) -> Unit,
    private val onClosePopup: (String, PopupSession) -> Unit,
    private val onFileChooser: (ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams?) -> Boolean = { _, _ -> false },
    private val onPermissionRequest: (PermissionRequest) -> Unit = { it.deny() }
) {
    val multiProfileSupported: Boolean = IsolatedSession.isMultiProfileSupported()

    private val sessions = LinkedHashMap<String, IsolatedSession>()
    private val lruOrder = mutableListOf<String>()
    private var blankSeq = 0

    var keepAlive: Int = 2
        set(value) {
            field = if (multiProfileSupported) value.coerceIn(1, 10) else 1
            evictIfNeeded()
        }

    val activeCount: Int get() = sessions.size

    fun hasSession(key: String): Boolean = sessions.containsKey(key)

    fun getSession(key: String): IsolatedSession? = sessions[key]

    fun openAccount(account: Account, initialUrl: String? = null): IsolatedSession {
        val existing = sessions[account.email]
        if (existing != null) {
            touch(account.email)
            if (!initialUrl.isNullOrBlank() && initialUrl != existing.currentUrl) {
                existing.navigate(initialUrl)
            }
            return existing
        }

        evictIfNeeded(reserveSlot = true)
        val site = StoreService.effectiveSite(account)
        val targetUrl = initialUrl?.takeIf { it.isNotBlank() }
            ?: StoreService.resolveHomeUrl(account, site)
        val rtFile = AppPaths.ensureRuntimeCookie(account)
        val session = IsolatedSession(
            context = context,
            email = account.email,
            accountLabel = account.displayName,
            cookieFile = rtFile,
            isBlank = false,
            site = site,
            initialUrl = targetUrl,
            multiProfileSupported = multiProfileSupported,
            onLoginChecked = { ok -> onLoginChecked(account.email, ok) },
            onStatus = onStatus,
            onError = onError,
            onOpenPopup = { popup -> onOpenPopup(account.email, popup) },
            onClosePopup = { popup -> onClosePopup(account.email, popup) },
            onFileChooser = onFileChooser,
            onPermissionRequest = onPermissionRequest
        )
        sessions[account.email] = session
        touch(account.email)
        session.startIfNeeded()
        onStateChanged()
        return session
    }

    fun openBlank(): IsolatedSession {
        blankSeq++
        val key = "__blank_$blankSeq"
        val label = "空白隔离页 #$blankSeq"
        evictIfNeeded(reserveSlot = true)
        val session = IsolatedSession(
            context = context,
            email = key,
            accountLabel = label,
            cookieFile = null,
            isBlank = true,
            multiProfileSupported = multiProfileSupported,
            onStatus = onStatus,
            onError = onError,
            onOpenPopup = { popup -> onOpenPopup(key, popup) },
            onClosePopup = { popup -> onClosePopup(key, popup) },
            onFileChooser = onFileChooser,
            onPermissionRequest = onPermissionRequest
        )
        sessions[key] = session
        touch(key)
        session.startIfNeeded()
        onStateChanged()
        return session
    }

    fun closeSession(key: String, persist: Boolean = true) {
        val s = sessions.remove(key) ?: return
        lruOrder.remove(key)
        s.dispose(persist = persist)
        onStateChanged()
    }

    fun resetAccount(account: Account) {
        // 先关闭活跃会话且不回写（防止把待清理的旧 Cookie 写回 runtime_cookies）
        closeSession(account.email, persist = false)
        // 重建 runtime_cookies 并保留设备 ID cookie + localStorage.json
        StoreService.resetRuntimeCookiePreservingDeviceIds(account)
        IsolatedSession.markPendingClear(account.email)
        onStatus("${account.displayName} 已标记清空重登（设备 ID 已保留）")
    }

    fun deleteProfileData(email: String) {
        closeSession(email, persist = false)
        if (multiProfileSupported) {
            runCatching {
                ProfileStore.getInstance().deleteProfile(AppPaths.profileName(email))
            }
        }
        AppPaths.removeAccountData(email)
    }

    fun persistAll() {
        for (s in sessions.values) {
            if (!s.isBlank) s.persistCookiesOnly()
        }
    }

    fun disposeAll(persist: Boolean = true) {
        for (s in sessions.values.toList()) {
            s.dispose(persist = persist)
        }
        sessions.clear()
        lruOrder.clear()
    }

    private fun touch(key: String) {
        lruOrder.remove(key)
        lruOrder.add(key)
    }

    private fun evictIfNeeded(reserveSlot: Boolean = false) {
        val limit = if (multiProfileSupported) keepAlive.coerceIn(1, 10) else 1
        val target = if (reserveSlot) (limit - 1).coerceAtLeast(0) else limit
        while (sessions.size > target && lruOrder.isNotEmpty()) {
            val oldest = lruOrder.removeAt(0)
            sessions.remove(oldest)?.dispose(persist = true)
        }
    }
}
