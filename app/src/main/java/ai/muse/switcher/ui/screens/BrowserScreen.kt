package ai.muse.switcher.ui.screens

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ai.muse.switcher.session.IsolatedSession
import ai.muse.switcher.ui.theme.MuseColors

@Composable
fun BrowserScreen(
    session: IsolatedSession,
    showQuotaAction: Boolean = true,
    quickOpenItems: List<Pair<String, String>> = emptyList(),
    onBackToList: () -> Unit,
    onCopyUrl: (String) -> Unit,
    onResetAccount: () -> Unit,
    onRefreshQuota: () -> Unit,
    onExportCookie: () -> Unit,
    onPromoteBlank: () -> Unit = {},
    onChangeEmail: () -> Unit = {},
    onConfigureProxy: (() -> Unit)? = null,
    onCloseSession: () -> Unit
) {
    var urlInput by remember(session.sessionId) { mutableStateOf(session.currentUrl) }
    var isEditingUrl by remember(session.sessionId) { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(session.currentUrl) {
        if (!isEditingUrl) {
            urlInput = session.currentUrl
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
    ) {
        // 顶部地址栏 + 操作按钮
        Surface(
            color = MuseColors.BgStart,
            shadowElevation = 2.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(onClick = onBackToList, modifier = Modifier.size(38.dp)) {
                        Icon(
                            Icons.Rounded.Home,
                            contentDescription = "返回账号列表",
                            tint = MuseColors.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // 实时 URL 地址栏
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = urlInput,
                            onValueChange = {
                                isEditingUrl = true
                                urlInput = it
                            },
                            singleLine = true,
                            textStyle = TextStyle(fontSize = 12.sp, color = MuseColors.TextPrimary),
                            cursorBrush = SolidColor(MuseColors.AccentBlue),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    isEditingUrl = false
                                    session.navigate(urlInput)
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    IconButton(onClick = { session.reload() }, modifier = Modifier.size(36.dp)) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "刷新",
                            tint = MuseColors.TextPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.MoreVert,
                                contentDescription = "更多",
                                tint = MuseColors.TextPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("复制当前链接") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                onClick = {
                                    menuExpanded = false
                                    onCopyUrl(session.currentUrl)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("保存当前视频") },
                                leadingIcon = { Icon(Icons.Rounded.Download, null) },
                                onClick = {
                                    menuExpanded = false
                                    session.downloadCurrentVideo()
                                }
                            )
                            if (session.isBlank) {
                                DropdownMenuItem(
                                    text = { Text("转为正式账号") },
                                    leadingIcon = { Icon(Icons.Rounded.Save, null) },
                                    onClick = { menuExpanded = false; onPromoteBlank() }
                                )
                            } else if (showQuotaAction) {
                                DropdownMenuItem(
                                    text = { Text("刷额度") },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                    onClick = { menuExpanded = false; onRefreshQuota() }
                                )
                            }
                            for ((label, targetUrl) in quickOpenItems) {
                                DropdownMenuItem(
                                    text = { Text("打开 $label") },
                                    onClick = {
                                        menuExpanded = false
                                        session.navigate(targetUrl)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("导出 Cookie") },
                                leadingIcon = { Icon(Icons.Rounded.Download, null) },
                                onClick = { menuExpanded = false; onExportCookie() }
                            )
                            if (!session.isBlank) {
                                DropdownMenuItem(
                                    text = { Text("修改邮箱") },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                    onClick = { menuExpanded = false; onChangeEmail() }
                                )
                                DropdownMenuItem(
                                    text = { Text("清空重登") },
                                    leadingIcon = { Icon(Icons.Rounded.RestartAlt, null) },
                                    onClick = { menuExpanded = false; onResetAccount() }
                                )
                            }
                            if (onConfigureProxy != null) {
                                DropdownMenuItem(
                                    text = { Text("代理设置") },
                                    leadingIcon = { Icon(Icons.Rounded.Settings, null) },
                                    onClick = { menuExpanded = false; onConfigureProxy() }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("关闭此会话", color = MuseColors.StatusRed) },
                                leadingIcon = { Icon(Icons.Rounded.Close, null, tint = MuseColors.StatusRed) },
                                onClick = { menuExpanded = false; onCloseSession() }
                            )
                        }
                    }
                }

                // 副状态条：账号标签 + 前进后退
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (session.isBlank) MuseColors.StatusAmberSoft
                                    else MuseColors.AccentBlueSoft
                                )
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        ) {
                            Text(
                                if (session.isBlank) "空白隔离" else "隔离会话",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (session.isBlank) MuseColors.StatusAmber else MuseColors.AccentBlue
                            )
                        }
                        Text(
                            session.accountLabel,
                            fontSize = 11.sp,
                            color = MuseColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { session.goBack() },
                            enabled = session.canGoBack,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "后退",
                                modifier = Modifier.size(16.dp),
                                tint = if (session.canGoBack) MuseColors.TextPrimary else MuseColors.DotIdle
                            )
                        }
                        IconButton(
                            onClick = { session.goForward() },
                            enabled = session.canGoForward,
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "前进",
                                modifier = Modifier.size(16.dp),
                                tint = if (session.canGoForward) MuseColors.TextPrimary else MuseColors.DotIdle
                            )
                        }
                    }
                }

                if (session.isLoading && session.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { session.progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = MuseColors.AccentBlue,
                        trackColor = Color.Transparent
                    )
                }
            }
        }

        // WebView 主体（通过 key 绑定 sessionId，切换时安全解绑旧 parent）
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            key(session.sessionId) {
                AndroidView(
                    factory = {
                        (session.webView.parent as? ViewGroup)?.removeView(session.webView)
                        session.webView.apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
