package com.maildock.android.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.NoteAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.AccountBadgePill
import com.maildock.android.ui.components.LiquidGlassDialogSurface
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.copySensitiveTextToClipboard
import com.maildock.android.ui.util.copyTextToClipboard
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.generateDomainAlias
import com.maildock.android.ui.util.generateStrongPassword
import com.maildock.android.ui.util.openSafeHttpsUrl
import com.maildock.android.ui.util.vaultEntryKindLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiAccountVaultEntry
import uniffi.maildock_uniffi.FfiCreateVaultEntryInput
import uniffi.maildock_uniffi.FfiUpdateVaultEntryInput
import uniffi.maildock_uniffi.FfiVaultEntryKind

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountVaultScreen(
    accountId: String?,
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
    onAddAccount: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tokens = MailDockThemeTokens.colors

    val accounts by viewModel.accounts.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val entries by viewModel.vaultEntries.collectAsState()
    val isLoading by viewModel.vaultLoading.collectAsState()
    val errorMessage by viewModel.vaultError.collectAsState()
    val aliasDomains = settings?.aliasDomains.orEmpty()

    val currentAccount = remember(accounts, accountId) {
        accountId?.let { id -> accounts.find { it.id == id } }
    }

    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember(accountId) { mutableStateOf("") }
    var kindFilter by remember(accountId) { mutableStateOf<FfiVaultEntryKind?>(null) }

    var showEditor by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<FfiAccountVaultEntry?>(null) }
    var deletingEntry by remember { mutableStateOf<FfiAccountVaultEntry?>(null) }

    LaunchedEffect(accountId, searchQuery) {
        if (searchQuery.isNotEmpty()) {
            delay(250)
        }
        viewModel.loadVaultEntries(accountId = accountId, query = searchQuery)
    }

    val filteredEntries = remember(entries, kindFilter) {
        if (kindFilter == null) entries else entries.filter { it.entryKind == kindFilter }
    }

    val screenTitle = if (accountId != null) {
        "${currentAccount?.label?.ifBlank { currentAccount.email } ?: "邮箱"} · 记事本"
    } else {
        "全部邮箱记事本"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LiquidGlassTopBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = screenTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = {
                        if (searchExpanded && searchQuery.isNotEmpty()) {
                            searchQuery = ""
                        }
                        searchExpanded = !searchExpanded
                    }) {
                        Icon(
                            imageVector = if (searchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                            contentDescription = "搜索记事本",
                        )
                    }
                    IconButton(onClick = {
                        editingEntry = null
                        showEditor = true
                    }) {
                        Icon(Icons.Outlined.Add, contentDescription = "新建记录")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingEntry = null
                    showEditor = true
                },
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.navigationBarsPadding(),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "新建记事本条目")
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (searchExpanded) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("搜索服务名称、账号、网址或备注…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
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

            // Quiet local-encryption caption (no loud promo banner)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "本地加密存储 · 支持随账号加密迁移",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Kind filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = kindFilter == null,
                    onClick = { kindFilter = null },
                    label = { Text("全部 (${entries.size})", style = MaterialTheme.typography.labelMedium) },
                )
                FilterChip(
                    selected = kindFilter == FfiVaultEntryKind.CREDENTIAL,
                    onClick = { kindFilter = FfiVaultEntryKind.CREDENTIAL },
                    label = { Text("注册账密", style = MaterialTheme.typography.labelMedium) },
                )
                FilterChip(
                    selected = kindFilter == FfiVaultEntryKind.NOTE,
                    onClick = { kindFilter = FfiVaultEntryKind.NOTE },
                    label = { Text("备忘笔记", style = MaterialTheme.typography.labelMedium) },
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            when {
                isLoading && entries.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                filteredEntries.isEmpty() -> {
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
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (searchQuery.isNotBlank() || kindFilter != null) {
                                "没有匹配的记事本条目"
                            } else {
                                "还没有保存任何账密或备忘"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "集中记录用该邮箱注册的网站账密、恢复码与重要备注，全程加密保存在本机密钥库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(14.dp))
                        if (accounts.isEmpty()) {
                            Button(onClick = onAddAccount, shape = RoundedCornerShape(10.dp)) {
                                Text("先添加一个邮箱")
                            }
                        } else {
                            Button(
                                onClick = {
                                    editingEntry = null
                                    showEditor = true
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("新建账密 / 笔记")
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(filteredEntries, key = { it.id }) { entry ->
                            VaultEntryCard(
                                entry = entry,
                                showAccountBadge = accountId == null,
                                onOpenUrl = { rawUrl ->
                                    scope.launch {
                                        val safe = viewModel.validateHttpsUrl(rawUrl)
                                        if (safe != null && openSafeHttpsUrl(context, safe)) {
                                            // Opened safely
                                        } else {
                                            viewModel.emitSnackbar("仅支持打开有效的 HTTPS 网站地址")
                                        }
                                    }
                                },
                                onCopyUsername = { username ->
                                    copyTextToClipboard(context, "账号", username, sensitive = false)
                                    viewModel.emitSnackbar("账号已复制")
                                },
                                onCopyPassword = { pw ->
                                    copySensitiveTextToClipboard(context, "密码", pw)
                                    viewModel.emitSnackbar("密码已安全复制")
                                },
                                onCopyNote = { note ->
                                    copySensitiveTextToClipboard(context, "备注", note)
                                    viewModel.emitSnackbar("备注已安全复制")
                                },
                                onEdit = {
                                    editingEntry = entry
                                    showEditor = true
                                },
                                onDelete = { deletingEntry = entry },
                            )
                        }
                        item(key = "vault_bottom_spacer") {
                            Spacer(Modifier.navigationBarsPadding().height(72.dp))
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        VaultEntryEditorDialog(
            fixedAccountId = accountId,
            accounts = accounts,
            aliasDomains = aliasDomains,
            existing = editingEntry,
            onDismiss = { showEditor = false },
            onAddAccount = {
                showEditor = false
                onAddAccount()
            },
            onSave = { targetAccountId, kind, title, username, password, url, note ->
                scope.launch {
                    val result = if (editingEntry == null) {
                        viewModel.createVaultEntry(
                            FfiCreateVaultEntryInput(
                                accountId = targetAccountId,
                                entryKind = kind,
                                title = title,
                                username = if (kind == FfiVaultEntryKind.CREDENTIAL) username.ifBlank { null } else null,
                                password = if (kind == FfiVaultEntryKind.CREDENTIAL) password.ifBlank { null } else null,
                                url = if (kind == FfiVaultEntryKind.CREDENTIAL) url.ifBlank { null } else null,
                                note = note,
                            ),
                        )
                    } else {
                        viewModel.updateVaultEntry(
                            FfiUpdateVaultEntryInput(
                                id = editingEntry!!.id,
                                entryKind = kind,
                                title = title,
                                username = if (kind == FfiVaultEntryKind.CREDENTIAL) username else "",
                                password = if (kind == FfiVaultEntryKind.CREDENTIAL) password else "",
                                url = if (kind == FfiVaultEntryKind.CREDENTIAL) url else "",
                                note = note,
                            ),
                        )
                    }
                    result.onSuccess {
                        showEditor = false
                        viewModel.loadVaultEntries(accountId = accountId, query = searchQuery)
                        viewModel.emitSnackbar(if (editingEntry == null) "已加密保存" else "已更新记录")
                    }.onFailure { err ->
                        viewModel.emitSnackbar("保存失败：${viewModel.friendlyError(err)}")
                    }
                }
            },
        )
    }

    deletingEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { deletingEntry = null },
            title = { Text("删除此条记录？") },
            text = { Text("确认删除「${entry.title}」？此操作会永久移除本机加密记录且不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    val targetId = entry.id
                    deletingEntry = null
                    scope.launch {
                        viewModel.deleteVaultEntry(targetId)
                            .onSuccess {
                                viewModel.loadVaultEntries(accountId = accountId, query = searchQuery)
                                viewModel.emitSnackbar("已删除记录")
                            }
                            .onFailure { err ->
                                viewModel.emitSnackbar("删除失败：${viewModel.friendlyError(err)}")
                            }
                    }
                }) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingEntry = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun VaultEntryCard(
    entry: FfiAccountVaultEntry,
    showAccountBadge: Boolean,
    onOpenUrl: (String) -> Unit,
    onCopyUsername: (String) -> Unit,
    onCopyPassword: (String) -> Unit,
    onCopyNote: (String) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    var passwordVisible by remember(entry.id) { mutableStateOf(false) }
    var noteExpanded by remember(entry.id) { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header: title + kind pill + optional account badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (entry.entryKind == FfiVaultEntryKind.CREDENTIAL) {
                        Icons.Outlined.Key
                    } else {
                        Icons.Outlined.NoteAlt
                    },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (entry.entryKind == FfiVaultEntryKind.CREDENTIAL) {
                        tokens.linkContainer
                    } else {
                        tokens.billingContainer
                    },
                ) {
                    Text(
                        text = vaultEntryKindLabel(entry.entryKind),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.entryKind == FfiVaultEntryKind.CREDENTIAL) {
                            tokens.linkContent
                        } else {
                            tokens.billingContent
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            if (showAccountBadge || !entry.url.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showAccountBadge) {
                        AccountBadgePill(
                            label = entry.accountLabel,
                            colorHex = entry.accountColor,
                        )
                    }
                    val url = entry.url?.trim().orEmpty()
                    if (url.isNotEmpty()) {
                        val displayHost = remember(url) {
                            runCatching { Uri.parse(url).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: url
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = tokens.linkContainer,
                            modifier = Modifier.clickable { onOpenUrl(url) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = tokens.linkContent,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = displayHost,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.linkContent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Username row
            val username = entry.username?.takeIf { it.isNotBlank() }
            if (username != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "账号 / 用户名",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = username,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onCopyUsername(username) },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "复制账号",
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Password row
            val password = entry.password?.takeIf { it.isNotBlank() }
            if (password != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "密码 / 密钥",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = if (passwordVisible) password else "••••••••••••",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { passwordVisible = !passwordVisible },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = { onCopyPassword(password) },
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "安全复制密码",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }

            // Note body
            if (entry.note.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { noteExpanded = !noteExpanded },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = entry.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = if (noteExpanded) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onCopyNote(entry.note) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "复制备注",
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.subtleBorder)

            // Footer: updated time + edit / delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "更新于 ${formatRelativeTimeZh(entry.updatedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("编辑", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("删除", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun VaultEntryEditorDialog(
    fixedAccountId: String?,
    accounts: List<FfiAccountSummary>,
    aliasDomains: List<String>,
    existing: FfiAccountVaultEntry?,
    onDismiss: () -> Unit,
    onAddAccount: () -> Unit,
    onSave: (
        accountId: String,
        kind: FfiVaultEntryKind,
        title: String,
        username: String,
        password: String,
        url: String,
        note: String,
    ) -> Unit,
) {
    if (accounts.isEmpty() && existing == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("请先添加邮箱") },
            text = { Text("记事本条目需要关联到一个邮箱账号。请先添加一个邮箱后再创建加密账密或备忘。") },
            confirmButton = {
                Button(onClick = onAddAccount) { Text("添加邮箱") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            },
        )
        return
    }

    var selectedAccountId by remember(existing, fixedAccountId, accounts) {
        mutableStateOf(
            existing?.accountId
                ?: fixedAccountId
                ?: accounts.firstOrNull()?.id.orEmpty(),
        )
    }
    val selectedAccount = remember(selectedAccountId, accounts) {
        accounts.find { it.id == selectedAccountId }
    }
    var accountDropdownExpanded by remember { mutableStateOf(false) }

    var entryKind by remember(existing) {
        mutableStateOf(existing?.entryKind ?: FfiVaultEntryKind.CREDENTIAL)
    }
    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var username by remember(existing) { mutableStateOf(existing?.username.orEmpty()) }
    var selectedAliasDomain by remember(aliasDomains) {
        mutableStateOf(aliasDomains.firstOrNull().orEmpty())
    }
    var password by remember(existing) { mutableStateOf(existing?.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var url by remember(existing) { mutableStateOf(existing?.url.orEmpty()) }
    var note by remember(existing) { mutableStateOf(existing?.note.orEmpty()) }
    var titleError by remember { mutableStateOf<String?>(null) }

    val canChangeAccount = fixedAccountId == null && existing == null

    Dialog(onDismissRequest = onDismiss) {
        LiquidGlassDialogSurface(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (existing == null) "新建加密记录" else "编辑加密记录",
                    style = MaterialTheme.typography.titleLarge,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Account selector (enabled when in VAULT_ALL create mode, read-only otherwise)
                    if (canChangeAccount) {
                        ExposedDropdownMenuBox(
                            expanded = accountDropdownExpanded,
                            onExpandedChange = { accountDropdownExpanded = !accountDropdownExpanded },
                        ) {
                            OutlinedTextField(
                                value = selectedAccount?.let { "${it.label} (${it.email})" } ?: "选择关联邮箱",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("关联邮箱") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = accountDropdownExpanded)
                                },
                                modifier = Modifier
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth(),
                            )
                            ExposedDropdownMenu(
                                expanded = accountDropdownExpanded,
                                onDismissRequest = { accountDropdownExpanded = false },
                            ) {
                                accounts.forEach { acc ->
                                    DropdownMenuItem(
                                        text = { Text("${acc.label} (${acc.email})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = {
                                            selectedAccountId = acc.id
                                            accountDropdownExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    } else if (selectedAccount != null) {
                        AccountBadgePill(
                            label = "${selectedAccount.label} · ${selectedAccount.email}",
                            colorHex = selectedAccount.color,
                        )
                    }

                    // Kind segmented chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = entryKind == FfiVaultEntryKind.CREDENTIAL,
                            onClick = { entryKind = FfiVaultEntryKind.CREDENTIAL },
                            label = { Text("注册服务与密码", style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = entryKind == FfiVaultEntryKind.NOTE,
                            onClick = { entryKind = FfiVaultEntryKind.NOTE },
                            label = { Text("备忘笔记", style = MaterialTheme.typography.labelMedium) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            titleError = null
                        },
                        label = { Text("标题 / 服务名称 *") },
                        placeholder = { Text("GitHub / OpenAI / 阿里云") },
                        singleLine = true,
                        isError = titleError != null,
                        supportingText = titleError?.let { msg -> { Text(msg) } },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (entryKind == FfiVaultEntryKind.CREDENTIAL) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = username,
                                onValueChange = { username = it },
                                label = { Text("登录账号 / 用户名") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val emailToFill = selectedAccount?.email
                            val activeAliasDomain = selectedAliasDomain
                                .takeIf { it in aliasDomains }
                                ?: aliasDomains.firstOrNull().orEmpty()
                            if (!emailToFill.isNullOrBlank() || aliasDomains.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (!emailToFill.isNullOrBlank()) {
                                        AssistChip(
                                            onClick = { username = emailToFill },
                                            label = { Text("填入本邮箱", style = MaterialTheme.typography.labelMedium) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.MailOutline,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            },
                                        )
                                    }
                                    if (aliasDomains.isNotEmpty()) {
                                        AssistChip(
                                            onClick = {
                                                username = generateDomainAlias(activeAliasDomain, title)
                                            },
                                            label = { Text("生成别名", style = MaterialTheme.typography.labelMedium) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Outlined.AlternateEmail,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                            if (aliasDomains.size > 1) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    aliasDomains.forEach { domain ->
                                        FilterChip(
                                            selected = domain == activeAliasDomain,
                                            onClick = { selectedAliasDomain = domain },
                                            label = {
                                                Text(
                                                    text = "@$domain",
                                                    style = MaterialTheme.typography.labelSmall,
                                                )
                                            },
                                        )
                                    }
                                }
                            } else if (aliasDomains.isEmpty()) {
                                Text(
                                    text = "在「设置 → 自定义域名与无限别名」添加域名后可一键生成专属别名",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text("密码 / 密钥") },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            AssistChip(
                                onClick = {
                                    password = generateStrongPassword(16)
                                    showPassword = true
                                },
                                label = { Text("随机强密码", style = MaterialTheme.typography.labelMedium) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp),
                                    )
                                },
                            )
                        }

                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("网站地址（可选）") },
                            placeholder = { Text("https://...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text("备注 / 恢复码 / 重要记录") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) {
                        Text("取消")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val trimmedTitle = title.trim()
                            if (trimmedTitle.isEmpty()) {
                                titleError = "请填写标题或服务名称"
                                return@Button
                            }
                            if (selectedAccountId.isBlank()) {
                                return@Button
                            }
                            onSave(
                                selectedAccountId,
                                entryKind,
                                trimmedTitle,
                                username.trim(),
                                password,
                                url.trim(),
                                note.trim(),
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("保存")
                    }
                }
            }
        }
    }
}
