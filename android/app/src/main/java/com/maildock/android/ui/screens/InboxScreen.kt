package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.InboxScope
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.AccountBadgePill
import com.maildock.android.ui.components.ActionLinkPill
import com.maildock.android.ui.components.CategoryPill
import com.maildock.android.ui.components.InlineOtpChip
import com.maildock.android.ui.components.ZeroAccountOnboardingCard
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.categoryLabel
import com.maildock.android.ui.util.copyOtpToClipboard
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.parseComposeColor
import com.maildock.android.ui.util.providerLabel
import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiFolderCounts
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageSummary

private val CategoryChoices = listOf(
    null,
    FfiMailCategory.OTP,
    FfiMailCategory.SECURITY,
    FfiMailCategory.BILLING,
    FfiMailCategory.ORDER,
)

private val FolderChoices = listOf(
    FfiFolderKind.INBOX,
    FfiFolderKind.JUNK,
    FfiFolderKind.SENT,
    FfiFolderKind.DRAFTS,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    viewModel: MailDockViewModel,
    onOpenMessage: (String) -> Unit,
    onOpenScanTransfer: () -> Unit,
    onOpenAddAccount: () -> Unit,
    onOpenEditAccount: (String) -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsState()
    val state by viewModel.inboxState.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val syncErrors by viewModel.syncErrors.collectAsState()

    var showScopeSheet by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(state.searchQuery.isNotEmpty()) }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember(state.messages.size, state.hasMore, state.isLoadingMore) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.hasMore && !state.isLoadingMore && state.messages.isNotEmpty() &&
                lastVisible >= state.messages.size - 5
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadInboxPage(reset = false)
    }

    val scopeTitle = remember(state.scope, accounts) {
        when (val s = state.scope) {
            InboxScope.All -> "全部邮箱"
            is InboxScope.ProviderGroup -> providerLabel(s.provider)
            is InboxScope.SingleAccount -> accounts.find { it.id == s.accountId }?.label ?: "单邮箱"
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            title = {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showScopeSheet = true }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = scopeTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "切换邮箱范围",
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            actions = {
                IconButton(onClick = {
                    if (searchExpanded && state.searchQuery.isNotEmpty()) {
                        viewModel.setSearchQuery("")
                    }
                    searchExpanded = !searchExpanded
                }) {
                    Icon(
                        imageVector = if (searchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                        contentDescription = "搜索",
                    )
                }
                IconButton(
                    onClick = { viewModel.markAllReadCurrentScope() },
                    enabled = accounts.isNotEmpty(),
                ) {
                    Icon(Icons.Outlined.DoneAll, contentDescription = "全部标为已读")
                }
                IconButton(
                    onClick = { viewModel.syncCurrentInbox() },
                    enabled = !isSyncing && accounts.isNotEmpty(),
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "立即同步")
                }
            },
        )

        if (searchExpanded) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text("搜索发件人、主题、正文或验证码…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Outlined.Close, contentDescription = "清空搜索")
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        if (accounts.isNotEmpty()) {
            FolderSwitcherStrip(
                selectedFolder = state.folder,
                counts = state.scopedCounts,
                onSelectFolder = viewModel::setInboxFolder,
            )
            CategoryFilterStrip(
                selectedCategory = state.category,
                onSelectCategory = viewModel::setInboxCategory,
            )
            HorizontalDivider(color = MailDockThemeTokens.colors.subtleBorder)
        }

        if (syncErrors.isNotEmpty()) {
            val firstEntry = syncErrors.entries.first()
            val errorAccount = accounts.find { it.id == firstEntry.key }
            SyncErrorBanner(
                accountLabel = errorAccount?.label,
                errorText = firstEntry.value,
                onRetry = {
                    if (errorAccount != null) viewModel.syncSingleAccount(errorAccount.id)
                    else viewModel.syncCurrentInbox()
                },
                onEditAccount = errorAccount?.let { acc -> { onOpenEditAccount(acc.id) } },
            )
        }

        PullToRefreshBox(
            isRefreshing = isSyncing,
            onRefresh = { if (accounts.isNotEmpty()) viewModel.syncCurrentInbox() else viewModel.loadInitial() },
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                accounts.isEmpty() && !state.isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        ZeroAccountOnboardingCard(
                            onScanQr = onOpenScanTransfer,
                            onAddManual = onOpenAddAccount,
                        )
                    }
                }
                state.isLoading && state.messages.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.messages.isEmpty() -> {
                    EmptyMailboxPlaceholder(
                        folder = state.folder,
                        hasFilters = state.category != null || state.searchQuery.isNotBlank(),
                        onClearFilters = {
                            viewModel.setInboxCategory(null)
                            viewModel.setSearchQuery("")
                        },
                        onSync = viewModel::syncCurrentInbox,
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 4.dp),
                    ) {
                        items(state.messages, key = { it.id }) { msg ->
                            MessageRowItem(
                                message = msg,
                                onClick = { onOpenMessage(msg.id) },
                                onCopyOtp = { code ->
                                    copyOtpToClipboard(context, code)
                                    viewModel.emitSnackbar("验证码 $code 已复制")
                                },
                            )
                            HorizontalDivider(
                                color = MailDockThemeTokens.colors.subtleBorder,
                                modifier = Modifier.padding(start = 16.dp),
                            )
                        }
                        if (state.isLoadingMore) {
                            item(key = "loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                }
                            }
                        } else if (!state.hasMore && state.messages.isNotEmpty()) {
                            item(key = "end_footer") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "已显示全部 ${state.messages.size} 封邮件",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showScopeSheet) {
        ScopeSelectorBottomSheet(
            accounts = accounts,
            currentScope = state.scope,
            onSelect = { scope ->
                viewModel.setInboxScope(scope)
                showScopeSheet = false
            },
            onDismiss = { showScopeSheet = false },
        )
    }
}

@Composable
private fun FolderSwitcherStrip(
    selectedFolder: FfiFolderKind,
    counts: FfiFolderCounts?,
    onSelectFolder: (FfiFolderKind) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FolderChoices.forEach { folder ->
            val selected = folder == selectedFolder
            val badgeCount = when (folder) {
                FfiFolderKind.INBOX -> counts?.inboxUnread?.toInt() ?: 0
                FfiFolderKind.JUNK -> counts?.junkUnread?.toInt() ?: 0
                FfiFolderKind.SENT -> counts?.sent?.toInt() ?: 0
                FfiFolderKind.DRAFTS -> counts?.drafts?.toInt() ?: 0
                FfiFolderKind.TRASH -> counts?.trashUnread?.toInt() ?: 0
            }
            val labelText = if (badgeCount > 0) "${folderLabel(folder)} ($badgeCount)" else folderLabel(folder)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelectFolder(folder) },
            ) {
                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun CategoryFilterStrip(
    selectedCategory: FfiMailCategory?,
    onSelectCategory: (FfiMailCategory?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CategoryChoices.forEach { category ->
            FilterChip(
                selected = category == selectedCategory,
                onClick = { onSelectCategory(category) },
                label = { Text(categoryLabel(category), style = MaterialTheme.typography.labelMedium) },
            )
        }
    }
}

@Composable
private fun SyncErrorBanner(
    accountLabel: String?,
    errorText: String,
    onRetry: () -> Unit,
    onEditAccount: (() -> Unit)?,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (accountLabel != null) "$accountLabel 同步异常" else "同步异常",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onRetry) {
                Text("重试", color = MaterialTheme.colorScheme.onErrorContainer)
            }
            if (onEditAccount != null) {
                TextButton(onClick = onEditAccount) {
                    Text("编辑", color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}

@Composable
private fun MessageRowItem(
    message: FfiMessageSummary,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val unread = !message.isReadLocal

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (unread) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(tokens.unreadDot),
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = message.fromName.ifBlank { message.fromEmail },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = formatRelativeTimeZh(message.dateTs),
                style = MaterialTheme.typography.bodySmall,
                color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text(
            text = message.subject.ifBlank { "(无主题)" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (message.snippet.isNotBlank()) {
            Text(
                text = message.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AccountBadgePill(
                label = message.accountLabel,
                colorHex = message.accountColor,
            )
            CategoryPill(category = message.category)
            if (message.hasActionLink) {
                ActionLinkPill()
            }
        }

        val otp = message.otpCode
        if (!otp.isNullOrBlank()) {
            InlineOtpChip(
                otpCode = otp,
                dateTs = message.dateTs,
                onCopy = { onCopyOtp(otp) },
            )
        }
    }
}

@Composable
private fun EmptyMailboxPlaceholder(
    folder: FfiFolderKind,
    hasFilters: Boolean,
    onClearFilters: () -> Unit,
    onSync: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Outlined.MailOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (hasFilters) "没有匹配的邮件" else "${folderLabel(folder)}为空",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilters) "试试清除分类筛选或搜索关键词" else "下拉刷新即可从服务器拉取最新邮件",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        if (hasFilters) {
            TextButton(onClick = onClearFilters) { Text("清除筛选") }
        } else {
            TextButton(onClick = onSync) { Text("立即同步") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScopeSelectorBottomSheet(
    accounts: List<FfiAccountSummary>,
    currentScope: InboxScope,
    onSelect: (InboxScope) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val providersPresent = remember(accounts) { accounts.map { it.provider }.distinct() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "选择收件箱视图",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            ScopeRowItem(
                title = "全部邮箱",
                subtitle = "${accounts.size} 个已配置账号",
                unread = accounts.sumOf { it.unreadCount.toInt() },
                dotColorHex = null,
                selected = currentScope is InboxScope.All,
                onClick = { onSelect(InboxScope.All) },
            )

            if (providersPresent.size > 1) {
                Text(
                    text = "按服务商分组",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                providersPresent.forEach { provider ->
                    val groupAccounts = accounts.filter { it.provider == provider }
                    ScopeRowItem(
                        title = providerLabel(provider),
                        subtitle = "${groupAccounts.size} 个邮箱",
                        unread = groupAccounts.sumOf { it.unreadCount.toInt() },
                        dotColorHex = groupAccounts.firstOrNull()?.color,
                        selected = currentScope == InboxScope.ProviderGroup(provider),
                        onClick = { onSelect(InboxScope.ProviderGroup(provider)) },
                    )
                }
            }

            if (accounts.isNotEmpty()) {
                Text(
                    text = "单个邮箱",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                accounts.forEach { account ->
                    ScopeRowItem(
                        title = account.label,
                        subtitle = account.email,
                        unread = account.unreadCount.toInt(),
                        dotColorHex = account.color,
                        selected = currentScope == InboxScope.SingleAccount(account.id),
                        onClick = { onSelect(InboxScope.SingleAccount(account.id)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeRowItem(
    title: String,
    subtitle: String,
    unread: Int,
    dotColorHex: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surface,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dotColorHex != null) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(parseComposeColor(dotColorHex, MaterialTheme.colorScheme.primary)),
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (unread > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "$unread",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "已选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
