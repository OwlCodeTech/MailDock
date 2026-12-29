package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.AccountBadgePill
import com.maildock.android.ui.components.PinnedOtpHeroCard
import com.maildock.android.ui.components.ZeroAccountOnboardingCard
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.copyOtpToClipboard
import com.maildock.android.ui.util.formatRelativeTimeZh
import uniffi.maildock_uniffi.FfiMessageSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtpFeedScreen(
    viewModel: MailDockViewModel,
    onOpenMessage: (String) -> Unit,
    onOpenScanTransfer: () -> Unit,
    onOpenAddAccount: () -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsState()
    val state by viewModel.otpState.collectAsState()
    val isSyncing by viewModel.isSyncing.collectAsState()

    val listState = rememberLazyListState()
    val shouldLoadMore by remember(state.messages.size, state.hasMore, state.isLoadingMore) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.hasMore && !state.isLoadingMore && state.messages.isNotEmpty() &&
                lastVisible >= state.messages.size - 5
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadOtpPage(reset = false)
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            title = {
                Column {
                    Text("验证码流", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "15 分钟内高亮有效 · 敏感剪贴板保护",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = { viewModel.syncAllInbox() },
                    enabled = !isSyncing && accounts.isNotEmpty(),
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "同步全部邮箱")
                }
            },
        )

        PullToRefreshBox(
            isRefreshing = isSyncing,
            onRefresh = { if (accounts.isNotEmpty()) viewModel.syncAllInbox() else viewModel.loadInitial() },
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text("暂无验证码邮件", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "收到登录、验证或安全码邮件时会自动提取并置顶显示",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = viewModel::syncAllInbox) { Text("立即检查新邮件") }
                    }
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(state.messages, key = { it.id }) { msg ->
                            OtpFeedCard(
                                message = msg,
                                onOpen = { onOpenMessage(msg.id) },
                                onCopy = { code ->
                                    copyOtpToClipboard(context, code)
                                    viewModel.emitSnackbar("验证码 $code 已复制")
                                },
                            )
                        }
                        if (state.isLoadingMore) {
                            item(key = "otp_loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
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
private fun OtpFeedCard(
    message: FfiMessageSummary,
    onOpen: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val otp = message.otpCode ?: return
    val tokens = MailDockThemeTokens.colors

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            PinnedOtpHeroCard(
                otpCode = otp,
                dateTs = message.dateTs,
                onCopy = { onCopy(otp) },
            )
            Column(
                modifier = Modifier.padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AccountBadgePill(
                        label = message.accountLabel,
                        colorHex = message.accountColor,
                    )
                    Text(
                        text = formatRelativeTimeZh(message.dateTs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = message.fromName.ifBlank { message.fromEmail },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = message.subject.ifBlank { "(无主题)" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
