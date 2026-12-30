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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.ActionLinkPill
import com.maildock.android.ui.components.CategoryPill
import com.maildock.android.ui.components.InlineOtpChip
import com.maildock.android.ui.components.LiquidGlassPill
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.LocalFloatingNavBarClearance
import com.maildock.android.ui.components.ZeroAccountOnboardingCard
import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.model.MailboxViewMode
import com.maildock.android.ui.model.ScopedSyncError
import com.maildock.android.ui.model.collectScopedErrors
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.categoryLabel
import com.maildock.android.ui.util.copyOtpToClipboard
import com.maildock.android.ui.util.extractRecipientAlias
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.parseComposeColor
import com.maildock.android.ui.util.rememberNowSecTicker
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageSummary

private val CategoryChoices = listOf(
    null,
    FfiMailCategory.OTP,
    FfiMailCategory.SECURITY,
    FfiMailCategory.BILLING,
    FfiMailCategory.ORDER,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    viewModel: MailDockViewModel,
    showDrawerMenuButton: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenMessage: (String) -> Unit,
    onOpenScanTransfer: () -> Unit,
    onOpenAddAccount: () -> Unit,
    onOpenEditAccount: (String) -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val state by viewModel.inboxState.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val syncErrors by viewModel.syncErrors.collectAsState()
    val aliasDomains = settings?.aliasDomains.orEmpty()
    val nowSec = rememberNowSecTicker()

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
            is InboxScope.ProviderGroup -> s.groupId.label
            is InboxScope.SingleAccount -> accounts.find { it.id == s.accountId }?.label ?: "单邮箱"
        }
    }

    val scopeAccentHex = remember(state.scope, accounts) {
        when (val s = state.scope) {
            is InboxScope.SingleAccount -> accounts.find { it.id == s.accountId }?.color
            else -> null
        }
    }

    val scopedErrors = remember(state.scope, accounts, syncErrors) {
        collectScopedErrors(state.scope, accounts, syncErrors)
    }
    val bottomClearance = LocalFloatingNavBarClearance.current

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = if (showDrawerMenuButton) {
                {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Outlined.Menu, contentDescription = "打开导航菜单")
                    }
                }
            } else {
                null
            },
            title = {
                Column {
                    Text(
                        text = state.viewMode.label,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (accounts.isNotEmpty()) {
                        Text(
                            text = scopeTitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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

        if (state.scope != InboxScope.All && accounts.isNotEmpty()) {
            ScopeResetSubHeader(
                scopeLabel = scopeTitle,
                dotColorHex = scopeAccentHex,
                onResetToAll = { viewModel.setInboxScope(InboxScope.All) },
            )
        }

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
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        if (accounts.isNotEmpty()) {
            CategoryFilterStrip(
                selectedCategory = state.category,
                onSelectCategory = viewModel::setInboxCategory,
            )
            HorizontalDivider(
                thickness = 0.6.dp,
                color = MailDockThemeTokens.colors.subtleBorder,
            )
        }

        if (scopedErrors.isNotEmpty()) {
            val primary = scopedErrors.first()
            ScopedSyncErrorBanner(
                primary = primary,
                extraErrorCount = (scopedErrors.size - 1).coerceAtLeast(0),
                onRetry = {
                    if (scopedErrors.size == 1 && primary.accountId != null) {
                        viewModel.syncSingleAccount(primary.accountId)
                    } else {
                        viewModel.syncCurrentInbox()
                    }
                },
                onEditAccount = primary.accountId?.let { accId -> { onOpenEditAccount(accId) } },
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
                        viewMode = state.viewMode,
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
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = bottomClearance + 16.dp,
                        ),
                    ) {
                        items(state.messages, key = { it.id }) { msg ->
                            SwipeableMessageRowItem(
                                message = msg,
                                aliasDomains = aliasDomains,
                                nowSec = nowSec,
                                onClick = { onOpenMessage(msg.id) },
                                onCopyOtp = { code ->
                                    copyOtpToClipboard(context, code)
                                    viewModel.emitSnackbar("验证码 $code 已复制")
                                },
                                onToggleRead = { nextRead ->
                                    viewModel.markMessageRead(msg.id, nextRead)
                                    viewModel.emitSnackbar(if (nextRead) "已标为已读" else "已标为未读")
                                },
                                onToggleStarred = { nextStarred ->
                                    viewModel.toggleMessageStarred(msg.id, nextStarred)
                                    viewModel.emitSnackbar(if (nextStarred) "已加星标" else "已取消星标")
                                },
                            )
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = MailDockThemeTokens.colors.subtleBorder,
                                modifier = Modifier.padding(start = 18.dp),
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
                                        .navigationBarsPadding()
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
}

@Composable
private fun ScopeResetSubHeader(
    scopeLabel: String,
    dotColorHex: String?,
    onResetToAll: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f),
        ) {
            if (dotColorHex != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(parseComposeColor(dotColorHex, MaterialTheme.colorScheme.primary)),
                )
            }
            Text(
                text = scopeLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        LiquidGlassPill(
            selected = false,
            onClick = onResetToAll,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "全部邮箱",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
            )
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "切回全部邮箱",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(13.dp),
            )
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
            .background(MaterialTheme.colorScheme.background)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        CategoryChoices.forEach { category ->
            val selected = category == selectedCategory
            LiquidGlassPill(
                selected = selected,
                onClick = { onSelectCategory(category) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = categoryLabel(category),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ScopedSyncErrorBanner(
    primary: ScopedSyncError,
    extraErrorCount: Int,
    onRetry: () -> Unit,
    onEditAccount: (() -> Unit)?,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${primary.accountLabel} 同步异常",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (extraErrorCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.16f),
                            ) {
                                Text(
                                    text = "+$extraErrorCount 个其他报错",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = primary.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(
                        text = "立即重试",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (onEditAccount != null) {
                    TextButton(onClick = onEditAccount, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text(
                            text = "修改配置",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableMessageRowItem(
    message: FfiMessageSummary,
    aliasDomains: List<String>,
    nowSec: Long,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onToggleRead: (Boolean) -> Unit,
    onToggleStarred: (Boolean) -> Unit,
) {
    val latestMessage by rememberUpdatedState(message)
    val latestToggleRead by rememberUpdatedState(onToggleRead)
    val latestToggleStarred by rememberUpdatedState(onToggleStarred)
    val tokens = MailDockThemeTokens.colors

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { target ->
            when (target) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    latestToggleRead(!latestMessage.isReadLocal)
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    latestToggleStarred(!latestMessage.isStarred)
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        },
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = true,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val bgColor = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> tokens.linkContainer
                SwipeToDismissBoxValue.EndToStart -> tokens.securityContainer
                SwipeToDismissBoxValue.Settled -> Color.Transparent
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .padding(horizontal = 20.dp),
            ) {
                if (direction == SwipeToDismissBoxValue.StartToEnd) {
                    val markAsRead = !message.isReadLocal
                    Row(
                        modifier = Modifier.align(Alignment.CenterStart),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (markAsRead) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread,
                            contentDescription = null,
                            tint = tokens.linkContent,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = if (markAsRead) "标为已读" else "标为未读",
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.linkContent,
                        )
                    }
                } else if (direction == SwipeToDismissBoxValue.EndToStart) {
                    val willStar = !message.isStarred
                    Row(
                        modifier = Modifier.align(Alignment.CenterEnd),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (willStar) "加星标" else "取消星标",
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.securityContent,
                        )
                        Icon(
                            imageVector = if (willStar) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = null,
                            tint = tokens.starAccent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        },
        content = {
            MessageRowItem(
                message = message,
                aliasDomains = aliasDomains,
                nowSec = nowSec,
                onClick = onClick,
                onCopyOtp = onCopyOtp,
                onToggleStarred = { onToggleStarred(!message.isStarred) },
            )
        },
    )
}

@Composable
private fun MessageRowItem(
    message: FfiMessageSummary,
    aliasDomains: List<String>,
    nowSec: Long,
    onClick: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onToggleStarred: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val unread = !message.isReadLocal
    val highlightUnreadSecurity = unread && message.category == FfiMailCategory.SECURITY
    val securityAccentColor = tokens.securityAccent

    val accountDotColor = parseComposeColor(message.accountColor, MaterialTheme.colorScheme.primary)
    val recipientAlias = remember(message.toRaw, message.accountEmail, aliasDomains) {
        extractRecipientAlias(message.toRaw, message.accountEmail, aliasDomains)
    }
    val showCategoryPill = message.category != FfiMailCategory.GENERAL && message.category != FfiMailCategory.OTP
    val showActionLinkPill = !showCategoryPill && message.hasActionLink && message.otpCode.isNullOrBlank()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .drawBehind {
                if (highlightUnreadSecurity) {
                    drawRect(
                        color = securityAccentColor,
                        topLeft = Offset.Zero,
                        size = Size(3.dp.toPx(), size.height),
                    )
                }
            }
            .clickable(onClick = onClick)
            .padding(start = 18.dp, end = 12.dp, top = 13.dp, bottom = 13.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (unread) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (highlightUnreadSecurity) tokens.securityAccent else tokens.unreadDot),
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
                text = formatRelativeTimeZh(message.dateTs, nowMs = nowSec * 1000L),
                style = MaterialTheme.typography.bodySmall,
                color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleStarred),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (message.isStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = if (message.isStarred) "取消星标" else "加星标",
                    tint = if (message.isStarred) tokens.starAccent
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        Text(
            text = message.subject.ifBlank { "(无主题)" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 6.dp),
        )

        if (message.snippet.isNotBlank()) {
            Text(
                text = message.snippet,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 6.dp),
            )
        }

        // Quiet single metadata line: minimal account dot + label, optional recipient alias, and at most one semantic tag.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = if (recipientAlias == null) {
                    Modifier.weight(1f, fill = false)
                } else {
                    Modifier.widthIn(max = 112.dp)
                },
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accountDotColor),
                )
                Text(
                    text = message.accountLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (recipientAlias != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        text = "→ $recipientAlias",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
            if (showCategoryPill) {
                CategoryPill(category = message.category)
            } else if (showActionLinkPill) {
                ActionLinkPill()
            }
        }

        val otp = message.otpCode
        if (!otp.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            InlineOtpChip(
                otpCode = otp,
                dateTs = message.dateTs,
                nowSec = nowSec,
                onCopy = { onCopyOtp(otp) },
            )
        }
    }
}

@Composable
private fun EmptyMailboxPlaceholder(
    viewMode: MailboxViewMode,
    hasFilters: Boolean,
    onClearFilters: () -> Unit,
    onSync: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = if (!hasFilters && viewMode == MailboxViewMode.Starred) {
                Icons.Outlined.StarOutline
            } else {
                Icons.Outlined.MailOutline
            },
            contentDescription = null,
            tint = if (!hasFilters && viewMode == MailboxViewMode.Starred) {
                tokens.starAccent.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = when {
                hasFilters -> "没有匹配的邮件"
                viewMode == MailboxViewMode.Starred -> "暂无星标邮件"
                viewMode == MailboxViewMode.AllUnread -> "全部邮件已读"
                else -> "${viewMode.label}为空"
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = when {
                hasFilters -> "试试清除分类筛选或搜索关键词"
                viewMode == MailboxViewMode.Starred ->
                    "星标邮件仅保存在本地且免受自动清理保护（适合永久保留激活码、恢复码与重要账单）"
                viewMode == MailboxViewMode.AllUnread -> "当前范围内没有未读邮件，下拉可检查新到达邮件"
                else -> "下拉刷新即可从服务器拉取最新邮件"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        when {
            hasFilters -> TextButton(onClick = onClearFilters) { Text("清除筛选") }
            viewMode != MailboxViewMode.Starred -> TextButton(onClick = onSync) { Text("立即同步") }
        }
    }
}
