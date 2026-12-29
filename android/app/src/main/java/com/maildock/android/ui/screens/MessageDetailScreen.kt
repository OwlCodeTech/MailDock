package com.maildock.android.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Drafts
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.automirrored.outlined.Subject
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import com.maildock.android.ui.components.CategoryPill
import com.maildock.android.ui.components.PinnedOtpHeroCard
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.copyOtpToClipboard
import com.maildock.android.ui.util.folderLabel
import com.maildock.android.ui.util.formatFullTimestamp
import com.maildock.android.ui.util.openSafeHttpsUrl
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiActionLink
import uniffi.maildock_uniffi.FfiMessageDetail
import uniffi.maildock_uniffi.FfiThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageDetailScreen(
    messageId: String,
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()

    val isDarkApp = when (settings?.theme ?: FfiThemeMode.SYSTEM) {
        FfiThemeMode.SYSTEM -> isSystemInDarkTheme()
        FfiThemeMode.LIGHT -> false
        FfiThemeMode.DARK -> true
    }

    var detail by remember(messageId) { mutableStateOf<FfiMessageDetail?>(null) }
    var isLoading by remember(messageId) { mutableStateOf(true) }
    var errorMessage by remember(messageId) { mutableStateOf<String?>(null) }

    // Strict zero-WebView default unless user explicitly opts in or enabled backgroundHtmlDefault.
    var htmlMode by remember(messageId) { mutableStateOf(mobilePrefs.backgroundHtmlDefault) }
    var loadRemoteImages by remember(messageId) { mutableStateOf(false) }
    var darkReaderEnabled by remember(messageId, isDarkApp) { mutableStateOf(isDarkApp) }
    var autoMarkedRead by remember(messageId) { mutableStateOf(false) }

    LaunchedEffect(messageId, loadRemoteImages, darkReaderEnabled, htmlMode) {
        isLoading = true
        errorMessage = null
        val result = viewModel.loadMessageDetail(
            messageId = messageId,
            loadRemoteImages = loadRemoteImages,
            darkMode = htmlMode && darkReaderEnabled,
        )
        result.onSuccess { loaded ->
            detail = loaded
            isLoading = false
            if (!loaded.summary.isReadLocal && !autoMarkedRead) {
                autoMarkedRead = true
                viewModel.markMessageRead(loaded.summary.id, true)
                detail = loaded.copy(summary = loaded.summary.copy(isReadLocal = true))
            }
        }.onFailure { err ->
            errorMessage = viewModel.friendlyError(err)
            isLoading = false
        }
    }

    val current = detail
    val canShowHtml = current?.summary?.hasHtml == true && !current.sanitizedHtml.isNullOrBlank()

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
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
                    val isRead = current.summary.isReadLocal
                    IconButton(onClick = {
                        val nextRead = !isRead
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
                    if (htmlMode && isDarkApp) {
                        IconButton(onClick = { darkReaderEnabled = !darkReaderEnabled }) {
                            Icon(
                                imageVector = Icons.Outlined.DarkMode,
                                contentDescription = "切换深色阅读",
                                tint = if (darkReaderEnabled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Header Metadata Card
                    MessageHeaderSection(current)

                    // Pinned OTP Hero Card
                    val otpCode = current.summary.otpCode
                    if (!otpCode.isNullOrBlank()) {
                        PinnedOtpHeroCard(
                            otpCode = otpCode,
                            dateTs = current.summary.dateTs,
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

                    // Body: Native Compose Text by default (0 WebView instantiated)
                    if (!htmlMode || !canShowHtml) {
                        NativeTextBodyCard(
                            textBody = current.textBody?.takeIf { it.isNotBlank() }
                                ?: current.summary.snippet.ifBlank { "(此邮件无纯文本正文)" },
                            hasHtml = current.summary.hasHtml,
                            onSwitchToHtml = { htmlMode = true },
                        )
                    } else {
                        if (current.hasRemoteImages && !current.remoteImagesLoaded) {
                            RemoteImagesPrivacyBanner(
                                onLoadImages = { loadRemoteImages = true },
                            )
                        }
                        HardenedHtmlWebViewCard(
                            sanitizedHtml = current.sanitizedHtml.orEmpty(),
                            allowNetwork = current.remoteImagesLoaded,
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
            }
        }
    }
}

@Composable
private fun MessageHeaderSection(detail: FfiMessageDetail) {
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
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "纯文本极速阅读（零 WebView 内存）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasHtml) {
                    TextButton(onClick = onSwitchToHtml) {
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
private fun RemoteImagesPrivacyBanner(onLoadImages: () -> Unit) {
    val tokens = MailDockThemeTokens.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = tokens.warningContainer,
        border = BorderStroke(1.dp, tokens.warningContent.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Outlined.Image,
                contentDescription = null,
                tint = tokens.warningContent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "已拦截远程追踪图片",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.warningContent,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onLoadImages) {
                Text("加载此邮件远程图片", color = tokens.warningContent)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HardenedHtmlWebViewCard(
    sanitizedHtml: String,
    allowNetwork: Boolean,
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
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "沙箱 HTML 模式（已禁用 JS / 本地文件）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
