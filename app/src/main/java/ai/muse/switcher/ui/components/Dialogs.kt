package ai.muse.switcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.muse.switcher.data.AccountSite
import ai.muse.switcher.ui.theme.MuseColors

@Composable
fun ImportDialog(
    onDismiss: () -> Unit,
    onPickFile: () -> Unit,
    onImportPaste: (emailHint: String, rawText: String) -> Unit
) {
    var emailHint by remember { mutableStateOf("") }
    var rawText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入账号 / Cookie", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onPickFile,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("选择 .txt / .json 文件导入")
                }

                Text(
                    "或直接粘贴 Cookie JSON 数组 / 账号行（支持 邮箱----链接、邮箱----密码----client_id----refresh_token）：",
                    fontSize = 12.sp,
                    color = MuseColors.TextMuted
                )

                OutlinedTextField(
                    value = emailHint,
                    onValueChange = { emailHint = it },
                    label = { Text("账号邮箱/标识（粘贴纯 Cookie JSON 时必填）", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("粘贴 Cookie JSON 或账号行", fontSize = 12.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    maxLines = 10
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onImportPaste(emailHint.trim(), rawText.trim()) },
                enabled = rawText.isNotBlank()
            ) {
                Text("导入粘贴内容")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
@Composable
fun RenameDialog(
    email: String,
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(currentName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改备注名", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(email, fontSize = 12.sp, color = MuseColors.TextMuted)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("备注名（留空则显示邮箱）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name.trim()) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
@Composable
fun PromoteBlankDialog(
    existingEmails: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (email: String, customName: String) -> Unit
) {
    var email by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("改邮箱并转为正式账号", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "将当前空白隔离页的 Cookie 与 localStorage（muse.ai）保存为正式持久化账号，后续自动落盘到 imported_cookies/ 与 runtime_cookies/。",
                    fontSize = 12.sp,
                    color = MuseColors.TextMuted
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        errorMsg = null
                    },
                    label = { Text("邮箱 / 账号标识") },
                    placeholder = { Text("例如 user@example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("备注名（可选，留空显示邮箱）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg!!, fontSize = 12.sp, color = MuseColors.StatusRed)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = email.trim()
                    when {
                        trimmed.isEmpty() -> errorMsg = "邮箱 / 账号标识不能为空"
                        existingEmails.any { it.equals(trimmed, ignoreCase = true) } ->
                            errorMsg = "邮箱已存在：$trimmed"
                        else -> onConfirm(trimmed, name.trim())
                    }
                },
                enabled = email.isNotBlank()
            ) {
                Text("保存并转换")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
@Composable
fun ChangeEmailDialog(
    currentEmail: String,
    existingEmails: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var email by remember { mutableStateOf(currentEmail) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改邮箱（账号标识）", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "将同步迁移该账号的 Cookie 文件、localStorage（设备 ID）与额度缓存，并释放旧的隔离 Profile。",
                    fontSize = 12.sp,
                    color = MuseColors.TextMuted
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        errorMsg = null
                    },
                    label = { Text("新邮箱 / 账号标识") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!errorMsg.isNullOrBlank()) {
                    Text(errorMsg!!, fontSize = 12.sp, color = MuseColors.StatusRed)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = email.trim()
                    when {
                        trimmed.isEmpty() -> errorMsg = "邮箱 / 账号标识不能为空"
                        trimmed != currentEmail && existingEmails.any { it != currentEmail && it.equals(trimmed, ignoreCase = true) } ->
                            errorMsg = "邮箱已存在：$trimmed"
                        else -> onConfirm(trimmed)
                    }
                },
                enabled = email.isNotBlank()
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
@Composable
fun ConfirmActionDialog(
    title: String,
    message: String,
    confirmText: String,
    isDestructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = { Text(message, fontSize = 13.sp, color = MuseColors.TextPrimary) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (isDestructive) {
                    ButtonDefaults.buttonColors(containerColor = MuseColors.StatusRed)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MuseColors.AccentBlue)
                }
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
@Composable
fun SettingsDialog(
    keepAlive: Int,
    multiProfileSupported: Boolean,
    webViewVersionText: String,
    isRefreshingQuotas: Boolean,
    onKeepAliveChange: (Int) -> Unit,
    onRefreshAllQuotas: () -> Unit,
    onOpenLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置与诊断", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("同时保活会话数", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (multiProfileSupported) "最多 10 个独立 WebView Profile"
                            else "兼容模式下固定为 1",
                            fontSize = 11.sp,
                            color = MuseColors.TextMuted
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (keepAlive > 1) onKeepAliveChange(keepAlive - 1) },
                            enabled = multiProfileSupported && keepAlive > 1
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "减少")
                        }
                        Text(
                            "$keepAlive",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(24.dp)
                        )
                        IconButton(
                            onClick = { if (keepAlive < 10) onKeepAliveChange(keepAlive + 1) },
                            enabled = multiProfileSupported && keepAlive < 10
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "增加")
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (multiProfileSupported) MuseColors.StatusGreenSoft
                            else MuseColors.StatusAmberSoft
                        )
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            if (multiProfileSupported) "隔离引擎：多 Profile 并行隔离（已启用）"
                            else "隔离引擎：兼容单会话模式（建议更新系统 WebView）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (multiProfileSupported) MuseColors.StatusGreen else MuseColors.StatusAmber
                        )
                        Text(
                            "WebView：$webViewVersionText",
                            fontSize = 11.sp,
                            color = MuseColors.TextMuted
                        )
                    }
                }

                FilledTonalButton(
                    onClick = {
                        onRefreshAllQuotas()
                        onDismiss()
                    },
                    enabled = !isRefreshingQuotas,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isRefreshingQuotas) "正在批量刷新额度…" else "批量刷全部额度")
                }

                FilledTonalButton(
                    onClick = onOpenLogs,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("查看运行日志")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        }
    )
}

@Composable
fun LogViewerDialog(
    logText: String,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("运行日志", fontWeight = FontWeight.SemiBold) },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 380.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF111827))
                    .padding(10.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = logText,
                    color = Color(0xFFE5E7EB),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
        dismissButton = {
            TextButton(onClick = onClearLogs) {
                Text("清空日志", color = MuseColors.StatusRed)
            }
        }
    )
}

@Composable
fun AccountMetaDialog(
    email: String,
    initialSite: AccountSite,
    initialGoogleApps: List<String>,
    initialHomeUrl: String,
    initialCreatedBy: String,
    initialProxy: String = "",
    onDismiss: () -> Unit,
    onConfirm: (site: AccountSite, googleApps: List<String>, homeUrl: String, createdBy: String, proxy: String) -> Unit
) {
    var site by remember { mutableStateOf(initialSite) }
    var hasGemini by remember { mutableStateOf("gemini" in initialGoogleApps) }
    var hasAgy by remember { mutableStateOf("antigravity" in initialGoogleApps) }
    var homeUrl by remember { mutableStateOf(initialHomeUrl) }
    var createdBy by remember { mutableStateOf(initialCreatedBy) }
    var proxy by remember { mutableStateOf(initialProxy) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("分组与来源", fontWeight = FontWeight.SemiBold)
                Text(email, fontSize = 11.sp, color = MuseColors.TextMuted)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("账号分组", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MuseColors.TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (opt in AccountSite.entries) {
                        val color = when (opt) {
                            AccountSite.MUSE -> MuseColors.SiteMuse
                            AccountSite.GOOGLE -> MuseColors.SiteGoogle
                            AccountSite.MAIL -> MuseColors.SiteMail
                        }
                        val bg = when (opt) {
                            AccountSite.MUSE -> MuseColors.SiteMuseSoft
                            AccountSite.GOOGLE -> MuseColors.SiteGoogleSoft
                            AccountSite.MAIL -> MuseColors.SiteMailSoft
                        }
                        FilterChip(
                            selected = site == opt,
                            onClick = { site = opt },
                            label = { Text(opt.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = bg,
                                selectedLabelColor = color
                            )
                        )
                    }
                }

                if (site == AccountSite.GOOGLE) {
                    Text("Google 细分标签（可多选）", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MuseColors.TextPrimary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = hasGemini,
                            onClick = { hasGemini = !hasGemini },
                            label = { Text("Gemini", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MuseColors.SiteGoogleSoft,
                                selectedLabelColor = MuseColors.SiteGoogle
                            )
                        )
                        FilterChip(
                            selected = hasAgy,
                            onClick = { hasAgy = !hasAgy },
                            label = { Text("AGY", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MuseColors.SiteAgySoft,
                                selectedLabelColor = MuseColors.SiteAgy
                            )
                        )
                    }
                }

                OutlinedTextField(
                    value = homeUrl,
                    onValueChange = { homeUrl = it },
                    label = { Text("默认打开网址（留空自动识别）", fontSize = 12.sp) },
                    placeholder = {
                        Text(
                            when (site) {
                                AccountSite.MUSE -> "https://muse.ai/"
                                AccountSite.GOOGLE -> "https://gemini.google.com/app"
                                AccountSite.MAIL -> "如 https://mail.163.com/"
                            },
                            fontSize = 12.sp
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = createdBy,
                    onValueChange = { createdBy = it },
                    label = { Text("创建来源（设备名，可手动修改）", fontSize = 12.sp) },
                    placeholder = { Text("如 Mac mini / MacBook / Pixel", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = proxy,
                    onValueChange = { proxy = it },
                    label = { Text("代理（可选，随账号同步）", fontSize = 12.sp) },
                    placeholder = { Text("http://host:port 或 socks5://...", fontSize = 12.sp) },
                    supportingText = {
                        Text(
                            "仅支持无鉴权 http/https/socks5；Android 端 WebView 代理为应用级全局切换，打开账号时自动应用",
                            fontSize = 10.sp,
                            color = MuseColors.TextMuted
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val apps = if (site == AccountSite.GOOGLE) {
                        buildList {
                            if (hasGemini) add("gemini")
                            if (hasAgy) add("antigravity")
                        }
                    } else {
                        emptyList()
                    }
                    onConfirm(site, apps, homeUrl.trim(), createdBy.trim().take(60), proxy.trim().take(300))
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
fun BlankProxyDialog(
    initialProxy: String,
    onDismiss: () -> Unit,
    onConfirm: (proxy: String) -> Unit
) {
    var proxy by remember { mutableStateOf(initialProxy) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MuseColors.Surface,
        title = {
            Text("空白页代理设置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Android 端 WebView 代理为应用级全局切换，仅支持无鉴权 http / https / socks5（留空跟随手机网络）。",
                    fontSize = 12.sp,
                    color = MuseColors.TextSecondary
                )
                OutlinedTextField(
                    value = proxy,
                    onValueChange = { proxy = it },
                    label = { Text("代理地址（可选）", fontSize = 12.sp) },
                    placeholder = { Text("http://127.0.0.1:7890 或 socks5://...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (proxy.isNotBlank()) {
                    TextButton(
                        onClick = { proxy = "" },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("清空（跟随手机网络）", color = MuseColors.StatusRed, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(proxy.trim().take(300)) }) {
                Text("应用")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
