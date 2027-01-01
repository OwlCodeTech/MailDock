package com.maildock.android.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.ReplyAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.AccountBadgePill
import com.maildock.android.ui.components.AttachmentThumbnailBox
import com.maildock.android.ui.components.CategoryPill
import com.maildock.android.ui.components.ImagePreviewDialog
import com.maildock.android.ui.components.LiquidGlassSurface
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.PinnedOtpHeroCard
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.attachmentFileKindLabel
import com.maildock.android.ui.util.copyOtpToClipboard
import com.maildock.android.ui.util.copyTextToClipboard
import com.maildock.android.ui.util.exportLocalAttachmentToUri
import com.maildock.android.ui.util.extractRecipientAlias
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.formatByteSize
import com.maildock.android.ui.util.formatFullTimestamp
import com.maildock.android.ui.util.isLocalAttachmentAvailable
import com.maildock.android.ui.util.openLocalAttachment
import com.maildock.android.ui.util.openSafeHttpsUrl
import com.maildock.android.ui.util.rememberNowSecTicker
import com.maildock.android.ui.util.shareLocalAttachment
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiActionLink
import uniffi.maildock_uniffi.FfiAttachmentFileKind
import uniffi.maildock_uniffi.FfiAttachmentSummary
import uniffi.maildock_uniffi.FfiFolderKind
import uniffi.maildock_uniffi.FfiMessageDetail
import uniffi.maildock_uniffi.FfiThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailScreen(
    messageId: String,
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
    onReply: (String) -> Unit,
    onReplyAll: (String) -> Unit,
    onForward: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val filesState by viewModel.filesState.collectAsState()
    val tokens = MailDockThemeTokens.colors
    val nowSec = rememberNowSecTicker()

    var previewImageAttachment by remember(messageId) { mutableStateOf<FfiAttachmentSummary?>(null) }
    var pendingSaveAttachment by remember(messageId) { mutableStateOf<FfiAttachmentSummary?>(null) }

    val saveAttachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val att = pendingSaveAttachment
        pendingSaveAttachment = null
        val path = att?.localPath
        if (uri == null || path == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = exportLocalAttachmentToUri(context, path, uri)
            viewModel.emitSnackbar(if (ok) "已保存到所选位置" else "保存文件失败")
        }
    }

    val isDarkApp = when (settings?.theme ?: FfiThemeMode.SYSTEM) {
        FfiThemeMode.SYSTEM -> isSystemInDarkTheme()
        FfiThemeMode.LIGHT -> false
        FfiThemeMode.DARK -> true
    }

    var detail by remember(messageId) { mutableStateOf<FfiMessageDetail?>(null) }
    var isLoading by remember(messageId) { mutableStateOf(true) }
    var errorMessage by remember(messageId) { mutableStateOf<String?>(null) }
    var showPermanentDeleteConfirm by remember(messageId) { mutableStateOf(false) }

    // Strict zero-WebView default unless user explicitly opts in or enabled backgroundHtmlDefault.
    var htmlMode by remember(messageId) { mutableStateOf(mobilePrefs.backgroundHtmlDefault) }
    val autoLoadRemoteImages = settings?.autoLoadRemoteImages ?: true
    var manualLoadRemoteImages by remember(messageId) { mutableStateOf(false) }
    val loadRemoteImages = autoLoadRemoteImages || manualLoadRemoteImages
    var darkReaderEnabled by remember(messageId, isDarkApp) { mutableStateOf(isDarkApp) }
    var userMarkedUnread by remember(messageId) { mutableStateOf(false) }

    LaunchedEffect(messageId, loadRemoteImages, darkReaderEnabled, htmlMode) {
        isLoading = true
        errorMessage = null
        val result = viewModel.loadMessageDetail(
            messageId = messageId,
            loadRemoteImages = loadRemoteImages,
            darkMode = htmlMode && darkReaderEnabled,
            preserveManualUnread = userMarkedUnread,
        )
        result.onSuccess { loaded ->
            detail = loaded
            isLoading = false
        }.onFailure { err ->
            errorMessage = viewModel.friendlyError(err)
            isLoading = false
        }
    }

    val current = detail
    val canShowHtml = current?.summary?.hasHtml == true && !current.sanitizedHtml.isNullOrBlank()

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
            title = {
                if (current != null) {
                    AccountBadgePill(
                        label = current.summary.accountLabel,
                        colorHex = current.summary.accountColor,
                    )
                } else {
                    Text("邮件详情", style = MaterialTheme.typography.titleMedium)
                }
            },
            actions = {
                if (current != null) {
                    val isStarred = current.summary.isStarred
                    IconButton(onClick = {
                        val nextStarred = !isStarred
                        detail = current.copy(summary = current.summary.copy(isStarred = nextStarred))
                        viewModel.toggleMessageStarred(current.summary.id, nextStarred) { ok ->
                            if (ok) {
                                viewModel.emitSnackbar(if (nextStarred) "已加星标（免受自动清理）" else "已取消星标")
                            } else {
                                detail = detail?.let {
                                    it.copy(summary = it.summary.copy(isStarred = isStarred))
                                }
                            }
                        }
                    }) {
                        Icon(
                            imageVector = if (isStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = if (isStarred) "取消星标" else "加星标",
                            tint = if (isStarred) tokens.starAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val isRead = current.summary.isReadLocal
                    IconButton(onClick = {
                        val nextRead = !isRead
                        userMarkedUnread = !nextRead
                        viewModel.markMessageRead(current.summary.id, nextRead)
                        detail = current.copy(summary = current.summary.copy(isReadLocal = nextRead))
                        viewModel.emitSnackbar(if (nextRead) "已标为已读" else "已标为未读")
                    }) {
                        Icon(
                            imageVector = if (isRead) Icons.Outlined.MarkEmailUnread else Icons.Outlined.Drafts,
                            contentDescription = if (isRead) "标为未读" else "标为已读",
                        )
                    }
                    if (current.summary.hasHtml) {
                        IconButton(onClick = { htmlMode = !htmlMode }) {
                            Icon(
                                imageVector = if (htmlMode) Icons.AutoMirrored.Outlined.Subject else Icons.Outlined.Code,
                                contentDescription = if (htmlMode) "切回纯文本" else "查看原版 HTML",
                            )
                        }
                    }
                    if (current.summary.folder == FfiFolderKind.TRASH) {
                        IconButton(onClick = {
                            viewModel.restoreMessage(current.summary.id)
                            onBack()
                        }) {
                            Icon(
                                imageVector = Icons.Outlined.RestoreFromTrash,
                                contentDescription = "放回原处",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = {
                        if (current.summary.folder == FfiFolderKind.TRASH) {
                            showPermanentDeleteConfirm = true
                        } else {
                            viewModel.deleteMessage(current.summary.id)
                            onBack()
                        }
                    }) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = if (current.summary.folder == FfiFolderKind.TRASH) "彻底删除" else "删除",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )

        when {
            isLoading && current == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            errorMessage != null && current == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(errorMessage ?: "无法加载邮件", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onBack) { Text("返回") }
                }
            }
            current != null -> {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Header Metadata Card
                    val aliasDomains = settings?.aliasDomains.orEmpty()
                    val recipientAlias = remember(
                        current.toRaw,
                        current.summary.toRaw,
                        current.summary.accountEmail,
                        aliasDomains,
                    ) {
                        extractRecipientAlias(
                            toRaw = current.toRaw.ifBlank { current.summary.toRaw },
                            accountEmail = current.summary.accountEmail,
                            aliasDomains = aliasDomains,
                        )
                    }
                    MessageHeaderSection(
                        detail = current,
                        recipientAlias = recipientAlias,
                        onCopyAlias = { alias ->
                            copyTextToClipboard(context, "收件别名", alias, sensitive = false)
                            viewModel.emitSnackbar("已复制收件别名")
                        },
                    )

                    // Pinned OTP Hero Card
                    val otpCode = current.summary.otpCode
                    if (!otpCode.isNullOrBlank()) {
                        PinnedOtpHeroCard(
                            otpCode = otpCode,
                            dateTs = current.summary.dateTs,
                            nowSec = nowSec,
                            onCopy = {
                                copyOtpToClipboard(context, otpCode)
                                viewModel.emitSnackbar("验证码 $otpCode 已复制")
                            },
                        )
                    }

                    // Safe Magic Action Links Card
                    if (current.actionLinks.isNotEmpty()) {
                        ActionLinksCard(
                            links = current.actionLinks,
                            onOpenLink = { rawUrl ->
                                scope.launch {
                                    val safe = viewModel.validateHttpsUrl(rawUrl)
                                    if (safe != null && openSafeHttpsUrl(context, safe)) {
                                        // Opened safely
                                    } else {
                                        viewModel.emitSnackbar("已拦截不安全或无效链接")
                                    }
                                }
                            },
                        )
                    }

                    // In-Message Attachments Card
                    if (current.attachments.isNotEmpty()) {
                        MessageAttachmentsCard(
                            attachments = current.attachments,
                            downloadingIds = filesState.downloadingIds,
                            onDownload = { att ->
                                scope.launch {
                                    viewModel.downloadAttachment(att.id)
                                        .onSuccess { updated ->
                                            detail = detail?.let { d ->
                                                d.copy(
                                                    attachments = d.attachments.map {
                                                        if (it.id == updated.id) updated else it
                                                    },
                                                )
                                            }
                                            viewModel.emitSnackbar("已下载 ${updated.filename}")
                                        }
                                        .onFailure { err ->
                                            viewModel.emitSnackbar("下载失败：${viewModel.friendlyError(err)}")
                                        }
                                }
                            },
                            onOpenOrPreview = { att ->
                                val path = att.localPath
                                if (path == null || !isLocalAttachmentAvailable(path)) {
                                    viewModel.emitSnackbar("本地文件不存在，请先重新下载")
                                } else if (att.fileKind == FfiAttachmentFileKind.IMAGE) {
                                    previewImageAttachment = att
                                } else if (!openLocalAttachment(context, path, att.mimeType)) {
                                    viewModel.emitSnackbar("未找到可打开此文件的应用")
                                }
                            },
                            onShare = { att ->
                                val path = att.localPath
                                if (path == null || !shareLocalAttachment(context, path, att.mimeType, att.filename)) {
                                    viewModel.emitSnackbar("无法分享此附件")
                                }
                            },
                            onDeleteLocal = { att ->
                                scope.launch {
                                    viewModel.deleteLocalAttachment(att.id)
                                        .onSuccess { freed ->
                                            detail = detail?.let { d ->
                                                d.copy(
                                                    attachments = d.attachments.map {
                                                        if (it.id == att.id) {
                                                            it.copy(localPath = null, downloadedAt = null)
                                                        } else {
                                                            it
                                                        }
                                                    },
                                                )
                                            }
                                            viewModel.emitSnackbar("已删本地文件（释放 ${formatByteSize(freed.toLong())}）")
                                        }
                                        .onFailure { err ->
                                            viewModel.emitSnackbar("删除失败：${viewModel.friendlyError(err)}")
                                        }
                                }
                            },
                        )
                    }

                    // Body: Native Compose Text by default (0 WebView instantiated)
                    if (!htmlMode || !canShowHtml) {
                        NativeTextBodyCard(
                            textBody = current.textBody?.takeIf { it.isNotBlank() }
                                ?: current.summary.snippet.ifBlank { "(此邮件无纯文本正文)" },
                            hasHtml = current.summary.hasHtml,
                            onSwitchToHtml = { htmlMode = true },
                        )
                    } else {
                        if (!autoLoadRemoteImages && current.hasRemoteImages && !current.remoteImagesLoaded) {
                            RemoteImagesPrivacyBanner(
                                onLoadImages = { manualLoadRemoteImages = true },
                                onAlwaysAutoLoad = {
                                    viewModel.updateAutoLoadRemoteImages(true)
                                    manualLoadRemoteImages = true
                                    viewModel.emitSnackbar("已开启自动加载远程图片")
                                },
                            )
                        }
                        HardenedHtmlWebViewCard(
                            sanitizedHtml = current.sanitizedHtml.orEmpty(),
                            allowNetwork = current.remoteImagesLoaded,
                            showDarkReaderToggle = isDarkApp,
                            darkReaderEnabled = darkReaderEnabled,
                            onToggleDarkReader = { darkReaderEnabled = !darkReaderEnabled },
                            onSwitchToText = { htmlMode = false },
                            onLinkClicked = { rawUrl ->
                                scope.launch {
                                    val safe = viewModel.validateHttpsUrl(rawUrl)
                                    if (safe != null) {
                                        if (!openSafeHttpsUrl(context, safe)) {
                                            viewModel.emitSnackbar("无法在浏览器中打开此链接")
                                        }
                                    } else {
                                        viewModel.emitSnackbar("已拦截非 HTTPS 链接")
                                    }
                                }
                            },
                        )
                    }
                }

                MessageDetailBottomActionBar(
                    onReply = { onReply(current.summary.id) },
                    onReplyAll = { onReplyAll(current.summary.id) },
                    onForward = { onForward(current.summary.id) },
                )
            }
        }
    }

    if (showPermanentDeleteConfirm && current != null) {
        AlertDialog(
            onDismissRequest = { showPermanentDeleteConfirm = false },
            title = { Text("彻底删除邮件？") },
            text = {
                Text("将从本机与服务器回收站永久删除「${current.summary.subject.ifBlank { "(无主题)" }}」，此操作无法恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermanentDeleteConfirm = false
                        viewModel.deleteMessage(current.summary.id)
                        onBack()
                    },
                ) {
                    Text("彻底删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermanentDeleteConfirm = false }) {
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
                saveAttachmentLauncher.launch(imgAtt.filename)
            },
        )
    }
}

@Composable
private fun MessageAttachmentsCard(
    attachments: List<FfiAttachmentSummary>,
    downloadingIds: Set<String>,
    onDownload: (FfiAttachmentSummary) -> Unit,
    onOpenOrPreview: (FfiAttachmentSummary) -> Unit,
    onShare: (FfiAttachmentSummary) -> Unit,
    onDeleteLocal: (FfiAttachmentSummary) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "附件 (${attachments.size})",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            attachments.forEachIndexed { idx, att ->
                if (idx > 0) HorizontalDivider(color = tokens.subtleBorder)
                val isDownloaded = isLocalAttachmentAvailable(att.localPath)
                val isDownloading = att.id in downloadingIds
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { mod ->
                            if (isDownloaded) mod.clickable { onOpenOrPreview(att) } else mod
                        },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AttachmentThumbnailBox(attachment = att, size = 44.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = att.filename,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    append(attachmentFileKindLabel(att.fileKind))
                                    append(" · ")
                                    append(formatByteSize(att.sizeBytes.toLong()))
                                    if (isDownloaded) append(" · 已下载")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!isDownloaded) {
                            FilledTonalButton(
                                onClick = { onDownload(att) },
                                enabled = !isDownloading,
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                if (isDownloading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("下载中", style = MaterialTheme.typography.labelMedium)
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("下载", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    if (isDownloaded) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledTonalButton(
                                onClick = { onOpenOrPreview(att) },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Icon(
                                    imageVector = if (att.fileKind == FfiAttachmentFileKind.IMAGE) {
                                        Icons.Outlined.Visibility
                                    } else {
                                        Icons.Outlined.OpenInNew
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (att.fileKind == FfiAttachmentFileKind.IMAGE) "预览" else "打开",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            OutlinedButton(
                                onClick = { onShare(att) },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("分享", style = MaterialTheme.typography.labelMedium)
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = { onDeleteLocal(att) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "删本地",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "删本地",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageHeaderSection(
    detail: FfiMessageDetail,
    recipientAlias: String?,
    onCopyAlias: (String) -> Unit,
) {
    val summary = detail.summary
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = summary.subject.ifBlank { "(无主题)" },
                style = MaterialTheme.typography.titleLarge,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = folderLabel(summary.folder),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                CategoryPill(category = summary.category)
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatFullTimestamp(summary.dateTs),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(color = tokens.subtleBorder)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "发件人：${summary.fromName.ifBlank { summary.fromEmail }}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (summary.fromEmail.isNotBlank() && summary.fromEmail != summary.fromName) {
                    Text(
                        text = summary.fromEmail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (detail.toRaw.isNotBlank()) {
                    Text(
                        text = "收件人：${detail.toRaw}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!recipientAlias.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    border = BorderStroke(0.6.dp, tokens.subtleBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = "收件别名",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                            )
                            Text(
                                text = recipientAlias,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = { onCopyAlias(recipientAlias) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "复制收件别名",
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("复制", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionLinksCard(
    links: List<FfiActionLink>,
    onOpenLink: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "安全快捷链接",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            links.forEachIndexed { idx, link ->
                if (idx > 0) HorizontalDivider(color = tokens.subtleBorder)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = link.label.ifBlank { "验证 / 确认链接" },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = tokens.linkContainer,
                        ) {
                            Text(
                                text = "HTTPS · ${link.domain}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.linkContent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = { onOpenLink(link.url) },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Icon(Icons.Outlined.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("浏览器打开", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeTextBodyCard(
    textBody: String,
    hasHtml: Boolean,
    onSwitchToHtml: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(0.8.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "正文",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasHtml) {
                    TextButton(
                        onClick = onSwitchToHtml,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查看原版 HTML")
                    }
                }
            }
            SelectionContainer {
                Text(
                    text = textBody,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun MessageDetailBottomActionBar(
    onReply: () -> Unit,
    onReplyAll: () -> Unit,
    onForward: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            elevated = true,
            shadowElevation = 10.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onReply,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Reply,
                        contentDescription = "回复",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("回复", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                    onClick = onReplyAll,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ReplyAll,
                        contentDescription = "回复全部",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("回复全部", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(
                    onClick = onForward,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Forward,
                        contentDescription = "转发",
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("转发", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun RemoteImagesPrivacyBanner(
    onLoadImages: () -> Unit,
    onAlwaysAutoLoad: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.warningContainer,
        border = BorderStroke(1.dp, tokens.warningContent.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Image,
                    contentDescription = null,
                    tint = tokens.warningContent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "已拦截远程图片",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.warningContent,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onLoadImages,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("加载远程图片", color = tokens.warningContent)
                }
                TextButton(
                    onClick = onAlwaysAutoLoad,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text("以后自动加载", color = tokens.warningContent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HardenedHtmlWebViewCard(
    sanitizedHtml: String,
    allowNetwork: Boolean,
    showDarkReaderToggle: Boolean,
    darkReaderEnabled: Boolean,
    onToggleDarkReader: () -> Unit,
    onSwitchToText: () -> Unit,
    onLinkClicked: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "沙箱 HTML",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showDarkReaderToggle) {
                    Surface(
                        onClick = onToggleDarkReader,
                        shape = RoundedCornerShape(8.dp),
                        color = if (darkReaderEnabled) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (darkReaderEnabled) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                contentDescription = null,
                                tint = if (darkReaderEnabled) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (darkReaderEnabled) "深色阅读" else "原始白底",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (darkReaderEnabled) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                TextButton(onClick = onSwitchToText) {
                    Text("切回纯文本")
                }
            }
            HorizontalDivider(color = tokens.subtleBorder)
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 320.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = false
                        settings.domStorageEnabled = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.blockNetworkLoads = !allowNetwork
                        settings.loadsImagesAutomatically = allowNetwork
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val url = request?.url?.toString()
                                if (!url.isNullOrBlank()) onLinkClicked(url)
                                return true
                            }
                        }
                        val loadKey = allowNetwork to sanitizedHtml
                        tag = loadKey
                        loadDataWithBaseURL(null, sanitizedHtml, "text/html", "utf-8", null)
                        webViewRef = this
                    }
                },
                update = { wv ->
                    val loadKey = allowNetwork to sanitizedHtml
                    if (wv.tag != loadKey) {
                        wv.settings.blockNetworkLoads = !allowNetwork
                        wv.settings.loadsImagesAutomatically = allowNetwork
                        wv.tag = loadKey
                        wv.loadDataWithBaseURL(null, sanitizedHtml, "text/html", "utf-8", null)
                    }
                },
            )
        }
    }
}
