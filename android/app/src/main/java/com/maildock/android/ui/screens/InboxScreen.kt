package com.maildock.android.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.ActionLinkPill
import com.maildock.android.ui.components.CategoryPill
import com.maildock.android.ui.components.InlineOtpChip
import com.maildock.android.ui.components.LiquidGlassPill
import com.maildock.android.ui.components.LiquidGlassSurface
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
import com.maildock.android.ui.util.senderMatchesRuleList
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMailCategory
import uniffi.maildock_uniffi.FfiMessageSummary
import kotlin.math.abs
import kotlin.math.roundToInt

private val CategoryChoices = listOf(
    null,
    FfiMailCategory.OTP,
    FfiMailCategory.SECURITY,
    FfiMailCategory.BILLING,
    FfiMailCategory.ORDER,
    FfiMailCategory.PROMOTION,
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
    onCompose: () -> Unit,
    onReplyMessage: (String) -> Unit,
    onReplyAllMessage: (String) -> Unit,
    onForwardMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val state by viewModel.inboxState.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()
    val isEmptyingTrash by viewModel.isEmptyingTrash.collectAsState()
    val syncErrors by viewModel.syncErrors.collectAsState()
    val aliasDomains = settings?.aliasDomains.orEmpty()
    val nowSec = rememberNowSecTicker()

    var searchExpanded by remember { mutableStateOf(state.searchQuery.isNotEmpty()) }
    var actionSheetMessage by remember { mutableStateOf<FfiMessageSummary?>(null) }
    var pendingPermanentDeleteMessage by remember { mutableStateOf<FfiMessageSummary?>(null) }
    var showEmptyTrashConfirm by remember { mutableStateOf(false) }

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

    Box(Modifier.fillMaxSize()) {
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
            if (state.viewMode == MailboxViewMode.MoreFolder(FfiFolderKind.TRASH)) {
                TrashActionBanner(
                    isEmpty = state.messages.isEmpty(),
                    isEmptying = isEmptyingTrash,
                    onRequestEmptyTrash = { showEmptyTrashConfirm = true },
                )
                HorizontalDivider(
                    thickness = 0.6.dp,
                    color = MailDockThemeTokens.colors.subtleBorder,
                )
            }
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
                            top = 8.dp,
                            bottom = bottomClearance + 88.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(state.messages, key = { it.id }) { msg ->
                            SwipeableMessageRowItem(
                                message = msg,
                                aliasDomains = aliasDomains,
                                nowSec = nowSec,
                                onClick = {
                                    if (!msg.isReadLocal) {
                                        viewModel.markMessageOpenedInState(msg.id)
                                    }
                                    onOpenMessage(msg.id)
                                },
                                onLongPress = { actionSheetMessage = msg },
                                onCopyOtp = { code ->
                                    copyOtpToClipboard(context, code)
                                    viewModel.emitSnackbar("验证码 $code 已复制")
                                },
                                onToggleRead = { nextRead ->
                                    viewModel.toggleMessageRead(msg.id, nextRead)
                                    viewModel.emitSnackbar(if (nextRead) "已标为已读" else "已标为未读")
                                },
                                onToggleStarred = { nextStarred ->
                                    viewModel.toggleMessageStarred(msg.id, nextStarred)
                                    viewModel.emitSnackbar(if (nextStarred) "已加星标" else "已取消星标")
                                },
                                onDeleteImmediate = {
                                    viewModel.deleteMessage(msg.id)
                                },
                                onRequestPermanentDelete = {
                                    pendingPermanentDeleteMessage = msg
                                },
                                onRestoreFromTrash = {
                                    viewModel.restoreMessage(msg.id)
                                },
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

        if (accounts.isNotEmpty()) {
            LiquidGlassComposeFab(
                onClick = onCompose,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = bottomClearance + 18.dp),
            )
        }
    }

    actionSheetMessage?.let { targetMsg ->
        MessageQuickActionsSheet(
            message = targetMsg,
            vipSenders = settings?.vipSenders.orEmpty(),
            mutedSenders = settings?.mutedSenders.orEmpty(),
            onDismiss = { actionSheetMessage = null },
            onCopyOtp = { code ->
                actionSheetMessage = null
                copyOtpToClipboard(context, code)
                viewModel.emitSnackbar("验证码 $code 已复制")
            },
            onReply = {
                actionSheetMessage = null
                onReplyMessage(targetMsg.id)
            },
            onReplyAll = {
                actionSheetMessage = null
                onReplyAllMessage(targetMsg.id)
            },
            onForward = {
                actionSheetMessage = null
                onForwardMessage(targetMsg.id)
            },
            onToggleRead = {
                actionSheetMessage = null
                val nextRead = !targetMsg.isReadLocal
                viewModel.toggleMessageRead(targetMsg.id, nextRead)
                viewModel.emitSnackbar(if (nextRead) "已标为已读" else "已标为未读")
            },
            onToggleStarred = {
                actionSheetMessage = null
                val nextStarred = !targetMsg.isStarred
                viewModel.toggleMessageStarred(targetMsg.id, nextStarred)
                viewModel.emitSnackbar(if (nextStarred) "已加星标" else "已取消星标")
            },
            onSearchSender = {
                actionSheetMessage = null
                searchExpanded = true
                viewModel.setSearchQuery(targetMsg.fromEmail)
            },
            onToggleVipSender = {
                actionSheetMessage = null
                viewModel.toggleVipSender(targetMsg.fromEmail)
            },
            onToggleMutedSender = {
                actionSheetMessage = null
                viewModel.toggleMutedSender(targetMsg.fromEmail)
            },
            onRestoreFromTrash = {
                actionSheetMessage = null
                viewModel.restoreMessage(targetMsg.id)
            },
            onDelete = {
                actionSheetMessage = null
                if (targetMsg.folder == FfiFolderKind.TRASH) {
                    pendingPermanentDeleteMessage = targetMsg
                } else {
                    viewModel.deleteMessage(targetMsg.id)
                }
            },
        )
    }

    if (showEmptyTrashConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyTrashConfirm = false },
            title = { Text("清空回收站") },
            text = {
                Text("确定彻底清空「$scopeTitle · 回收站」吗？将同步永久删除邮箱服务器回收站中的全部邮件，删除后无法恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyTrashConfirm = false
                        viewModel.emptyTrashCurrentScope()
                    },
                ) {
                    Text("彻底清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyTrashConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }

    pendingPermanentDeleteMessage?.let { targetMsg ->
        AlertDialog(
            onDismissRequest = { pendingPermanentDeleteMessage = null },
            title = { Text("彻底删除邮件？") },
            text = {
                Text("将从本机与服务器回收站永久删除「${targetMsg.subject.ifBlank { "(无主题)" }}」，此操作无法恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingPermanentDeleteMessage = null
                        viewModel.deleteMessage(targetMsg.id)
                    },
                ) {
                    Text("彻底删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingPermanentDeleteMessage = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun LiquidGlassComposeFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LiquidGlassSurface(
        modifier = modifier
            .size(56.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        elevated = true,
        shadowElevation = 14.dp,
        accentWashAlpha = 1.25f,
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = "写邮件",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageQuickActionsSheet(
    message: FfiMessageSummary,
    vipSenders: List<String>,
    mutedSenders: List<String>,
    onDismiss: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onReply: () -> Unit,
    onReplyAll: () -> Unit,
    onForward: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleStarred: () -> Unit,
    onSearchSender: () -> Unit,
    onToggleVipSender: () -> Unit,
    onToggleMutedSender: () -> Unit,
    onRestoreFromTrash: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isTrash = message.folder == FfiFolderKind.TRASH
    val isExactVip = remember(message.fromEmail, vipSenders) {
        senderMatchesRuleList(message.fromEmail, vipSenders).exact
    }
    val isExactMuted = remember(message.fromEmail, mutedSenders) {
        senderMatchesRuleList(message.fromEmail, mutedSenders).exact
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.glassElevatedSurface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = message.fromName.ifBlank { message.fromEmail },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = message.subject.ifBlank { "(无主题)" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)

            val otp = message.otpCode?.takeIf { it.isNotBlank() }
            if (otp != null) {
                QuickActionSheetRow(
                    icon = Icons.Outlined.ContentCopy,
                    label = "复制验证码（$otp）",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = { onCopyOtp(otp) },
                )
            }
            QuickActionSheetRow(
                icon = Icons.AutoMirrored.Outlined.Reply,
                label = "回复",
                onClick = onReply,
            )
            QuickActionSheetRow(
                icon = Icons.AutoMirrored.Outlined.ReplyAll,
                label = "回复全部",
                onClick = onReplyAll,
            )
            QuickActionSheetRow(
                icon = Icons.AutoMirrored.Outlined.Forward,
                label = "转发",
                onClick = onForward,
            )
            HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)
            QuickActionSheetRow(
                icon = if (message.isReadLocal) Icons.Outlined.MarkEmailUnread else Icons.Outlined.MarkEmailRead,
                label = if (message.isReadLocal) "标为未读" else "标为已读",
                onClick = onToggleRead,
            )
            QuickActionSheetRow(
                icon = if (message.isStarred) Icons.Outlined.StarOutline else Icons.Filled.Star,
                label = if (message.isStarred) "取消星标" else "加星标",
                tint = if (message.isStarred) MaterialTheme.colorScheme.onSurface else tokens.starAccent,
                onClick = onToggleStarred,
            )
            if (message.fromEmail.isNotBlank()) {
                QuickActionSheetRow(
                    icon = Icons.Outlined.PersonSearch,
                    label = "查看该发件人往来邮件",
                    onClick = onSearchSender,
                )
                QuickActionSheetRow(
                    icon = Icons.Outlined.NotificationsActive,
                    label = if (isExactVip) "取消重要发件人" else "设为重要发件人 (VIP)",
                    tint = if (isExactVip) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = onToggleVipSender,
                )
                QuickActionSheetRow(
                    icon = if (isExactMuted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                    label = if (isExactMuted) "取消静音此发件人" else "静音此发件人通知",
                    tint = if (isExactMuted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    onClick = onToggleMutedSender,
                )
            }
            HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)
            if (isTrash) {
                QuickActionSheetRow(
                    icon = Icons.Outlined.RestoreFromTrash,
                    label = "放回原处",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = onRestoreFromTrash,
                )
            }
            QuickActionSheetRow(
                icon = Icons.Outlined.DeleteOutline,
                label = if (isTrash) "彻底删除" else "移至回收站",
                tint = MaterialTheme.colorScheme.error,
                onClick = onDelete,
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun QuickActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
            fontWeight = FontWeight.Medium,
        )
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
private fun TrashActionBanner(
    isEmpty: Boolean,
    isEmptying: Boolean,
    onRequestEmptyTrash: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "回收站中的邮件可右滑放回原处，或一键清空",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(
            onClick = onRequestEmptyTrash,
            enabled = !isEmpty && !isEmptying,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(
                1.dp,
                if (!isEmpty && !isEmptying) {
                    MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = if (!isEmpty && !isEmptying) {
                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                } else {
                    Color.Transparent
                },
                contentColor = MaterialTheme.colorScheme.error,
                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            if (isEmptying) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.DeleteSweep,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = if (isEmptying) "清空中…" else "清空回收站",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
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

@Composable
private fun SwipeableMessageRowItem(
    message: FfiMessageSummary,
    aliasDomains: List<String>,
    nowSec: Long,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onToggleRead: (Boolean) -> Unit,
    onToggleStarred: (Boolean) -> Unit,
    onDeleteImmediate: () -> Unit,
    onRequestPermanentDelete: () -> Unit,
    onRestoreFromTrash: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val offsetX = remember(message.id) { Animatable(0f) }
    // Track discrete gesture stage for clean haptic transitions:
    // -1 = left delete armed, 0 = neutral,
    // In Trash: 1 = right restore armed;
    // Outside Trash: 1 = right read/unread armed, 2 = right star/unstar armed.
    var armedStage by remember(message.id) { mutableIntStateOf(0) }
    val isTrash = message.folder == FfiFolderKind.TRASH
    val cardShape = RoundedCornerShape(16.dp)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        val widthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
        val leftDeleteThreshold = widthPx * 0.35f
        val rightRestoreThreshold = widthPx * 0.30f
        val rightStage1Threshold = widthPx * 0.15f
        val rightStage2Threshold = widthPx * 0.42f
        val maxRightDrag = widthPx * 0.62f

        val currentOffset = offsetX.value
        val leftProgress = if (currentOffset < 0f) (abs(currentOffset) / leftDeleteThreshold).coerceIn(0f, 1.25f) else 0f
        val leftArmed = currentOffset <= -leftDeleteThreshold
        val rightRestoreArmed = isTrash && currentOffset >= rightRestoreThreshold
        val rightStage = when {
            isTrash -> if (rightRestoreArmed) 1 else 0
            currentOffset >= rightStage2Threshold -> 2
            currentOffset >= rightStage1Threshold -> 1
            else -> 0
        }

        val targetBgColor = when {
            currentOffset < -4f -> {
                if (leftArmed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.errorContainer
            }
            currentOffset > 4f -> {
                if (isTrash) {
                    if (rightRestoreArmed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.primaryContainer
                } else {
                    when (rightStage) {
                        2 -> if (tokens.isDark) Color(0xFF78350F) else Color(0xFFFEF3C7)
                        else -> MaterialTheme.colorScheme.primaryContainer
                    }
                }
            }
            else -> Color.Transparent
        }
        val animatedBgColor by animateColorAsState(
            targetValue = targetBgColor,
            label = "swipe_bg_color",
        )

        val dragState = rememberDraggableState { delta ->
            scope.launch {
                val rawNext = offsetX.value + delta
                val dampedNext = when {
                    isTrash && rawNext > widthPx -> widthPx
                    !isTrash && rawNext > rightStage2Threshold -> {
                        val excess = rawNext - rightStage2Threshold
                        (rightStage2Threshold + excess * 0.45f).coerceAtMost(maxRightDrag)
                    }
                    rawNext < -widthPx -> -widthPx
                    else -> rawNext
                }
                offsetX.snapTo(dampedNext)

                val nextStage = if (isTrash) {
                    when {
                        dampedNext <= -leftDeleteThreshold -> -1
                        dampedNext >= rightRestoreThreshold -> 1
                        else -> 0
                    }
                } else {
                    when {
                        dampedNext <= -leftDeleteThreshold -> -1
                        dampedNext >= rightStage2Threshold -> 2
                        dampedNext >= rightStage1Threshold -> 1
                        else -> 0
                    }
                }
                if (nextStage != armedStage) {
                    if (nextStage != 0) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    armedStage = nextStage
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape),
        ) {
            // Swipe Action Background Pill
            if (abs(currentOffset) > 2f) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(cardShape)
                        .background(animatedBgColor)
                        .padding(horizontal = 20.dp),
                ) {
                    if (currentOffset < 0f) {
                        val contentColor = if (leftArmed) {
                            MaterialTheme.colorScheme.onError
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        }
                        val iconScale = (0.82f + 0.26f * leftProgress.coerceIn(0f, 1f)).coerceIn(0.82f, 1.08f)
                        val labelText = when {
                            isTrash && leftArmed -> "彻底删除"
                            leftArmed -> "松手删除"
                            else -> "滑动删除"
                        }
                        Row(
                            modifier = Modifier.align(Alignment.CenterEnd),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = contentColor,
                            )
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = labelText,
                                tint = contentColor,
                                modifier = Modifier
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                            )
                        }
                    } else if (isTrash) {
                        val contentColor = if (rightRestoreArmed) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        }
                        val rightProgress = (currentOffset / rightRestoreThreshold).coerceIn(0f, 1f)
                        val iconScale = (0.82f + 0.26f * rightProgress).coerceIn(0.82f, 1.08f)
                        val labelText = if (rightRestoreArmed) "松手放回原处" else "滑动放回原处"
                        Row(
                            modifier = Modifier.align(Alignment.CenterStart),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.RestoreFromTrash,
                                contentDescription = labelText,
                                tint = contentColor,
                                modifier = Modifier
                                    .size(22.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                            )
                            Text(
                                text = labelText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = contentColor,
                            )
                        }
                    } else {
                        val isStarStage = rightStage == 2
                        val rightProgress = if (isStarStage) 1f else (currentOffset / rightStage1Threshold).coerceIn(0f, 1f)
                        val iconScale = (0.84f + 0.22f * rightProgress).coerceIn(0.84f, 1.06f)
                        val (icon, label, fgColor) = if (isStarStage) {
                            val willStar = !message.isStarred
                            Triple(
                                if (willStar) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                if (willStar) "加星标" else "取消星标",
                                if (tokens.isDark) Color(0xFFFDE68A) else Color(0xFFB45309),
                            )
                        } else {
                            val markRead = !message.isReadLocal
                            Triple(
                                if (markRead) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread,
                                if (markRead) "标为已读" else "标为未读",
                                MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Row(
                            modifier = Modifier.align(Alignment.CenterStart),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = fgColor,
                                modifier = Modifier
                                    .size(21.dp)
                                    .graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fgColor,
                            )
                        }
                    }
                }
            }

            // Foreground Message Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        onDragStopped = {
                            val finalOffset = offsetX.value
                            armedStage = 0
                            scope.launch {
                                when {
                                    finalOffset <= -leftDeleteThreshold -> {
                                        if (isTrash) {
                                            offsetX.animateTo(
                                                0f,
                                                spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                                            )
                                            onRequestPermanentDelete()
                                        } else {
                                            offsetX.animateTo(-widthPx, tween(durationMillis = 180))
                                            onDeleteImmediate()
                                        }
                                    }
                                    isTrash && finalOffset >= rightRestoreThreshold -> {
                                        offsetX.animateTo(widthPx, tween(durationMillis = 180))
                                        onRestoreFromTrash()
                                    }
                                    !isTrash && finalOffset >= rightStage2Threshold -> {
                                        onToggleStarred(!message.isStarred)
                                        offsetX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                    !isTrash && finalOffset >= rightStage1Threshold -> {
                                        onToggleRead(!message.isReadLocal)
                                        offsetX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                    else -> {
                                        offsetX.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
                                        )
                                    }
                                }
                            }
                        },
                    ),
            ) {
                MessageRowItem(
                    message = message,
                    aliasDomains = aliasDomains,
                    nowSec = nowSec,
                    onClick = onClick,
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPress()
                    },
                    onCopyOtp = onCopyOtp,
                    onToggleStarred = { onToggleStarred(!message.isStarred) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRowItem(
    message: FfiMessageSummary,
    aliasDomains: List<String>,
    nowSec: Long,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onToggleStarred: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val unread = !message.isReadLocal
    val highlightUnreadSecurity = unread && message.category == FfiMailCategory.SECURITY
    val securityAccentColor = tokens.securityAccent

    val recipientAlias = remember(message.toRaw, message.accountEmail, aliasDomains) {
        extractRecipientAlias(message.toRaw, message.accountEmail, aliasDomains)
    }
    val showCategoryPill = message.category != FfiMailCategory.GENERAL && message.category != FfiMailCategory.OTP
    val showActionLinkPill = !showCategoryPill && message.hasActionLink && message.otpCode.isNullOrBlank()
    val hasMetaRow = recipientAlias != null || showCategoryPill || showActionLinkPill

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = tokens.cardSurface,
        border = BorderStroke(0.75.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (highlightUnreadSecurity) {
                        drawRect(
                            color = securityAccentColor,
                            topLeft = Offset.Zero,
                            size = Size(3.dp.toPx(), size.height),
                        )
                    }
                }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongPress,
                )
                .padding(start = 15.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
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

            if (hasMetaRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
