package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.maildock.android.oauth.launchOutlookOAuth
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.AccountColorSwatches
import com.maildock.android.ui.util.normalizePasswordForProvider
import com.maildock.android.ui.util.parseComposeColor
import com.maildock.android.ui.util.providerPreset
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiAuthType
import uniffi.maildock_uniffi.FfiCreateAccountInput
import uniffi.maildock_uniffi.FfiOutlookOAuthRequest
import uniffi.maildock_uniffi.FfiProviderKind
import uniffi.maildock_uniffi.FfiTestConnectionInput
import uniffi.maildock_uniffi.FfiUpdateAccountInput

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountEditScreen(
    accountId: String?,
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
    initialPreset: FfiProviderKind? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by viewModel.accounts.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val tokens = MailDockThemeTokens.colors

    val existing = remember(accountId, accounts) {
        accountId?.let { id -> accounts.find { it.id == id } }
    }
    val isEditing = existing != null

    var provider by remember(existing?.id, initialPreset) {
        mutableStateOf(existing?.provider ?: initialPreset ?: FfiProviderKind.GMAIL)
    }
    val preset = providerPreset(provider)

    var label by remember(existing?.id, initialPreset) { mutableStateOf(existing?.label ?: preset.shortName) }
    var colorHex by remember(existing?.id, initialPreset) { mutableStateOf(existing?.color ?: preset.defaultColorHex) }
    var email by remember(existing?.id) { mutableStateOf(existing?.email ?: "") }
    var password by remember(existing?.id) { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    var imapHost by remember(existing?.id, initialPreset) { mutableStateOf(existing?.imapHost ?: preset.defaultHost) }
    var imapPort by remember(existing?.id, initialPreset) {
        mutableStateOf((existing?.imapPort?.toInt() ?: preset.defaultPort).toString())
    }
    var smtpHost by remember(existing?.id, initialPreset) { mutableStateOf(existing?.smtpHost.orEmpty()) }
    var smtpPort by remember(existing?.id, initialPreset) {
        mutableStateOf(existing?.smtpPort?.toString().orEmpty())
    }
    var useTls by remember(existing?.id, initialPreset) { mutableStateOf(existing?.useTls ?: preset.defaultTls) }

    var oauthClientId by remember(existing?.id, settings?.outlookDefaultClientId) {
        mutableStateOf(existing?.oauthClientId ?: settings?.outlookDefaultClientId.orEmpty())
    }
    var oauthTenant by remember { mutableStateOf("consumers") }
    var pendingOAuthRequest by remember { mutableStateOf<FfiOutlookOAuthRequest?>(null) }
    var oauthSessionId by remember(existing?.id) { mutableStateOf<String?>(null) }
    var oauthConnected by remember(existing?.id) { mutableStateOf(existing?.oauthConnected ?: false) }
    var oauthBusy by remember { mutableStateOf(false) }

    var useProxy by remember(existing?.id) { mutableStateOf(existing?.useProxy ?: false) }
    var notifyEnabled by remember(existing?.id) { mutableStateOf(existing?.notifyEnabled ?: true) }
    var enabled by remember(existing?.id) { mutableStateOf(existing?.enabled ?: true) }

    var testing by remember { mutableStateOf(false) }
    var testResultText by remember { mutableStateOf<String?>(null) }
    var testResultOk by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    // Listen for Outlook OAuth2 Custom Tab redirect callback while this screen is active.
    LaunchedEffect(pendingOAuthRequest, useProxy) {
        val req = pendingOAuthRequest ?: return@LaunchedEffect
        viewModel.oauthCallbacks.collect { callbackUrl ->
            oauthBusy = true
            val result = viewModel.completeOutlookOAuth(req, callbackUrl, useProxy)
            oauthBusy = false
            pendingOAuthRequest = null
            result.onSuccess { auth ->
                oauthSessionId = auth.sessionId
                oauthConnected = true
                if (email.isBlank() && !auth.emailHint.isNullOrBlank()) {
                    email = auth.emailHint.orEmpty()
                }
                viewModel.emitSnackbar("Microsoft 账号授权成功")
            }.onFailure { err ->
                viewModel.emitSnackbar("授权失败：${viewModel.friendlyError(err)}")
            }
        }
    }

    val isOutlook = provider == FfiProviderKind.OUTLOOK
    val authType = if (isOutlook) FfiAuthType.O_AUTH2 else FfiAuthType.PASSWORD

    fun switchProvider(next: FfiProviderKind) {
        if (isEditing || next == provider) return
        val oldPreset = providerPreset(provider)
        val nextPreset = providerPreset(next)
        provider = next
        if (label.isBlank() || label == oldPreset.shortName) label = nextPreset.shortName
        colorHex = nextPreset.defaultColorHex
        imapHost = nextPreset.defaultHost
        imapPort = nextPreset.defaultPort.toString()
        smtpHost = ""
        smtpPort = ""
        useTls = nextPreset.defaultTls
        testResultText = null
    }

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
            title = { Text(if (isEditing) "编辑邮箱" else "添加邮箱", style = MaterialTheme.typography.titleLarge) },
            actions = {
                if (isEditing) {
                    IconButton(onClick = { showDeleteDialog = true }) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除邮箱",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Provider preset chips
            if (!isEditing) {
                Text("选择邮箱服务商", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FfiProviderKind.entries.forEach { kind ->
                        val p = providerPreset(kind)
                        FilterChip(
                            selected = kind == provider,
                            onClick = { switchProvider(kind) },
                            label = { Text(p.shortName) },
                        )
                    }
                }
            }

            // Setup instruction card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = preset.setupHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }

            // Outlook OAuth2 PKCE card
            if (isOutlook) {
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Microsoft OAuth2 PKCE 授权", style = MaterialTheme.typography.titleSmall)
                            if (oauthConnected) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = tokens.otpContainer,
                                ) {
                                    Text(
                                        text = "已授权 ✓",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = tokens.otpOnContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = oauthClientId,
                            onValueChange = { oauthClientId = it },
                            label = { Text("Azure Application (Client) ID") },
                            placeholder = { Text("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("consumers" to "个人账号 (consumers)", "common" to "通用 (common)").forEach { (id, title) ->
                                FilterChip(
                                    selected = oauthTenant == id,
                                    onClick = { oauthTenant = id },
                                    label = { Text(title, style = MaterialTheme.typography.labelMedium) },
                                )
                            }
                        }
                        Button(
                            onClick = {
                                val cid = oauthClientId.trim()
                                if (cid.isEmpty()) {
                                    viewModel.emitSnackbar("请先填写 Azure Client ID")
                                    return@Button
                                }
                                scope.launch {
                                    oauthBusy = true
                                    val res = viewModel.beginOutlookOAuth(cid, oauthTenant)
                                    oauthBusy = false
                                    res.onSuccess { req ->
                                        pendingOAuthRequest = req
                                        runCatching { launchOutlookOAuth(context, req) }
                                            .onFailure { err ->
                                                pendingOAuthRequest = null
                                                viewModel.emitSnackbar("无法打开浏览器：${err.message}")
                                            }
                                    }.onFailure { err ->
                                        viewModel.emitSnackbar(viewModel.friendlyError(err))
                                    }
                                }
                            },
                            enabled = !oauthBusy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            if (oauthBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("等待授权回调…")
                            } else {
                                Icon(Icons.AutoMirrored.Outlined.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (oauthConnected) "重新使用 Microsoft 账号登录" else "使用 Microsoft 账号登录")
                            }
                        }
                    }
                }
            }

            // Account basics
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("账号备注名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            // Color swatch picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("标识颜色", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AccountColorSwatches.forEach { hex ->
                        val selected = hex.equals(colorHex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(parseComposeColor(hex))
                                .then(
                                    if (selected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    else Modifier,
                                )
                                .clickable { colorHex = hex },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                enabled = !isEditing,
                label = { Text("邮箱地址") },
                placeholder = { Text("name@example.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!isOutlook) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = {
                        Text(
                            if (isEditing) "应用专用密码 / 授权码（留空则保持不变）"
                            else "应用专用密码 / 授权码",
                        )
                    },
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
            }

            // Custom IMAP settings (always visible for CUSTOM, optional for presets)
            if (provider == FfiProviderKind.CUSTOM || isEditing) {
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
                        Text("IMAP 服务器", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = imapHost,
                                onValueChange = { imapHost = it },
                                label = { Text("主机地址") },
                                placeholder = { Text("imap.example.com") },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                            )
                            OutlinedTextField(
                                value = imapPort,
                                onValueChange = { imapPort = it.filter(Char::isDigit).take(5) },
                                label = { Text("端口") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        SettingSwitchRow(
                            title = "使用 TLS 加密连接",
                            subtitle = "标准 993 端口建议保持开启",
                            checked = useTls,
                            onCheckedChange = { useTls = it },
                        )
                        HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)
                        Text("SMTP 发信服务器（可选，留空自动推断）", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = smtpHost,
                                onValueChange = { smtpHost = it },
                                label = { Text("SMTP 服务器") },
                                placeholder = { Text("smtp.example.com") },
                                singleLine = true,
                                modifier = Modifier.weight(2f),
                            )
                            OutlinedTextField(
                                value = smtpPort,
                                onValueChange = { smtpPort = it.filter(Char::isDigit).take(5) },
                                label = { Text("SMTP 端口") },
                                placeholder = { Text("465") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            // Per-account switches
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(1.dp, tokens.subtleBorder),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SettingSwitchRow(
                        title = "使用全局代理",
                        subtitle = "访问 Gmail / Outlook 时可按账号独立开启代理",
                        checked = useProxy,
                        onCheckedChange = { useProxy = it },
                    )
                    SettingSwitchRow(
                        title = "接收验证码通知",
                        subtitle = "关闭后此邮箱静默收信，不弹验证码系统提醒",
                        checked = notifyEnabled,
                        onCheckedChange = { notifyEnabled = it },
                    )
                    if (isEditing) {
                        SettingSwitchRow(
                            title = "启用同步",
                            subtitle = "停用后跳过后台与手动同步",
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                        )
                    }
                }
            }

            // Connection Test Result
            if (testResultText != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (testResultOk) tokens.otpContainer else MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = testResultText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (testResultOk) tokens.otpOnContainer else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val trimmedEmail = email.trim()
                        if (trimmedEmail.isEmpty()) {
                            viewModel.emitSnackbar("请先填写邮箱地址")
                            return@OutlinedButton
                        }
                        val portNum = imapPort.toIntOrNull()?.takeIf { it in 1..65535 }?.toUShort()
                        val normalizedPass = password.takeIf { it.isNotBlank() }
                            ?.let { normalizePasswordForProvider(provider, it) }
                        scope.launch {
                            testing = true
                            testResultText = null
                            val res = viewModel.testConnection(
                                FfiTestConnectionInput(
                                    provider = provider,
                                    email = trimmedEmail,
                                    imapHost = imapHost.trim().takeIf { it.isNotEmpty() },
                                    imapPort = portNum,
                                    useTls = useTls,
                                    authType = authType,
                                    password = normalizedPass,
                                    oauthSessionId = oauthSessionId,
                                    existingAccountId = existing?.id,
                                    useProxy = useProxy,
                                ),
                            )
                            testing = false
                            res.onSuccess { r ->
                                testResultOk = r.ok
                                testResultText = if (r.ok) {
                                    val countPart = r.inboxTotal?.let { " · 收件箱 $it 封" }.orEmpty()
                                    "连接成功 · 延迟 ${r.latencyMs}ms$countPart"
                                } else {
                                    "连接失败：${r.message}"
                                }
                            }.onFailure { err ->
                                testResultOk = false
                                testResultText = "测试异常：${viewModel.friendlyError(err)}"
                            }
                        }
                    },
                    enabled = !testing && !saving,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("测试连接")
                    }
                }

                Button(
                    onClick = {
                        val trimmedEmail = email.trim()
                        val trimmedLabel = label.trim().ifEmpty { preset.shortName }
                        if (trimmedEmail.isEmpty()) {
                            viewModel.emitSnackbar("请填写邮箱地址")
                            return@Button
                        }
                        val portNum = imapPort.toIntOrNull()?.takeIf { it in 1..65535 }?.toUShort()
                        val trimmedSmtpPort = smtpPort.trim()
                        val smtpPortNum = if (trimmedSmtpPort.isEmpty()) {
                            null
                        } else {
                            trimmedSmtpPort.toIntOrNull()?.takeIf { it in 1..65535 }?.toUShort()
                                ?: run {
                                    viewModel.emitSnackbar("请填写有效的 SMTP 端口（1~65535）")
                                    return@Button
                                }
                        }
                        val trimmedSmtpHost = smtpHost.trim().takeIf { it.isNotEmpty() }
                        val normalizedPass = password.takeIf { it.isNotBlank() }
                            ?.let { normalizePasswordForProvider(provider, it) }

                        if (!isEditing && !isOutlook && normalizedPass.isNullOrBlank()) {
                            viewModel.emitSnackbar("请填写应用专用密码或授权码")
                            return@Button
                        }
                        if (!isEditing && isOutlook && oauthSessionId.isNullOrBlank()) {
                            viewModel.emitSnackbar("请先完成 Microsoft 账号登录授权")
                            return@Button
                        }

                        scope.launch {
                            saving = true
                            val result = if (existing == null) {
                                viewModel.createAccount(
                                    FfiCreateAccountInput(
                                        provider = provider,
                                        label = trimmedLabel,
                                        color = colorHex,
                                        email = trimmedEmail,
                                        imapHost = imapHost.trim().takeIf { it.isNotEmpty() },
                                        imapPort = portNum,
                                        smtpHost = trimmedSmtpHost,
                                        smtpPort = smtpPortNum,
                                        useTls = useTls,
                                        authType = authType,
                                        password = normalizedPass,
                                        oauthSessionId = oauthSessionId,
                                        oauthClientId = oauthClientId.trim().takeIf { it.isNotEmpty() },
                                        useProxy = useProxy,
                                        notifyEnabled = notifyEnabled,
                                    ),
                                )
                            } else {
                                viewModel.updateAccount(
                                    FfiUpdateAccountInput(
                                        id = existing.id,
                                        label = trimmedLabel,
                                        color = colorHex,
                                        imapHost = imapHost.trim().takeIf { it.isNotEmpty() },
                                        imapPort = portNum,
                                        smtpHost = trimmedSmtpHost,
                                        smtpPort = smtpPortNum,
                                        useTls = useTls,
                                        password = normalizedPass,
                                        oauthSessionId = oauthSessionId,
                                        oauthClientId = oauthClientId.trim().takeIf { it.isNotEmpty() },
                                        useProxy = useProxy,
                                        enabled = enabled,
                                        notifyEnabled = notifyEnabled,
                                    ),
                                )
                            }
                            saving = false
                            result.onSuccess {
                                viewModel.emitSnackbar(if (isEditing) "邮箱配置已保存" else "邮箱已添加")
                                onBack()
                            }.onFailure { err ->
                                viewModel.emitSnackbar(viewModel.friendlyError(err))
                            }
                        }
                    },
                    enabled = !saving && !testing,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text("保存")
                    }
                }
            }

            if (isEditing) {
                OutlinedButton(
                    onClick = { showDeleteDialog = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("删除此邮箱")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDeleteDialog && existing != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("删除邮箱「${existing.label}」？") },
            text = { Text("仅会移除本机缓存邮件与密钥，不会影响服务器上的任何邮件。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        scope.launch {
                            viewModel.deleteAccount(existing.id)
                                .onSuccess {
                                    viewModel.emitSnackbar("已删除邮箱")
                                    onBack()
                                }
                                .onFailure { err ->
                                    viewModel.emitSnackbar(viewModel.friendlyError(err))
                                }
                        }
                    },
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
