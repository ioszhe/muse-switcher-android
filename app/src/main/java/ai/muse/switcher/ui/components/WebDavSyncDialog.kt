package ai.muse.switcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.muse.switcher.data.WebDavConfig
import ai.muse.switcher.ui.theme.MuseColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WebDavSyncDialog(
    initialConfig: WebDavConfig,
    missingCreatedByCount: Int = 0,
    isWorking: Boolean,
    statusText: String,
    isError: Boolean,
    onSaveConfig: (WebDavConfig) -> Unit,
    onBackfillCreatedBy: (String) -> Unit = {},
    onTest: (WebDavConfig) -> Unit,
    onPull: (WebDavConfig) -> Unit,
    onPush: (WebDavConfig, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var url by remember { mutableStateOf(initialConfig.url) }
    var username by remember { mutableStateOf(initialConfig.username) }
    var password by remember { mutableStateOf(initialConfig.password) }
    var remotePath by remember { mutableStateOf(initialConfig.remotePath.ifBlank { "MuseSwitcher/accounts.musesync" }) }
    var deviceName by remember { mutableStateOf(initialConfig.effectiveDeviceName) }
    var syncPassword by remember { mutableStateOf(initialConfig.syncPassword) }
    var showPasswords by remember { mutableStateOf(false) }
    var confirmOverwrite by remember { mutableStateOf(false) }

    val currentCfg = WebDavConfig(
        url = url.trim(),
        username = username.trim(),
        password = password,
        remotePath = remotePath.trim().ifBlank { "MuseSwitcher/accounts.musesync" },
        syncPassword = syncPassword,
        deviceName = deviceName.trim().ifEmpty { WebDavConfig.defaultDeviceName() },
        lastSyncAt = initialConfig.lastSyncAt
    )

    val lastTimeLabel = remember(initialConfig.lastSyncAt) {
        if (initialConfig.lastSyncAt <= 0L) "从未同步"
        else SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .format(Date(initialConfig.lastSyncAt * 1000L))
    }

    AlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        title = {
            Column {
                Text("WebDAV 账号同步", fontWeight = FontWeight.SemiBold)
                Text(
                    "与 Mac 共用 AES-256-GCM 加密包 · 上次：$lastTimeLabel",
                    fontSize = 11.sp,
                    color = MuseColors.TextMuted
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            url = "https://dav.jianguoyun.com/dav/"
                            if (remotePath.isBlank()) remotePath = "MuseSwitcher/accounts.musesync"
                        },
                        enabled = !isWorking
                    ) {
                        Text("填入坚果云模板", fontSize = 11.sp)
                    }
                }

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("WebDAV 地址", fontSize = 12.sp) },
                    placeholder = { Text("https://dav.jianguoyun.com/dav/", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("WebDAV 密码 / 应用密码", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = remotePath,
                    onValueChange = { remotePath = it },
                    label = { Text("远程文件路径", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("本机名称（记录账号创建来源）", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = syncPassword,
                    onValueChange = { syncPassword = it },
                    label = { Text("同步加密密码（两端一致，至少4位）", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isWorking,
                    visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = showPasswords,
                        onCheckedChange = { showPasswords = it },
                        enabled = !isWorking
                    )
                    Text("显示密码", fontSize = 12.sp, color = MuseColors.TextMuted)
                }

                if (missingCreatedByCount > 0) {
                    OutlinedButton(
                        onClick = {
                            onSaveConfig(currentCfg)
                            onBackfillCreatedBy(currentCfg.effectiveDeviceName)
                        },
                        enabled = !isWorking,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "将 $missingCreatedByCount 个无来源老账号标记为「${currentCfg.effectiveDeviceName}」",
                            fontSize = 11.sp
                        )
                    }
                }

                if (statusText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isError) Color(0x18DC2626) else MuseColors.AccentBlueSoft)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isWorking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MuseColors.AccentBlue
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                statusText,
                                fontSize = 11.sp,
                                color = if (isError) Color(0xFFB91C1C) else MuseColors.TextPrimary
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onSaveConfig(currentCfg)
                            onTest(currentCfg)
                        },
                        enabled = !isWorking && currentCfg.url.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("测试连接", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { onSaveConfig(currentCfg) },
                        enabled = !isWorking,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("保存配置", fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            onSaveConfig(currentCfg)
                            onPull(currentCfg)
                        },
                        enabled = !isWorking && currentCfg.isReady,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("拉取合并", fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            onSaveConfig(currentCfg)
                            onPush(currentCfg, false)
                        },
                        enabled = !isWorking && currentCfg.isReady,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("推送合并", fontSize = 12.sp)
                    }
                }

                TextButton(
                    onClick = { confirmOverwrite = true },
                    enabled = !isWorking && currentCfg.isReady,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("强制覆盖远端", fontSize = 11.sp, color = Color(0xFFB91C1C))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, enabled = !isWorking) {
                Text("关闭")
            }
        }
    )

    if (confirmOverwrite) {
        ConfirmActionDialog(
            title = "确认覆盖远端同步包？",
            message = "将直接用本机账号覆盖远端「${currentCfg.remotePath}」，不合并远端独有账号。",
            confirmText = "确认覆盖",
            isDestructive = true,
            onDismiss = { confirmOverwrite = false },
            onConfirm = {
                confirmOverwrite = false
                onSaveConfig(currentCfg)
                onPush(currentCfg, true)
            }
        )
    }
}
