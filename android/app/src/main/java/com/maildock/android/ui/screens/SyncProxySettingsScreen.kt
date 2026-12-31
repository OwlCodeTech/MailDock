package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.ThemeAccentInlineSelector
import com.maildock.android.ui.components.ThemePaletteSheet
import com.maildock.android.ui.emptyUpdateSettingsInput
import com.maildock.android.ui.theme.DEFAULT_ACCENT_COLOR_ID
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.notificationModeSummary
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiNotificationMode
import uniffi.maildock_uniffi.FfiProxyProtocol
import uniffi.maildock_uniffi.FfiThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncProxySettingsScreen(
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val settings by viewModel.settings.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val tokens = MailDockThemeTokens.colors

    var proxyEnabled by remember(settings) { mutableStateOf(settings?.proxyEnabled ?: false) }
    var proxyProtocol by remember(settings) { mutableStateOf(settings?.proxyProtocol ?: FfiProxyProtocol.HTTP) }
    var proxyHost by remember(settings) { mutableStateOf(settings?.proxyHost ?: "127.0.0.1") }
    var proxyPort by remember(settings) { mutableStateOf((settings?.proxyPort?.toInt() ?: 7890).toString()) }
    var proxyUsername by remember(settings) { mutableStateOf(settings?.proxyUsername.orEmpty()) }
    var proxyPassword by remember { mutableStateOf("") }
    var showProxyPassword by remember { mutableStateOf(false) }
    var clearProxyPassword by remember { mutableStateOf(false) }

    var pollIntervalSec by remember(settings) {
        mutableStateOf((settings?.pollIntervalSec ?: 30uL).toString())
    }
    var maxMessages by remember(settings) {
        mutableStateOf((settings?.maxMessagesPerAccount ?: 50u).toString())
    }
    var theme by remember(settings) { mutableStateOf(settings?.theme ?: FfiThemeMode.SYSTEM) }
    var accentColor by remember(settings) { mutableStateOf(settings?.accentColor ?: DEFAULT_ACCENT_COLOR_ID) }
    var showPaletteSheet by remember { mutableStateOf(false) }
    var notifyOnOtp by remember(settings) { mutableStateOf(settings?.notifyOnOtp ?: true) }
    var notificationMode by remember(settings) {
        mutableStateOf(settings?.notificationMode ?: FfiNotificationMode.SMART_IMPORTANT)
    }
    var autoCopyOtp by remember(settings) { mutableStateOf(settings?.autoCopyOtp ?: false) }
    var autoLoadRemoteImages by remember(settings) { mutableStateOf(settings?.autoLoadRemoteImages ?: true) }
    var htmlDefault by remember(mobilePrefs.backgroundHtmlDefault) {
        mutableStateOf(mobilePrefs.backgroundHtmlDefault)
    }
    var outlookClientId by remember(settings) { mutableStateOf(settings?.outlookDefaultClientId.orEmpty()) }

    var saving by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                }
            },
            title = { Text("网络代理与收信偏好", style = MaterialTheme.typography.titleLarge) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Global Proxy Card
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
                    Text("全局网络代理", style = MaterialTheme.typography.titleMedium)

                    SettingSwitchRow(
                        title = "启用全局代理",
                        subtitle = "仅对开启「使用全局代理」的邮箱账号生效",
                        checked = proxyEnabled,
                        onCheckedChange = { proxyEnabled = it },
                    )

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val protocols = listOf(FfiProxyProtocol.HTTP to "HTTP", FfiProxyProtocol.SOCKS5 to "SOCKS5")
                        protocols.forEachIndexed { idx, (proto, label) ->
                            SegmentedButton(
                                selected = proxyProtocol == proto,
                                onClick = { proxyProtocol = proto },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = protocols.size),
                            ) {
                                Text(label)
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = proxyHost,
                            onValueChange = { proxyHost = it },
                            label = { Text("代理主机") },
                            placeholder = { Text("127.0.0.1") },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = proxyPort,
                            onValueChange = { proxyPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("端口") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    OutlinedTextField(
                        value = proxyUsername,
                        onValueChange = { proxyUsername = it },
                        label = { Text("代理用户名（可选）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = proxyPassword,
                        onValueChange = { proxyPassword = it; if (it.isNotEmpty()) clearProxyPassword = false },
                        label = {
                            Text(
                                if (settings?.proxyHasPassword == true) "代理密码（已加密保存，留空不变）"
                                else "代理密码（可选）",
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showProxyPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showProxyPassword = !showProxyPassword }) {
                                Icon(
                                    imageVector = if (showProxyPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (settings?.proxyHasPassword == true) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = clearProxyPassword, onCheckedChange = { clearProxyPassword = it })
                            Text("清除已保存的代理密码", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // 2. Sync & Cache Card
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
                    Text("自动收信与缓存", style = MaterialTheme.typography.titleMedium)

                    OutlinedTextField(
                        value = pollIntervalSec,
                        onValueChange = { pollIntervalSec = it.filter(Char::isDigit).take(4) },
                        label = { Text("自动轮询间隔（秒，15 ~ 3600）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(15, 30, 60, 120, 300).forEach { sec ->
                            FilterChip(
                                selected = pollIntervalSec == sec.toString(),
                                onClick = { pollIntervalSec = sec.toString() },
                                label = { Text("$sec 秒") },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = maxMessages,
                        onValueChange = { maxMessages = it.filter(Char::isDigit).take(3) },
                        label = { Text("单邮箱最大缓存邮件数（10 ~ 200）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 50, 100).forEach { count ->
                            FilterChip(
                                selected = maxMessages == count.toString(),
                                onClick = { maxMessages = count.toString() },
                                label = { Text("$count 封") },
                            )
                        }
                    }
                }
            }

            // 3. Appearance, Reading & Notifications Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(0.8.dp, tokens.subtleBorder),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("外观、通知与阅读体验", style = MaterialTheme.typography.titleMedium)

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val themes = listOf(
                            FfiThemeMode.SYSTEM to "跟随系统",
                            FfiThemeMode.LIGHT to "浅色",
                            FfiThemeMode.DARK to "深色",
                        )
                        themes.forEachIndexed { idx, (mode, title) ->
                            SegmentedButton(
                                selected = theme == mode,
                                onClick = {
                                    theme = mode
                                    scope.launch {
                                        viewModel.updateSettings(emptyUpdateSettingsInput().copy(theme = mode))
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(index = idx, count = themes.size),
                            ) {
                                Text(title)
                            }
                        }
                    }

                    ThemeAccentInlineSelector(
                        currentAccentColor = accentColor,
                        onSelectPreset = { nextAccent ->
                            accentColor = nextAccent
                            scope.launch {
                                viewModel.updateSettings(emptyUpdateSettingsInput().copy(accentColor = nextAccent))
                            }
                        },
                        onOpenPaletteSheet = { showPaletteSheet = true },
                    )

                    HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("智能通知策略", style = MaterialTheme.typography.titleSmall)
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val modes = listOf(
                                FfiNotificationMode.OTP_ONLY to "仅验证码",
                                FfiNotificationMode.SMART_IMPORTANT to "智能重要",
                                FfiNotificationMode.ALL to "全部邮件",
                            )
                            modes.forEachIndexed { idx, (mode, label) ->
                                SegmentedButton(
                                    selected = notificationMode == mode,
                                    onClick = { notificationMode = mode },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                                ) {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Text(
                            text = notificationModeSummary(notificationMode),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    SettingSwitchRow(
                        title = "新验证码系统通知",
                        subtitle = "收到新验证码邮件时弹出高优先级通知并附带一键复制按钮",
                        checked = notifyOnOtp,
                        onCheckedChange = { notifyOnOtp = it },
                    )

                    SettingSwitchRow(
                        title = "收到新验证码时自动复制到剪贴板",
                        subtitle = "仅对增量新到达邮件生效，首次历史回填 30 封不会覆盖剪贴板",
                        checked = autoCopyOtp,
                        onCheckedChange = { autoCopyOtp = it },
                    )

                    SettingSwitchRow(
                        title = "自动加载远程图片",
                        subtitle = "阅读 HTML 邮件时自动显示远程图片，关闭可拦截追踪像素",
                        checked = autoLoadRemoteImages,
                        onCheckedChange = { autoLoadRemoteImages = it },
                    )

                    SettingSwitchRow(
                        title = "正文默认加载 HTML（关闭更省内存）",
                        subtitle = "关闭时零 WebView 启动，阅读邮件秒开且内存极低；仍可按需点开单封 HTML",
                        checked = htmlDefault,
                        onCheckedChange = { htmlDefault = it },
                    )

                    OutlinedTextField(
                        value = outlookClientId,
                        onValueChange = { outlookClientId = it },
                        label = { Text("默认 Outlook Azure Client ID（可选）") },
                        placeholder = { Text("添加 Outlook 账号时自动预填") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Button(
                onClick = {
                    val portNum = proxyPort.toIntOrNull()?.takeIf { it in 1..65535 }
                    if (proxyEnabled && (proxyHost.isBlank() || portNum == null)) {
                        viewModel.emitSnackbar("请填写有效的代理主机和端口（1~65535）")
                        return@Button
                    }
                    val pollSec = pollIntervalSec.toLongOrNull()?.coerceIn(15L, 3600L)
                    if (pollSec == null) {
                        viewModel.emitSnackbar("请填写有效的轮询间隔（15~3600 秒）")
                        return@Button
                    }
                    val maxMsg = maxMessages.toIntOrNull()?.coerceIn(10, 200)
                    if (maxMsg == null) {
                        viewModel.emitSnackbar("请填写有效的缓存邮件数（10~200）")
                        return@Button
                    }

                    val passwordUpdate: String? = when {
                        clearProxyPassword -> ""
                        proxyPassword.isNotEmpty() -> proxyPassword
                        else -> null
                    }

                    scope.launch {
                        saving = true
                        viewModel.setBackgroundHtmlDefault(htmlDefault)
                        val res = viewModel.updateSettings(
                            emptyUpdateSettingsInput().copy(
                                proxyEnabled = proxyEnabled,
                                proxyProtocol = proxyProtocol,
                                proxyHost = proxyHost.trim(),
                                proxyPort = (portNum ?: 7890).toUShort(),
                                proxyUsername = proxyUsername.trim(),
                                proxyPassword = passwordUpdate,
                                pollIntervalSec = pollSec.toULong(),
                                maxMessagesPerAccount = maxMsg.toUInt(),
                                theme = theme,
                                accentColor = accentColor,
                                notifyOnOtp = notifyOnOtp,
                                notifyOnNewMail = notificationMode != FfiNotificationMode.OTP_ONLY,
                                notificationMode = notificationMode,
                                autoCopyOtp = autoCopyOtp,
                                autoLoadRemoteImages = autoLoadRemoteImages,
                                outlookDefaultClientId = outlookClientId.trim(),
                            ),
                        )
                        saving = false
                        res.onSuccess {
                            proxyPassword = ""
                            clearProxyPassword = false
                            viewModel.emitSnackbar("设置已保存")
                        }.onFailure { err ->
                            viewModel.emitSnackbar("保存失败：${viewModel.friendlyError(err)}")
                        }
                    }
                },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("正在保存…")
                } else {
                    Text("保存设置")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showPaletteSheet) {
        ThemePaletteSheet(
            currentAccentColor = accentColor,
            currentThemeMode = theme,
            onSelectThemeMode = { nextMode ->
                theme = nextMode
                scope.launch {
                    viewModel.updateSettings(emptyUpdateSettingsInput().copy(theme = nextMode))
                }
            },
            onApplyAccentColor = { nextAccent ->
                accentColor = nextAccent
                scope.launch {
                    viewModel.updateSettings(emptyUpdateSettingsInput().copy(accentColor = nextAccent))
                        .onFailure { err ->
                            viewModel.emitSnackbar("保存主题色失败：${viewModel.friendlyError(err)}")
                        }
                }
            },
            onDismiss = { showPaletteSheet = false },
        )
    }
}
