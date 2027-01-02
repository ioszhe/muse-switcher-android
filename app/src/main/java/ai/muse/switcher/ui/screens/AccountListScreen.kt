package ai.muse.switcher.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.zIndex
import ai.muse.switcher.BuildConfig
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.muse.switcher.R
import ai.muse.switcher.data.Account
import ai.muse.switcher.data.AccountSite
import ai.muse.switcher.data.AccountSortMode
import ai.muse.switcher.data.GoogleSubFilter
import ai.muse.switcher.data.QuotaInfo
import ai.muse.switcher.data.StoreService
import ai.muse.switcher.ui.theme.MuseColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AccountUiState(
    val account: Account,
    val site: AccountSite,
    val googleApps: List<String>,
    val resolvedHomeUrl: String,
    val quota: QuotaInfo?,
    val isActive: Boolean,
    val loginOk: Boolean?,
    val deviceExpiryText: String?,
    val hasDeviceId: Boolean
)

const val SOURCE_NONE_KEY = "__NONE__"

data class SourceOption(
    val key: String,
    val label: String,
    val count: Int
)

data class GroupCounts(
    val all: Int = 0,
    val muse: Int = 0,
    val google: Int = 0,
    val mail: Int = 0,
    val gemini: Int = 0,
    val agy: Int = 0,
    val untagged: Int = 0
)

@Composable
fun AccountListScreen(
    items: List<AccountUiState>,
    totalCount: Int,
    activeCount: Int,
    groupCounts: GroupCounts,
    sourceOptions: List<SourceOption>,
    selectedGroup: AccountSite?,
    selectedGoogleSub: GoogleSubFilter,
    selectedSource: String?,
    sortMode: AccountSortMode = AccountSortMode.MANUAL,
    searchQuery: String,
    multiProfileSupported: Boolean,
    isRefreshingQuotas: Boolean,
    statusMessage: String,
    availableUpdateVersion: String? = null,
    onCheckUpdate: () -> Unit = {},
    onSelectGroup: (AccountSite?) -> Unit,
    onSelectGoogleSub: (GoogleSubFilter) -> Unit,
    onSelectSource: (String?) -> Unit,
    onSelectSortMode: (AccountSortMode) -> Unit = {},
    onSearchChange: (String) -> Unit,
    onOpenAccount: (Account) -> Unit,
    onOpenBlank: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefreshAccounts: () -> Unit,
    onRefreshSingleQuota: (Account) -> Unit,
    onResetAccount: (Account) -> Unit,
    onExportCookie: (Account) -> Unit,
    onEditMeta: (Account) -> Unit,
    onRenameAccount: (Account) -> Unit,
    onChangeEmail: (Account) -> Unit,
    onDeleteAccount: (Account) -> Unit,
    onMoveAccount: (Account, Int) -> Unit
) {
    val bgBrush = Brush.linearGradient(listOf(MuseColors.BgStart, MuseColors.BgEnd))

    Scaffold(
        containerColor = Color.Transparent,
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenImport,
                containerColor = MuseColors.AccentBlue,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.zIndex(2f)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "导入")
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(bgBrush)
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 顶部卡片栏（两行布局，避免窄屏拥挤）
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MuseColors.CardBg,
                border = BorderStroke(1.dp, MuseColors.CardBorder),
                shadowElevation = 2.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.app_icon),
                            contentDescription = "上号器 2.0",
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "上号器 v${BuildConfig.VERSION_NAME}",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MuseColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "$totalCount 个账号 · $activeCount 个已开",
                                fontSize = 11.5.sp,
                                color = MuseColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        val hasUpdate = !availableUpdateVersion.isNullOrBlank()
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (hasUpdate) MuseColors.StatusRed.copy(alpha = 0.12f) else MuseColors.AccentBlueSoft,
                            border = BorderStroke(
                                1.dp,
                                if (hasUpdate) MuseColors.StatusRed.copy(alpha = 0.25f) else MuseColors.AccentBlue.copy(alpha = 0.18f)
                            ),
                            modifier = Modifier.clickable { onCheckUpdate() }
                        ) {
                            Text(
                                if (hasUpdate) "更新 v$availableUpdateVersion" else "检查更新",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (hasUpdate) MuseColors.StatusRed else MuseColors.AccentBlue,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(0.5.dp)
                            .background(MuseColors.SubtleBorder)
                    )

                    var sourceMenuExpanded by remember { mutableStateOf(false) }
                    val currentSourceLabel = if (selectedSource == null) {
                        "全部来源"
                    } else {
                        sourceOptions.firstOrNull { it.key == selectedSource }?.label ?: selectedSource
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 与 Mac 一致的来源下拉胶囊
                        if (sourceOptions.isNotEmpty() || selectedSource != null) {
                            Box {
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (selectedSource == null) Color(0x126B7280) else MuseColors.AccentBlueSoft,
                                    modifier = Modifier
                                        .widthIn(max = 156.dp)
                                        .clip(RoundedCornerShape(50))
                                        .clickable { sourceMenuExpanded = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Computer,
                                            contentDescription = "来源筛选",
                                            tint = if (selectedSource == null) MuseColors.TextMuted else MuseColors.AccentBlue,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            currentSourceLabel,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (selectedSource == null) FontWeight.Normal else FontWeight.SemiBold,
                                            color = if (selectedSource == null) MuseColors.TextMuted else MuseColors.AccentBlue,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Icon(
                                            Icons.Rounded.ArrowDropDown,
                                            contentDescription = null,
                                            tint = if (selectedSource == null) MuseColors.TextMuted else MuseColors.AccentBlue,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = sourceMenuExpanded,
                                    onDismissRequest = { sourceMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("全部来源 (${groupCounts.all})") },
                                        trailingIcon = {
                                            if (selectedSource == null) {
                                                Icon(Icons.Rounded.Check, null, tint = MuseColors.AccentBlue, modifier = Modifier.size(16.dp))
                                            }
                                        },
                                        onClick = {
                                            sourceMenuExpanded = false
                                            onSelectSource(null)
                                        }
                                    )
                                    sourceOptions.forEach { opt ->
                                        DropdownMenuItem(
                                            text = { Text("${opt.label} (${opt.count})") },
                                            trailingIcon = {
                                                if (selectedSource == opt.key) {
                                                    Icon(Icons.Rounded.Check, null, tint = MuseColors.AccentBlue, modifier = Modifier.size(16.dp))
                                                }
                                            },
                                            onClick = {
                                                sourceMenuExpanded = false
                                                onSelectSource(opt.key)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        IconButton(onClick = onOpenBlank, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.Tab,
                                contentDescription = "空白隔离页",
                                tint = MuseColors.TextPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = onRefreshAccounts, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = "刷新账号状态",
                                tint = MuseColors.AccentBlue,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = onOpenSync, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.CloudSync,
                                contentDescription = "WebDAV 同步",
                                tint = MuseColors.AccentBlue,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Rounded.Settings,
                                contentDescription = "设置",
                                tint = MuseColors.TextPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            if (isRefreshingQuotas) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MuseColors.AccentBlue,
                    trackColor = MuseColors.AccentBlueSoft
                )
            }

            // 兼容性提示
            if (!multiProfileSupported) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MuseColors.StatusAmberSoft,
                    border = BorderStroke(1.dp, Color(0x33D97706))
                ) {
                    Text(
                        "当前系统 WebView 不支持 Multi-Profile，已自动切换为单会话隔离模式（切换账号时清空重注）。更新 Android System WebView 可启用多账号并行保活。",
                        fontSize = 11.sp,
                        color = MuseColors.StatusAmber,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // 搜索框 + 排序按钮
            var sortMenuExpanded by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("按备注名或邮箱搜索…", fontSize = 13.sp, color = MuseColors.TextMuted) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除", modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.White,
                        unfocusedContainerColor = MuseColors.CardBg,
                        focusedBorderColor = MuseColors.AccentBlue,
                        unfocusedBorderColor = MuseColors.CardBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
                Box {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (sortMode != AccountSortMode.MANUAL) MuseColors.AccentBlueSoft else MuseColors.CardBg,
                        border = BorderStroke(
                            1.dp,
                            if (sortMode != AccountSortMode.MANUAL) MuseColors.AccentBlue.copy(alpha = 0.35f) else MuseColors.CardBorder
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { sortMenuExpanded = true }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = "排序方式",
                                tint = if (sortMode != AccountSortMode.MANUAL) MuseColors.AccentBlue else MuseColors.TextMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = sortMenuExpanded,
                        onDismissRequest = { sortMenuExpanded = false }
                    ) {
                        AccountSortMode.entries.forEach { mode ->
                            DropdownMenuItem(
                                text = { Text(mode.label) },
                                trailingIcon = {
                                    if (sortMode == mode) {
                                        Icon(Icons.Rounded.Check, null, tint = MuseColors.AccentBlue, modifier = Modifier.size(16.dp))
                                    }
                                },
                                onClick = {
                                    sortMenuExpanded = false
                                    onSelectSortMode(mode)
                                }
                            )
                        }
                    }
                }
            }

            // 一级分组筛选
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                item {
                    GroupPill(
                        label = "全部 ${groupCounts.all}",
                        selected = selectedGroup == null,
                        activeColor = MuseColors.AccentBlue,
                        activeBg = MuseColors.AccentBlueSoft,
                        onClick = { onSelectGroup(null) }
                    )
                }
                item {
                    GroupPill(
                        label = "Muse ${groupCounts.muse}",
                        selected = selectedGroup == AccountSite.MUSE,
                        activeColor = MuseColors.SiteMuse,
                        activeBg = MuseColors.SiteMuseSoft,
                        onClick = { onSelectGroup(AccountSite.MUSE) }
                    )
                }
                item {
                    GroupPill(
                        label = "Google ${groupCounts.google}",
                        selected = selectedGroup == AccountSite.GOOGLE,
                        activeColor = MuseColors.SiteGoogle,
                        activeBg = MuseColors.SiteGoogleSoft,
                        onClick = { onSelectGroup(AccountSite.GOOGLE) }
                    )
                }
                item {
                    GroupPill(
                        label = "Mail ${groupCounts.mail}",
                        selected = selectedGroup == AccountSite.MAIL,
                        activeColor = MuseColors.SiteMail,
                        activeBg = MuseColors.SiteMailSoft,
                        onClick = { onSelectGroup(AccountSite.MAIL) }
                    )
                }
            }

            // 二级 Google 细分筛选
            if (selectedGroup == AccountSite.GOOGLE) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        GroupPill(
                            label = "全部",
                            selected = selectedGoogleSub == GoogleSubFilter.ALL,
                            activeColor = MuseColors.SiteGoogle,
                            activeBg = MuseColors.SiteGoogleSoft,
                            onClick = { onSelectGoogleSub(GoogleSubFilter.ALL) }
                        )
                    }
                    item {
                        GroupPill(
                            label = "Gemini ${groupCounts.gemini}",
                            selected = selectedGoogleSub == GoogleSubFilter.GEMINI,
                            activeColor = MuseColors.SiteGoogle,
                            activeBg = MuseColors.SiteGoogleSoft,
                            onClick = { onSelectGoogleSub(GoogleSubFilter.GEMINI) }
                        )
                    }
                    item {
                        GroupPill(
                            label = "AGY ${groupCounts.agy}",
                            selected = selectedGoogleSub == GoogleSubFilter.ANTIGRAVITY,
                            activeColor = MuseColors.SiteAgy,
                            activeBg = MuseColors.SiteAgySoft,
                            onClick = { onSelectGoogleSub(GoogleSubFilter.ANTIGRAVITY) }
                        )
                    }
                    item {
                        GroupPill(
                            label = "未细分 ${groupCounts.untagged}",
                            selected = selectedGoogleSub == GoogleSubFilter.UNTAGGED,
                            activeColor = MuseColors.SiteMail,
                            activeBg = MuseColors.SiteMailSoft,
                            onClick = { onSelectGoogleSub(GoogleSubFilter.UNTAGGED) }
                        )
                    }
                }
            }

            // 账号列表
            if (items.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            if (totalCount == 0) "还没有账号" else "未匹配到账号",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = MuseColors.TextPrimary
                        )
                        Text(
                            if (totalCount == 0) "点击右下角 + 导入 Cookie 文件或粘贴 JSON" else "换个关键词试试",
                            fontSize = 12.sp,
                            color = MuseColors.TextMuted
                        )
                        if (totalCount == 0) {
                            TextButton(onClick = onOpenImport) {
                                Text("立即导入账号", color = MuseColors.AccentBlue)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    itemsIndexed(items, key = { _, it -> it.account.email }) { index, item ->
                        AccountCard(
                            item = item,
                            canMoveUp = sortMode == AccountSortMode.MANUAL && searchQuery.isBlank() && selectedGroup == null && selectedSource == null && index > 0,
                            canMoveDown = sortMode == AccountSortMode.MANUAL && searchQuery.isBlank() && selectedGroup == null && selectedSource == null && index < items.lastIndex,
                            onClick = { onOpenAccount(item.account) },
                            onRefreshQuota = { onRefreshSingleQuota(item.account) },
                            onReset = { onResetAccount(item.account) },
                            onExport = { onExportCookie(item.account) },
                            onEditMeta = { onEditMeta(item.account) },
                            onRename = { onRenameAccount(item.account) },
                            onChangeEmail = { onChangeEmail(item.account) },
                            onDelete = { onDeleteAccount(item.account) },
                            onMoveUp = { onMoveAccount(item.account, -1) },
                            onMoveDown = { onMoveAccount(item.account, +1) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupPill(
    label: String,
    selected: Boolean,
    activeColor: Color,
    activeBg: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) activeBg else MuseColors.CardBg,
        border = BorderStroke(1.dp, if (selected) activeColor.copy(alpha = 0.4f) else MuseColors.SubtleBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) activeColor else MuseColors.TextMuted,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun MiniBadge(text: String, color: Color, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(text, fontSize = 9.sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AccountCard(
    item: AccountUiState,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onRefreshQuota: () -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
    onEditMeta: () -> Unit,
    onRename: () -> Unit,
    onChangeEmail: () -> Unit,
    onDelete: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val account = item.account
    val quota = item.quota
    val isMuse = item.site == AccountSite.MUSE
    val isGoogle = item.site == AccountSite.GOOGLE
    val showQuotaBar = quota != null && quota.ok && quota.percent != null && (isMuse || isGoogle)

    val dotColor = when {
        item.loginOk == true -> MuseColors.StatusGreen
        item.loginOk == false -> MuseColors.StatusRed
        item.isActive -> MuseColors.AccentBlue
        else -> MuseColors.DotIdle
    }

    val borderColor = if (item.isActive) MuseColors.AccentBlue.copy(alpha = 0.45f) else MuseColors.CardBorder
    val bgColor = if (item.isActive) MuseColors.SelectedCardBg else MuseColors.CardBg
    val usedFraction = if (showQuotaBar && quota?.percent != null) {
        (1f - quota.percent / 100f).coerceIn(0f, 1f)
    } else {
        0f
    }
    val barColor = when {
        quota?.percent != null && quota.percent <= 10 -> MuseColors.StatusRed
        quota?.percent != null && quota.percent <= 30 -> MuseColors.StatusAmber
        else -> MuseColors.AccentBlue
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (item.isActive) 2.dp else 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (usedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(14.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(usedFraction)
                            .background(barColor.copy(alpha = if (item.isActive) 0.13f else 0.08f))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .height(2.dp)
                            .fillMaxWidth(usedFraction)
                            .background(barColor.copy(alpha = 0.38f))
                    )
                }
            }
            Column(modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                account.displayName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MuseColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (item.isActive) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(MuseColors.AccentBlueSoft)
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                ) {
                                    Text("已开", fontSize = 9.sp, color = MuseColors.AccentBlue)
                                }
                            }
                            if (item.hasDeviceId && isMuse) {
                                MiniBadge("ID", MuseColors.StatusGreen, MuseColors.StatusGreenSoft)
                            }
                            when (item.site) {
                                AccountSite.MUSE -> MiniBadge("Muse", MuseColors.SiteMuse, MuseColors.SiteMuseSoft)
                                AccountSite.GOOGLE -> {
                                    if (item.googleApps.isEmpty()) {
                                        MiniBadge("Google", MuseColors.SiteGoogle, MuseColors.SiteGoogleSoft)
                                    } else {
                                        if ("gemini" in item.googleApps) {
                                            MiniBadge("Gemini", MuseColors.SiteGoogle, MuseColors.SiteGoogleSoft)
                                        }
                                        if ("antigravity" in item.googleApps) {
                                            MiniBadge("AGY", MuseColors.SiteAgy, MuseColors.SiteAgySoft)
                                        }
                                    }
                                }
                                AccountSite.MAIL -> {
                                    MiniBadge(
                                        StoreService.mailBadgeLabel(item.resolvedHomeUrl),
                                        MuseColors.SiteMail,
                                        MuseColors.SiteMailSoft
                                    )
                                }
                            }
                            if ((isMuse || isGoogle) && quota != null && quota.ok) {
                                val resetLabel = quota.weeklyResetLabel()
                                val countdown = quota.weeklyResetCountdownLabel()
                                if (!resetLabel.isNullOrBlank()) {
                                    Text(
                                        resetLabel,
                                        fontSize = 9.5.sp,
                                        color = MuseColors.TextMuted,
                                        maxLines = 1
                                    )
                                }
                                if (!countdown.isNullOrBlank()) {
                                    Text(
                                        countdown,
                                        fontSize = 9.5.sp,
                                        fontWeight = if (countdown == "今天" || countdown == "待刷新") FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (countdown == "今天" || countdown == "待刷新") MuseColors.AccentBlue else MuseColors.TextMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        if (!account.createdBy.isNullOrBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Computer,
                                    contentDescription = "创建来源",
                                    tint = MuseColors.TextMuted.copy(alpha = 0.8f),
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    account.createdBy,
                                    fontSize = 10.sp,
                                    color = MuseColors.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 72.dp)
                                )
                            }
                        }
                    }

                    val hasSubEmail = !account.name.isNullOrBlank() && account.name != account.email
                    val showExpiry = isMuse && !item.deviceExpiryText.isNullOrBlank()
                    val showExpiryInEmailRow = showExpiry && hasSubEmail
                    if (hasSubEmail) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                account.email,
                                fontSize = 11.sp,
                                color = MuseColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (showExpiryInEmailRow) {
                                Text(
                                    "· 凭证至 ${item.deviceExpiryText}",
                                    fontSize = 10.sp,
                                    color = MuseColors.TextMuted,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    val showMuseQuota = isMuse
                    val showGoogleQuota = isGoogle && quota != null && quota.ok
                    val showExpiryInQuotaRow = showExpiry && !showExpiryInEmailRow
                    if (showMuseQuota || showGoogleQuota || showExpiryInQuotaRow) {
                        Spacer(Modifier.height(3.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (showMuseQuota) {
                                val quotaText = when {
                                    quota == null -> "未查额度"
                                    quota.ok -> quota.listDisplayText()
                                    else -> quota.error ?: "失败"
                                }
                                val quotaColor = when {
                                    quota == null -> MuseColors.TextMuted
                                    !quota.ok -> MuseColors.StatusRed
                                    quota.percent != null && quota.percent <= 15 -> MuseColors.StatusRed
                                    quota.percent != null && quota.percent <= 40 -> MuseColors.StatusAmber
                                    else -> MuseColors.StatusGreen
                                }
                                Text(
                                    quotaText,
                                    fontSize = 11.sp,
                                    color = quotaColor,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else if (showGoogleQuota) {
                                val q = quota!!
                                val quotaColor = when {
                                    q.percent != null && q.percent <= 15 -> MuseColors.StatusRed
                                    q.percent != null && q.percent <= 40 -> MuseColors.StatusAmber
                                    else -> MuseColors.StatusGreen
                                }
                                Text(
                                    q.listDisplayText(),
                                    fontSize = 11.sp,
                                    color = quotaColor,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (showExpiryInQuotaRow) {
                                Text(
                                    "凭证至 ${item.deviceExpiryText}",
                                    fontSize = 10.sp,
                                    color = MuseColors.TextMuted,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = "更多操作",
                            tint = MuseColors.TextMuted
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("打开内置页") },
                            leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) },
                            onClick = { menuExpanded = false; onClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("分组与来源") },
                            leadingIcon = { Icon(Icons.Rounded.Label, null) },
                            onClick = { menuExpanded = false; onEditMeta() }
                        )
                        if (isMuse) {
                            DropdownMenuItem(
                                text = { Text("刷额度") },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                onClick = { menuExpanded = false; onRefreshQuota() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("清空重登") },
                            leadingIcon = { Icon(Icons.Rounded.RestartAlt, null) },
                            onClick = { menuExpanded = false; onReset() }
                        )
                        DropdownMenuItem(
                            text = { Text("导出 Cookie") },
                            leadingIcon = { Icon(Icons.Rounded.Download, null) },
                            onClick = { menuExpanded = false; onExport() }
                        )
                        DropdownMenuItem(
                            text = { Text("修改备注名") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("修改邮箱") },
                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                            onClick = { menuExpanded = false; onChangeEmail() }
                        )
                        if (canMoveUp) {
                            DropdownMenuItem(
                                text = { Text("上移") },
                                leadingIcon = { Icon(Icons.Rounded.ArrowUpward, null) },
                                onClick = { menuExpanded = false; onMoveUp() }
                            )
                        }
                        if (canMoveDown) {
                            DropdownMenuItem(
                                text = { Text("下移") },
                                leadingIcon = { Icon(Icons.Rounded.ArrowDownward, null) },
                                onClick = { menuExpanded = false; onMoveDown() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("删除账号", color = MuseColors.StatusRed) },
                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MuseColors.StatusRed) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
        }
        }
    }
}

fun formatExpiryShort(epochSec: Long): String {
    return SimpleDateFormat("MM-dd", Locale.US).format(Date(epochSec * 1000L))
}
