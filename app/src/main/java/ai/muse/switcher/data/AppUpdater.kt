package ai.muse.switcher.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import ai.muse.switcher.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class UpdateInfo(
    val version: String,
    val tagName: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val htmlUrl: String
)

object AppUpdater {
    private const val REPO = "ioszhe/muse-switcher-android"
    private const val LATEST_WEB_URL = "https://github.com/$REPO/releases/latest"
    private const val RELEASE_TAG_API_PREFIX = "https://api.github.com/repos/$REPO/releases/tags/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val noRedirectClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val metaClient = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    private fun parseVersionParts(raw: String): List<Int> {
        val core = normalizeVersion(raw).substringBefore("-").substringBefore("+")
        return core.split(".").map { seg -> seg.toIntOrNull() ?: 0 }
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val r = parseVersionParts(remote)
        val l = parseVersionParts(local)
        val n = maxOf(r.size, l.size)
        for (i in 0 until n) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    suspend fun checkLatest(): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            // 优先通过 GitHub Web 302 跳转获取最新 tag，避免 api.github.com 匿名 IP 限流 (HTTP 403)
            val webReq = Request.Builder()
                .url(LATEST_WEB_URL)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MuseSwitcher/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            val tag = noRedirectClient.newCall(webReq).execute().use { resp ->
                when (resp.code) {
                    in 300..399 -> {
                        val loc = resp.header("Location").orEmpty()
                        val marker = "/releases/tag/"
                        val idx = loc.indexOf(marker)
                        if (idx >= 0) {
                            loc.substring(idx + marker.length).substringBefore("?").substringBefore("#").trim()
                        } else {
                            ""
                        }
                    }
                    200 -> {
                        // 某些代理可能会跟随重定向，兜底从最终 URL 提取
                        val finalUrl = resp.request.url.toString()
                        val marker = "/releases/tag/"
                        val idx = finalUrl.indexOf(marker)
                        if (idx >= 0) finalUrl.substring(idx + marker.length).trim() else ""
                    }
                    else -> error("检查更新失败 (HTTP ${resp.code})")
                }
            }

            if (tag.isBlank()) error("未获取到最新版本号")
            val remoteVer = normalizeVersion(tag)
            if (!isNewerVersion(remoteVer, BuildConfig.VERSION_NAME)) {
                return@runCatching null
            }

            var apkUrl = "https://github.com/$REPO/releases/download/$tag/muse-switcher-android-$tag.apk"
            var apkSize = 0L
            var notes = "检测到新版本 $tag，点击「一键更新」直接下载安装。"
            val htmlUrl = "https://github.com/$REPO/releases/tag/$tag"

            // 可选：补充更新日志与文件大小（若 API 限流 403 或超时则静默忽略）
            runCatching {
                val metaReq = Request.Builder()
                    .url("$RELEASE_TAG_API_PREFIX$tag")
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MuseSwitcherAndroid/${BuildConfig.VERSION_NAME}")
                    .build()
                metaClient.newCall(metaReq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@use
                    val json = JSONObject(body)
                    val apiNotes = json.optString("body", "").trim()
                    if (apiNotes.isNotBlank()) notes = apiNotes
                    val assets = json.optJSONArray("assets")
                    if (assets != null) {
                        for (i in 0 until assets.length()) {
                            val a = assets.optJSONObject(i) ?: continue
                            val name = a.optString("name", "")
                            if (name.endsWith(".apk", ignoreCase = true)) {
                                val u = a.optString("browser_download_url", "")
                                if (u.isNotBlank()) apkUrl = u
                                apkSize = a.optLong("size", 0L)
                                break
                            }
                        }
                    }
                }
            }

            UpdateInfo(
                version = remoteVer,
                tagName = tag,
                notes = notes,
                apkUrl = apkUrl,
                apkSize = apkSize,
                htmlUrl = htmlUrl
            )
        }
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates")
            if (!dir.exists()) dir.mkdirs()
            dir.listFiles()?.forEach { old ->
                if (old.isFile) runCatching { old.delete() }
            }

            val safeTag = info.tagName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val finalFile = File(dir, "muse-switcher-android-$safeTag.apk")
            val partFile = File(dir, "${finalFile.name}.part")

            val req = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", "MuseSwitcherAndroid/${BuildConfig.VERSION_NAME}")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("下载失败 (HTTP ${resp.code})")
                }
                val body = resp.body ?: error("安装包内容为空")
                val total = body.contentLength().takeIf { it > 0L } ?: info.apkSize
                var downloaded = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read < 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    withContext(Dispatchers.Main) { onProgress(pct) }
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
            withContext(Dispatchers.Main) { onProgress(100) }
            finalFile
        }
    }

    /**
     * 拉起系统安装器；若缺少「安装未知应用」权限则跳转授权页并返回 false。
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }

        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
        return true
    }
}
