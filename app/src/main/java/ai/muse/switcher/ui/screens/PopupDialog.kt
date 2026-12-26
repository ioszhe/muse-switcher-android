package ai.muse.switcher.ui.screens

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ai.muse.switcher.session.PopupSession
import ai.muse.switcher.ui.theme.MuseColors

@Composable
fun PopupDialog(
    popup: PopupSession,
    onCopyUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var urlInput by remember(popup.id) { mutableStateOf(popup.currentUrl) }
    var editing by remember(popup.id) { mutableStateOf(false) }

    LaunchedEffect(popup.currentUrl) {
        if (!editing) {
            urlInput = popup.currentUrl
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.90f)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 弹窗顶部工具栏
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MuseColors.BgStart)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(MuseColors.AccentBlueSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                "隔离弹窗",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MuseColors.AccentBlue
                            )
                        }
                        Text(
                            popup.accountLabel,
                            fontSize = 11.sp,
                            color = MuseColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (popup.isLikelyDirectMedia()) {
                            IconButton(
                                onClick = { popup.downloadCurrentMedia() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = "保存视频", modifier = Modifier.size(18.dp))
                            }
                        }
                        IconButton(
                            onClick = { onCopyUrl(popup.currentUrl) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制链接", modifier = Modifier.size(16.dp))
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "关闭弹窗", modifier = Modifier.size(18.dp))
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = { popup.goBack() },
                            enabled = popup.canGoBack,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "后退",
                                modifier = Modifier.size(16.dp),
                                tint = if (popup.canGoBack) MuseColors.TextPrimary else MuseColors.DotIdle
                            )
                        }
                        IconButton(
                            onClick = { popup.goForward() },
                            enabled = popup.canGoForward,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "前进",
                                modifier = Modifier.size(16.dp),
                                tint = if (popup.canGoForward) MuseColors.TextPrimary else MuseColors.DotIdle
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = urlInput,
                                onValueChange = {
                                    editing = true
                                    urlInput = it
                                },
                                singleLine = true,
                                textStyle = TextStyle(fontSize = 11.5.sp, color = MuseColors.TextPrimary),
                                cursorBrush = SolidColor(MuseColors.AccentBlue),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        editing = false
                                        popup.navigate(urlInput)
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        IconButton(
                            onClick = { popup.reload() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新", modifier = Modifier.size(16.dp))
                        }
                    }

                    if (popup.isLoading && popup.progress in 1..99) {
                        LinearProgressIndicator(
                            progress = { popup.progress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MuseColors.AccentBlue,
                            trackColor = Color.Transparent
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    key(popup.id) {
                        AndroidView(
                            factory = {
                                (popup.webView.parent as? ViewGroup)?.removeView(popup.webView)
                                popup.webView.apply {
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
    }
}
