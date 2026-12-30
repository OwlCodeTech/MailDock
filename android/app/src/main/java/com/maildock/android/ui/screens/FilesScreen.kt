package com.maildock.android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.AccountBadgePill
import com.maildock.android.ui.components.AttachmentThumbnailBox
import com.maildock.android.ui.components.ImagePreviewDialog
import com.maildock.android.ui.components.LiquidGlassPill
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.LocalFloatingNavBarClearance
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.attachmentFileKindLabel
import com.maildock.android.ui.util.exportLocalAttachmentToUri
import com.maildock.android.ui.util.formatByteSize
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.isLocalAttachmentAvailable
import com.maildock.android.ui.util.openLocalAttachment
import com.maildock.android.ui.util.parseComposeColor
import com.maildock.android.ui.util.shareLocalAttachment
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiAttachmentCacheStats
import uniffi.maildock_uniffi.FfiAttachmentFileKind
import uniffi.maildock_uniffi.FfiAttachmentSummary

private val FileKindChoices = listOf(
    null,
    FfiAttachmentFileKind.IMAGE,
    FfiAttachmentFileKind.VIDEO,
    FfiAttachmentFileKind.DOCUMENT,
    FfiAttachmentFileKind.AUDIO,
    FfiAttachmentFileKind.ARCHIVE,
    FfiAttachmentFileKind.OTHER,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(
    viewModel: MailDockViewModel,
    showBackButton: Boolean = false,
    onBack: () -> Unit = {},
    onOpenMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = MailDockThemeTokens.colors

    val accounts by viewModel.accounts.collectAsState()
    val state by viewModel.filesState.collectAsState()
    val bottomClearance = LocalFloatingNavBarClearance.current

    var searchExpanded by remember { mutableStateOf(state.searchQuery.isNotEmpty()) }
    var showClearCacheDialog by remember { mutableStateOf(false) }
    var previewImageAttachment by remember { mutableStateOf<FfiAttachmentSummary?>(null) }
    var pendingSaveAttachment by remember { mutableStateOf<FfiAttachmentSummary?>(null) }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val att = pendingSaveAttachment
        pendingSaveAttachment = null
        val path = att?.localPath
        if (uri == null || path == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = exportLocalAttachmentToUri(context, path, uri)
            viewModel.emitSnackbar(if (ok) "已另存到手机" else "另存文件失败")
        }
    }

    LaunchedEffect(Unit) {
        viewModel.loadAttachmentsPage(reset = true)
    }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember(state.items.size, state.hasMore, state.isLoadingMore) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.hasMore && !state.isLoadingMore && state.items.isNotEmpty() &&
                lastVisible >= state.items.size - 5
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadAttachmentsPage(reset = false)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        LiquidGlassTopBar(
            navigationIcon = if (showBackButton) {
                {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            } else {
                null
            },
            title = { Text("文件", style = MaterialTheme.typography.titleLarge) },
            actions = {
                IconButton(onClick = {
                    if (searchExpanded && state.searchQuery.isNotEmpty()) {
                        viewModel.setFilesSearchQuery("")
                    }
                    searchExpanded = !searchExpanded
                }) {
                    Icon(
                        imageVector = if (searchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                        contentDescription = "搜索文件",
                    )
                }
                IconButton(
                    onClick = { viewModel.loadAttachmentsPage(reset = true) },
                    enabled = !state.isLoading,
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新附件列表")
                }
            },
        )

        if (searchExpanded) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::setFilesSearchQuery,
                placeholder = { Text("搜索文件名、类型或所属邮件主题…") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setFilesSearchQuery("") }) {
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

        // Local Cache Summary Card
        state.cacheStats?.let { stats ->
            CacheSummaryBanner(
                stats = stats,
                onClearCache = { showClearCacheDialog = true },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }

        // Horizontal Mailbox Filter Chips
        if (accounts.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = state.accountId == null,
                    onClick = { viewModel.setFilesAccountFilter(null) },
                    label = { Text("全部邮箱", style = MaterialTheme.typography.labelMedium) },
                )
                accounts.forEach { acc ->
                    val dotColor = parseComposeColor(acc.color, MaterialTheme.colorScheme.primary)
                    FilterChip(
                        selected = state.accountId == acc.id,
                        onClick = { viewModel.setFilesAccountFilter(acc.id) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(dotColor),
                            )
                        },
                        label = {
                            Text(
                                text = acc.label.ifBlank { acc.email },
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }

        // Horizontal File Type Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            FileKindChoices.forEach { kind ->
                val selected = state.fileKind == kind
                LiquidGlassPill(
                    selected = selected,
                    onClick = { viewModel.setFilesKindFilter(kind) },
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = kind?.let { attachmentFileKindLabel(it) } ?: "全部",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Toggle Chips: All vs Downloaded Only
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LiquidGlassPill(
                selected = !state.downloadedOnly,
                onClick = { viewModel.setFilesDownloadedOnly(false) },
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "全部附件",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (!state.downloadedOnly) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (!state.downloadedOnly) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LiquidGlassPill(
                selected = state.downloadedOnly,
                onClick = { viewModel.setFilesDownloadedOnly(true) },
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "仅看已下载",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (state.downloadedOnly) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (state.downloadedOnly) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)

        if (!state.errorMessage.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = state.errorMessage.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        when {
            state.isLoading && state.items.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            state.items.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(48.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (state.downloadedOnly) "暂无已下载的本地附件" else "暂无邮件附件",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (state.downloadedOnly) {
                            "切换到「全部附件」后可按需从邮箱服务器只读下载所需文件。"
                        } else {
                            "同步包含附件的邮件后，图片、文档、视频与压缩包会自动归档在这里，按需下载不占空间。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = 10.dp,
                        bottom = bottomClearance + 20.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.items, key = { it.id }) { att ->
                        AttachmentHubCard(
                            attachment = att,
                            isDownloading = att.id in state.downloadingIds,
                            onDownload = {
                                scope.launch {
                                    viewModel.downloadAttachment(att.id)
                                        .onSuccess { updated ->
                                            viewModel.emitSnackbar("已下载 ${updated.filename}")
                                        }
                                        .onFailure { err ->
                                            viewModel.emitSnackbar("下载失败：${viewModel.friendlyError(err)}")
                                        }
                                }
                            },
                            onOpenOrPreview = {
                                val path = att.localPath
                                if (path == null || !isLocalAttachmentAvailable(path)) {
                                    viewModel.emitSnackbar("本地文件不存在，请重新下载")
                                } else if (att.fileKind == FfiAttachmentFileKind.IMAGE) {
                                    previewImageAttachment = att
                                } else if (!openLocalAttachment(context, path, att.mimeType)) {
                                    viewModel.emitSnackbar("未找到可打开此文件的应用")
                                }
                            },
                            onShare = {
                                val path = att.localPath
                                if (path == null || !shareLocalAttachment(context, path, att.mimeType, att.filename)) {
                                    viewModel.emitSnackbar("无法分享此文件")
                                }
                            },
                            onSaveAs = {
                                if (isLocalAttachmentAvailable(att.localPath)) {
                                    pendingSaveAttachment = att
                                    saveDocumentLauncher.launch(att.filename)
                                } else {
                                    viewModel.emitSnackbar("请先下载此附件")
                                }
                            },
                            onDeleteLocal = {
                                scope.launch {
                                    viewModel.deleteLocalAttachment(att.id)
                                        .onSuccess { freed ->
                                            viewModel.emitSnackbar("已删除本地文件（释放 ${formatByteSize(freed.toLong())}）")
                                        }
                                        .onFailure { err ->
                                            viewModel.emitSnackbar("删除失败：${viewModel.friendlyError(err)}")
                                        }
                                }
                            },
                            onOpenSourceMessage = att.messageId?.let { msgId -> { onOpenMessage(msgId) } },
                        )
                    }
                    if (state.isLoadingMore) {
                        item(key = "files_loading_more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            }
                        }
                    } else if (!state.hasMore && state.items.isNotEmpty()) {
                        item(key = "files_end_footer") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .navigationBarsPadding()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "已显示全部 ${state.items.size} 个附件",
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

    if (showClearCacheDialog) {
        AlertDialog(
            onDismissRequest = { showClearCacheDialog = false },
            title = { Text("清理本地附件缓存？") },
            text = {
                Text("仅清理手机本地已下载文件，绝不删除邮箱服务器上的邮件或附件。之后随时可重新按需下载。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearCacheDialog = false
                    scope.launch {
                        viewModel.clearLocalAttachmentCache(state.accountId)
                            .onSuccess { freed ->
                                viewModel.emitSnackbar("已清理本地缓存，释放 ${formatByteSize(freed.toLong())}")
                            }
                            .onFailure { err ->
                                viewModel.emitSnackbar("清理失败：${viewModel.friendlyError(err)}")
                            }
                    }
                }) {
                    Text("确认清理", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    previewImageAttachment?.let { imgAtt ->
        ImagePreviewDialog(
            attachment = imgAtt,
            onDismiss = { previewImageAttachment = null },
            onOpenExternal = {
                val path = imgAtt.localPath
                if (path == null || !openLocalAttachment(context, path, imgAtt.mimeType)) {
                    viewModel.emitSnackbar("未找到可打开此图片的应用")
                }
            },
            onShare = {
                val path = imgAtt.localPath
                if (path == null || !shareLocalAttachment(context, path, imgAtt.mimeType, imgAtt.filename)) {
                    viewModel.emitSnackbar("无法分享此图片")
                }
            },
            onSaveAs = {
                pendingSaveAttachment = imgAtt
                saveDocumentLauncher.launch(imgAtt.filename)
            },
        )
    }
}

@Composable
private fun CacheSummaryBanner(
    stats: FfiAttachmentCacheStats,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "共 ${stats.totalCount} 个邮件附件 · 已下载 ${stats.downloadedCount} 个（${formatByteSize(stats.downloadedBytes.toLong())}）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onClearCache,
                enabled = stats.downloadedCount > 0u,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CleaningServices,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("清理本地缓存", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun AttachmentHubCard(
    attachment: FfiAttachmentSummary,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onOpenOrPreview: () -> Unit,
    onShare: () -> Unit,
    onSaveAs: () -> Unit,
    onDeleteLocal: () -> Unit,
    onOpenSourceMessage: (() -> Unit)?,
) {
    val tokens = MailDockThemeTokens.colors
    val isDownloaded = isLocalAttachmentAvailable(attachment.localPath)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod ->
                if (isDownloaded) mod.clickable(onClick = onOpenOrPreview) else mod
            },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AttachmentThumbnailBox(attachment = attachment, size = 56.dp)
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = attachment.filename,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!attachment.messageSubject.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.let { mod ->
                                if (onOpenSourceMessage != null) mod.clickable(onClick = onOpenSourceMessage) else mod
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MailOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = attachment.messageSubject.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AccountBadgePill(
                            label = attachment.accountLabel,
                            colorHex = attachment.accountColor,
                        )
                        Text(
                            text = "${formatByteSize(attachment.sizeBytes.toLong())} · ${formatRelativeTimeZh(attachment.downloadedAt ?: attachment.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            HorizontalDivider(color = tokens.subtleBorder)

            if (!isDownloaded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${attachmentFileKindLabel(attachment.fileKind)} · 仅在邮箱服务器（按需只读下载）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onDownload,
                        enabled = !isDownloading,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    ) {
                        if (isDownloading) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("下载中", style = MaterialTheme.typography.labelMedium)
                        } else {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("下载", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilledTonalButton(
                        onClick = onOpenOrPreview,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(
                            imageVector = if (attachment.fileKind == FfiAttachmentFileKind.IMAGE) {
                                Icons.Outlined.Visibility
                            } else {
                                Icons.Outlined.OpenInNew
                            },
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (attachment.fileKind == FfiAttachmentFileKind.IMAGE) "预览" else "打开",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    OutlinedButton(
                        onClick = onShare,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("分享", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onSaveAs,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("另存", style = MaterialTheme.typography.labelMedium)
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(
                        onClick = onDeleteLocal,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除本地",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}
