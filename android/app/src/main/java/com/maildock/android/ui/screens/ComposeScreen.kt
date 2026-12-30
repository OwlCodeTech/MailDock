package com.maildock.android.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.LiquidGlassPill
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.model.InboxScope
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.formatByteSize
import com.maildock.android.ui.util.formatFullTimestamp
import com.maildock.android.ui.util.parseComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.maildock_uniffi.FfiMessageDetail
import uniffi.maildock_uniffi.FfiOutgoingAttachment
import uniffi.maildock_uniffi.FfiSendMailInput
import java.io.File
import java.util.UUID

enum class ComposeMode(val titleZh: String) {
    NEW("写邮件"),
    REPLY("回复"),
    REPLY_ALL("回复全部"),
    FORWARD("转发"),
}

const val MAX_OUTGOING_ATTACHMENTS = 10
const val MAX_OUTGOING_ATTACHMENTS_TOTAL_BYTES = 25L * 1024L * 1024L

data class OutgoingAttachmentItem(
    val id: String,
    val filename: String,
    val mimeType: String?,
    val filePath: String,
    val sizeBytes: Long,
)

data class ComposePrefill(
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val subject: String = "",
    val inReplyTo: String? = null,
    val references: String? = null,
    val body: String = "",
)

private val EMAIL_IN_ANGLE_REGEX = Regex("<([^<>\\s]+@[^<>\\s]+)>")
private val EMAIL_BARE_REGEX = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")

fun parseEmailAddresses(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<String>()

    fun addCandidate(candidate: String) {
        val cleaned = candidate.trim().trim('<', '>', '"', '\'', ' ')
        if (cleaned.isEmpty() || !cleaned.contains('@')) return
        val key = cleaned.lowercase()
        if (seen.add(key)) {
            result.add(cleaned)
        }
    }

    // Split by comma/semicolon/newline while respecting double quotes (e.g. "Doe, Jane" <jane@example.com>)
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    for (ch in raw) {
        when (ch) {
            '"' -> {
                inQuotes = !inQuotes
                current.append(ch)
            }
            ',', ';', '\n', '\r' -> {
                if (inQuotes) {
                    current.append(ch)
                } else {
                    parts.add(current.toString())
                    current.setLength(0)
                }
            }
            else -> current.append(ch)
        }
    }
    if (current.isNotEmpty()) parts.add(current.toString())

    for (part in parts) {
        val trimmed = part.trim()
        if (trimmed.isEmpty()) continue
        val angleMatch = EMAIL_IN_ANGLE_REGEX.find(trimmed)
        if (angleMatch != null) {
            addCandidate(angleMatch.groupValues[1])
            continue
        }
        val bareMatches = EMAIL_BARE_REGEX.findAll(trimmed).map { it.value }.toList()
        if (bareMatches.isNotEmpty()) {
            bareMatches.forEach(::addCandidate)
        } else {
            trimmed.split(Regex("\\s+")).forEach(::addCandidate)
        }
    }
    return result
}

fun ensureSubjectPrefix(subject: String, prefix: String): String {
    val clean = subject.trim()
    val lower = clean.lowercase()
    val isReply = prefix.trim().equals("Re:", ignoreCase = true)
    if (isReply && (lower.startsWith("re:") || clean.startsWith("回复:") || clean.startsWith("回复："))) {
        return clean
    }
    val isForward = prefix.trim().equals("Fwd:", ignoreCase = true)
    if (isForward && (lower.startsWith("fwd:") || lower.startsWith("fw:") || clean.startsWith("转发:") || clean.startsWith("转发："))) {
        return clean
    }
    return if (clean.isEmpty()) prefix.trim() else "$prefix$clean"
}

fun buildComposePrefill(
    mode: ComposeMode,
    detail: FfiMessageDetail,
    selfEmail: String,
): ComposePrefill {
    if (mode == ComposeMode.NEW) return ComposePrefill()

    val senderDisplay = detail.summary.fromName.trim().ifBlank { detail.summary.fromEmail.trim() }
    val senderEmail = parseEmailAddresses(detail.summary.fromEmail).firstOrNull()
        ?: detail.summary.fromEmail.trim()
    val sourceText = detail.textBody?.trim()?.takeIf { it.isNotEmpty() }
        ?: detail.summary.snippet.trim()
    val timestamp = formatFullTimestamp(detail.summary.dateTs)
    val msgId = detail.messageId?.trim()?.takeIf { it.isNotEmpty() }

    return when (mode) {
        ComposeMode.NEW -> ComposePrefill()
        ComposeMode.REPLY -> {
            val quoted = sourceText.lines().joinToString("\n") { "> $it" }
            ComposePrefill(
                to = listOfNotNull(senderEmail.takeIf { it.isNotBlank() }),
                cc = emptyList(),
                subject = ensureSubjectPrefix(detail.summary.subject, "Re: "),
                inReplyTo = msgId,
                references = msgId,
                body = "\n\n---\n在 $timestamp，$senderDisplay <$senderEmail> 写道：\n$quoted",
            )
        }
        ComposeMode.REPLY_ALL -> {
            val excluded = buildSet {
                val self = selfEmail.trim().lowercase()
                if (self.isNotEmpty()) add(self)
                val sender = senderEmail.trim().lowercase()
                if (sender.isNotEmpty()) add(sender)
            }
            val ccList = parseEmailAddresses(detail.toRaw)
                .filterNot { it.lowercase() in excluded }
            val quoted = sourceText.lines().joinToString("\n") { "> $it" }
            ComposePrefill(
                to = listOfNotNull(senderEmail.takeIf { it.isNotBlank() }),
                cc = ccList,
                subject = ensureSubjectPrefix(detail.summary.subject, "Re: "),
                inReplyTo = msgId,
                references = msgId,
                body = "\n\n---\n在 $timestamp，$senderDisplay <$senderEmail> 写道：\n$quoted",
            )
        }
        ComposeMode.FORWARD -> {
            val headerLines = buildString {
                append("\n\n---------- 转发邮件 ----------\n")
                append("发件人：$senderDisplay <$senderEmail>\n")
                if (timestamp.isNotBlank()) append("时间：$timestamp\n")
                append("主题：${detail.summary.subject.ifBlank { "(无主题)" }}\n")
                if (detail.toRaw.isNotBlank()) append("收件人：${detail.toRaw}\n")
                append("\n")
                append(sourceText)
            }
            ComposePrefill(
                to = emptyList(),
                cc = emptyList(),
                subject = ensureSubjectPrefix(detail.summary.subject, "Fwd: "),
                inReplyTo = null,
                references = null,
                body = headerLines,
            )
        }
    }
}

fun sanitizeAttachmentFilename(raw: String?): String {
    val base = raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
    val replaced = base.replace(Regex("[^\\p{L}\\p{N}._()\\- ]"), "_")
        .replace(Regex("\\s+"), " ")
        .trim('.', ' ')
        .take(120)
    return replaced.ifBlank { "attachment.bin" }
}

private fun outgoingAttachmentsDir(context: Context): File =
    File(context.cacheDir, "outgoing_attachments").apply { mkdirs() }

private fun resolveDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()
    return sanitizeAttachmentFilename(queried ?: uri.lastPathSegment)
}

private suspend fun copyUriToOutgoingAttachment(
    context: Context,
    uri: Uri,
): OutgoingAttachmentItem? = withContext(Dispatchers.IO) {
    runCatching {
        val filename = resolveDisplayName(context, uri)
        val mimeType = context.contentResolver.getType(uri)
        val dir = outgoingAttachmentsDir(context)
        val id = UUID.randomUUID().toString()
        val destFile = File(dir, "${id.take(8)}_$filename")
        val inputStream = context.contentResolver.openInputStream(uri) ?: return@runCatching null
        inputStream.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        val size = destFile.length()
        OutgoingAttachmentItem(
            id = id,
            filename = filename,
            mimeType = mimeType,
            filePath = destFile.absolutePath,
            sizeBytes = size,
        )
    }.getOrNull()
}

private fun deleteAttachmentFiles(items: List<OutgoingAttachmentItem>) {
    items.forEach { item ->
        runCatching { File(item.filePath).delete() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposeScreen(
    mode: ComposeMode,
    sourceMessageId: String?,
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by viewModel.accounts.collectAsState()
    val inboxState by viewModel.inboxState.collectAsState()
    val tokens = MailDockThemeTokens.colors

    val defaultAccountId = remember(accounts, inboxState.scope) {
        val scopedId = (inboxState.scope as? InboxScope.SingleAccount)?.accountId
        accounts.find { it.id == scopedId }?.id
            ?: accounts.firstOrNull { it.enabled }?.id
            ?: accounts.firstOrNull()?.id
            ?: ""
    }

    var selectedAccountId by remember { mutableStateOf(defaultAccountId) }
    var toText by remember { mutableStateOf("") }
    var ccText by remember { mutableStateOf("") }
    var showCc by remember { mutableStateOf(mode == ComposeMode.REPLY_ALL) }
    var subjectText by remember { mutableStateOf("") }
    var bodyText by remember { mutableStateOf("") }
    var inReplyTo by remember { mutableStateOf<String?>(null) }
    var references by remember { mutableStateOf<String?>(null) }
    var attachments by remember { mutableStateOf<List<OutgoingAttachmentItem>>(emptyList()) }
    var prefillLoading by remember { mutableStateOf(sourceMessageId != null && mode != ComposeMode.NEW) }
    var prefillApplied by remember(sourceMessageId, mode) { mutableStateOf(false) }
    var addingAttachments by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }

    val latestAttachments = remember { mutableListOf<OutgoingAttachmentItem>() }
    latestAttachments.clear()
    latestAttachments.addAll(attachments)

    DisposableEffect(Unit) {
        onDispose {
            deleteAttachmentFiles(latestAttachments.toList())
        }
    }

    LaunchedEffect(accounts) {
        if (selectedAccountId.isBlank() && accounts.isNotEmpty()) {
            selectedAccountId = defaultAccountId
        }
    }

    LaunchedEffect(sourceMessageId, mode) {
        if (sourceMessageId.isNullOrBlank() || mode == ComposeMode.NEW || prefillApplied) {
            prefillLoading = false
            return@LaunchedEffect
        }
        prefillLoading = true
        val res = viewModel.loadMessageDetail(
            messageId = sourceMessageId,
            loadRemoteImages = false,
            darkMode = false,
        )
        res.onSuccess { detail ->
            val matchedAcc = accounts.find { it.id == detail.summary.accountId }
            if (matchedAcc != null) {
                selectedAccountId = matchedAcc.id
            }
            val selfEmail = matchedAcc?.email ?: detail.summary.accountEmail
            val prefill = buildComposePrefill(mode, detail, selfEmail)
            toText = prefill.to.joinToString(", ")
            ccText = prefill.cc.joinToString(", ")
            if (prefill.cc.isNotEmpty()) showCc = true
            subjectText = prefill.subject
            bodyText = prefill.body
            inReplyTo = prefill.inReplyTo
            references = prefill.references
            prefillApplied = true
        }.onFailure { err ->
            viewModel.emitSnackbar("加载原邮件失败：${viewModel.friendlyError(err)}")
        }
        prefillLoading = false
    }

    val pickAttachmentsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            addingAttachments = true
            var currentList = attachments.toMutableList()
            var totalBytes = currentList.sumOf { it.sizeBytes }
            var skippedCountLimit = false
            var skippedSizeLimit = false

            for (uri in uris) {
                if (currentList.size >= MAX_OUTGOING_ATTACHMENTS) {
                    skippedCountLimit = true
                    break
                }
                val copied = copyUriToOutgoingAttachment(context, uri) ?: continue
                if (totalBytes + copied.sizeBytes > MAX_OUTGOING_ATTACHMENTS_TOTAL_BYTES) {
                    runCatching { File(copied.filePath).delete() }
                    skippedSizeLimit = true
                    continue
                }
                currentList.add(copied)
                totalBytes += copied.sizeBytes
            }
            attachments = currentList
            addingAttachments = false
            when {
                skippedCountLimit -> viewModel.emitSnackbar("最多支持添加 $MAX_OUTGOING_ATTACHMENTS 个附件")
                skippedSizeLimit -> viewModel.emitSnackbar("附件总大小不能超过 25 MB")
            }
        }
    }

    val totalAttachmentBytes = remember(attachments) { attachments.sumOf { it.sizeBytes } }

    fun submitSend() {
        if (sending) return
        val accountId = selectedAccountId.trim()
        if (accountId.isEmpty()) {
            viewModel.emitSnackbar("请先添加并选择发件邮箱")
            return
        }
        val toList = parseEmailAddresses(toText)
        if (toList.isEmpty()) {
            viewModel.emitSnackbar("请填写至少一个有效的收件人邮箱")
            return
        }
        val ccList = parseEmailAddresses(ccText)
        val outgoing = attachments.map {
            FfiOutgoingAttachment(
                filename = it.filename,
                mimeType = it.mimeType,
                filePath = it.filePath,
                contentBase64 = null,
            )
        }
        val snapshotToClean = attachments.toList()
        sending = true
        viewModel.sendMail(
            input = FfiSendMailInput(
                accountId = accountId,
                to = toList,
                cc = ccList,
                subject = subjectText.trim(),
                textBody = bodyText,
                inReplyTo = inReplyTo,
                references = references,
                attachments = outgoing,
            ),
            onSuccess = {
                sending = false
                deleteAttachmentFiles(snapshotToClean)
                attachments = emptyList()
                viewModel.emitSnackbar("邮件已发送")
                onBack()
            },
            onError = { errMsg ->
                sending = false
                viewModel.emitSnackbar("发送失败：$errMsg")
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LiquidGlassTopBar(
            navigationIcon = {
                IconButton(onClick = onBack, enabled = !sending) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
            title = {
                Text(mode.titleZh, style = MaterialTheme.typography.titleLarge)
            },
            actions = {
                FilledTonalButton(
                    onClick = ::submitSend,
                    enabled = !sending && !prefillLoading && accounts.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier.padding(end = 6.dp),
                ) {
                    if (sending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("发送中…", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "发送",
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("发送", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
        )

        if (prefillLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (accounts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = "请先在「邮箱」页添加发件账号后再写邮件。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Sender account selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "发件邮箱",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        accounts.forEach { acc ->
                            val selected = acc.id == selectedAccountId
                            LiquidGlassPill(
                                selected = selected,
                                onClick = { if (!sending) selectedAccountId = acc.id },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(parseComposeColor(acc.color, MaterialTheme.colorScheme.primary)),
                                )
                                Text(
                                    text = "${acc.label} (${acc.email})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Recipients & Subject Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                    border = BorderStroke(0.8.dp, tokens.subtleBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = toText,
                            onValueChange = { toText = it },
                            enabled = !sending,
                            label = { Text("收件人") },
                            placeholder = { Text("name@example.com（多个用逗号分隔）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            trailingIcon = {
                                TextButton(
                                    onClick = { showCc = !showCc },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("抄送", style = MaterialTheme.typography.labelMedium)
                                    Icon(
                                        imageVector = if (showCc) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = "展开抄送",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        AnimatedVisibility(visible = showCc) {
                            OutlinedTextField(
                                value = ccText,
                                onValueChange = { ccText = it },
                                enabled = !sending,
                                label = { Text("抄送 (Cc)") },
                                placeholder = { Text("cc@example.com（可选，多个用逗号分隔）") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        OutlinedTextField(
                            value = subjectText,
                            onValueChange = { subjectText = it },
                            enabled = !sending,
                            label = { Text("主题") },
                            placeholder = { Text("邮件主题") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                // Attachments Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                    border = BorderStroke(0.8.dp, tokens.subtleBorder),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = if (attachments.isEmpty()) "附件"
                                    else "附件 (${attachments.size}/$MAX_OUTGOING_ATTACHMENTS · ${formatByteSize(totalAttachmentBytes)})",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "最多 10 个文件，总计不超过 25 MB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = { pickAttachmentsLauncher.launch(arrayOf("*/*")) },
                                enabled = !sending && !addingAttachments && attachments.size < MAX_OUTGOING_ATTACHMENTS,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                if (addingAttachments) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("读取中…", style = MaterialTheme.typography.labelMedium)
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.AttachFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("添加附件", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        if (attachments.isNotEmpty()) {
                            HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                attachments.forEach { item ->
                                    InputChip(
                                        selected = false,
                                        enabled = !sending,
                                        onClick = {
                                            attachments = attachments.filterNot { it.id == item.id }
                                            runCatching { File(item.filePath).delete() }
                                        },
                                        label = {
                                            Text(
                                                text = "${item.filename} (${formatByteSize(item.sizeBytes)})",
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "移除附件",
                                                modifier = Modifier.size(15.dp),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Body input
                OutlinedTextField(
                    value = bodyText,
                    onValueChange = { bodyText = it },
                    enabled = !sending,
                    label = { Text("正文") },
                    placeholder = { Text("在此输入邮件正文…") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp),
                )

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
