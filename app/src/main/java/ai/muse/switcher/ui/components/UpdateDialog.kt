package ai.muse.switcher.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.muse.switcher.BuildConfig
import ai.muse.switcher.data.UpdateInfo
import ai.muse.switcher.ui.theme.MuseColors
import java.io.File
import java.util.Locale

sealed class UpdateDialogState {
    data object Checking : UpdateDialogState()
    data object UpToDate : UpdateDialogState()
    data class Available(val info: UpdateInfo) : UpdateDialogState()
    data class Downloading(val info: UpdateInfo, val progress: Int) : UpdateDialogState()
    data class ReadyToInstall(val info: UpdateInfo, val apkFile: File, val needPermissionHint: Boolean = false) : UpdateDialogState()
    data class Error(val message: String) : UpdateDialogState()
}

@Composable
fun UpdateDialog(
    state: UpdateDialogState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onStartDownload: (UpdateInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallApk: (UpdateInfo, File) -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (state !is UpdateDialogState.Downloading) onDismiss()
        },
        title = {
            Text(
                when (state) {
                    is UpdateDialogState.Checking -> "检查更新"
                    is UpdateDialogState.UpToDate -> "已是最新版本"
                    is UpdateDialogState.Available -> "发现新版本 v${state.info.version}"
                    is UpdateDialogState.Downloading -> "正在下载 v${state.info.version}"
                    is UpdateDialogState.ReadyToInstall -> "安装包已就绪"
                    is UpdateDialogState.Error -> "检查 / 下载失败"
                },
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp
            )
        },
        text = {
            when (state) {
                is UpdateDialogState.Checking -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MuseColors.AccentBlue
                        )
                        Text(
                            "正在从 GitHub 获取最新版本（当前 v${BuildConfig.VERSION_NAME}）…",
                            fontSize = 13.sp,
                            color = MuseColors.TextSecondary
                        )
                    }
                }
                is UpdateDialogState.UpToDate -> {
                    Text(
                        "当前版本 v${BuildConfig.VERSION_NAME} 已是最新版本。",
                        fontSize = 13.sp,
                        color = MuseColors.TextSecondary
                    )
                }
                is UpdateDialogState.Available -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val sizeText = if (state.info.apkSize > 0L) {
                            String.format(Locale.US, " · %.1f MB", state.info.apkSize / (1024f * 1024f))
                        } else {
                            ""
                        }
                        Text(
                            "当前 v${BuildConfig.VERSION_NAME} → 最新 v${state.info.version}$sizeText",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = MuseColors.AccentBlue
                        )
                        if (state.info.notes.isNotBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    state.info.notes,
                                    fontSize = 12.sp,
                                    color = MuseColors.TextSecondary,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }
                }
                is UpdateDialogState.Downloading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(
                            progress = { (state.progress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = MuseColors.AccentBlue,
                            trackColor = MuseColors.AccentBlueSoft
                        )
                        Text(
                            "下载进度：${state.progress}%",
                            fontSize = 12.sp,
                            color = MuseColors.TextSecondary
                        )
                    }
                }
                is UpdateDialogState.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "v${state.info.version} 安装包已下载完成，点击「立即安装」拉起系统安装器。",
                            fontSize = 13.sp,
                            color = MuseColors.TextSecondary
                        )
                        if (state.needPermissionHint) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "请先在系统设置中开启「允许安装未知应用」，返回后再点「立即安装」。",
                                fontSize = 12.sp,
                                color = MuseColors.StatusAmber
                            )
                        }
                    }
                }
                is UpdateDialogState.Error -> {
                    Text(
                        state.message,
                        fontSize = 13.sp,
                        color = MuseColors.StatusRed
                    )
                }
            }
        },
        confirmButton = {
            when (state) {
                is UpdateDialogState.Available -> {
                    Button(onClick = { onStartDownload(state.info) }) {
                        Text("一键更新")
                    }
                }
                is UpdateDialogState.ReadyToInstall -> {
                    Button(onClick = { onInstallApk(state.info, state.apkFile) }) {
                        Text("立即安装")
                    }
                }
                is UpdateDialogState.Error -> {
                    Button(onClick = onRetry) {
                        Text("重试")
                    }
                }
                is UpdateDialogState.UpToDate -> {
                    Button(onClick = onDismiss) {
                        Text("好的")
                    }
                }
                else -> {}
            }
        },
        dismissButton = {
            when (state) {
                is UpdateDialogState.Downloading -> {
                    TextButton(onClick = onCancelDownload) {
                        Text("取消下载")
                    }
                }
                is UpdateDialogState.UpToDate -> {}
                else -> {
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            }
        }
    )
}
