package com.maildock.android.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.maildock.android.BuildConfig
import com.maildock.android.core.PushChannelChoice
import com.maildock.android.oem.OemKeepAliveHelper
import com.maildock.android.push.DeviceEnvironmentDetector
import com.maildock.android.push.OemBrand
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.copyTextToClipboard
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PushSettingsScreen(
    viewModel: MailDockViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val tokens = MailDockThemeTokens.colors

    val profile = remember { DeviceEnvironmentDetector.detect(context) }
    val pushStatus by viewModel.pushStatus.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val settings by viewModel.settings.collectAsState()

    var batteryUnrestricted by remember {
        mutableStateOf(runCatching { OemKeepAliveHelper.isIgnoringBatteryOptimizations(context) }.getOrDefault(false))
    }
    val detectedDistributors = remember { detectUnifiedPushDistributors(context) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryUnrestricted =
                    runCatching { OemKeepAliveHelper.isIgnoringBatteryOptimizations(context) }.getOrDefault(false)
                viewModel.refreshMobilePrefs()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var wsUrl by remember(mobilePrefs.ntfyWsUrl) { mutableStateOf(mobilePrefs.ntfyWsUrl) }
    var wsToken by remember { mutableStateOf("") }
    var showWsToken by remember { mutableStateOf(false) }
    var clearWsToken by remember { mutableStateOf(false) }

    var revealedE2eeKey by remember { mutableStateOf<String?>(null) }
    var showManualKeyDialog by remember { mutableStateOf(false) }
    var showRegenKeyDialog by remember { mutableStateOf(false) }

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
            title = { Text("推送通道与国产机保活", style = MaterialTheme.typography.titleLarge) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Auto-detected Device Environment Card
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
                    Text("设备推送环境检测", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EnvPill("品牌：${oemDisplayName(profile.oemBrand)}")
                        EnvPill("GMS：${if (profile.isGmsAvailable) "可用" else "不可用"}")
                        EnvPill("FCM 编译：${if (BuildConfig.FCM_ENABLED) "已启用" else "No-FCM"}")
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = tokens.otpContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = "当前状态：$pushStatus",
                                style = MaterialTheme.typography.labelLarge,
                                color = tokens.otpOnContainer,
                            )
                            Text(
                                text = "推荐策略：${profile.recommendationReason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.otpOnContainer,
                            )
                        }
                    }
                }
            }

            // 2. Push Channel Selector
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
                    Text("推送通道选择", style = MaterialTheme.typography.titleMedium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PushChannelChoice.entries.forEach { choice ->
                            FilterChip(
                                selected = mobilePrefs.activePushChannel == choice,
                                onClick = { viewModel.selectPushChannel(choice) },
                                label = { Text(pushChannelLabel(choice)) },
                            )
                        }
                    }
                    Text(
                        text = "无论选择何种远程推送通道，本地定时收信均会独立兜底，确保不漏验证码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // 3. FCM Card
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
                    Text("FCM (Firebase Cloud Messaging)", style = MaterialTheme.typography.titleMedium)
                    if (BuildConfig.FCM_ENABLED) {
                        val token = mobilePrefs.fcmDeviceToken
                        if (!token.isNullOrBlank()) {
                            Text(
                                text = token,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            OutlinedButton(
                                onClick = {
                                    copyTextToClipboard(context, "MailDock FCM Token", token)
                                    viewModel.emitSnackbar("FCM Device Token 已复制，可粘贴到电脑端中继设置")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("复制 FCM Token")
                            }
                        } else {
                            Text(
                                text = "已启用 FCM，正在等待 Google Play 服务下发设备令牌…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Text(
                            text = "当前安装包为无 FCM 版本（构建时未配置 google-services.json）。国行无 GMS 设备可直接使用下方 UnifiedPush、ntfy WebSocket 或前台持续收信。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 4. UnifiedPush Card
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
                    Text("UnifiedPush", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (detectedDistributors.isEmpty()) {
                            "未检测到 UnifiedPush 分发器（如 ntfy、Sunup）"
                        } else {
                            "检测到分发器：${detectedDistributors.joinToString(", ")}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val endpoint = mobilePrefs.unifiedPushEndpoint
                    if (!endpoint.isNullOrBlank()) {
                        Text(
                            text = endpoint,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!endpoint.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = {
                                    copyTextToClipboard(context, "MailDock UnifiedPush Endpoint", endpoint)
                                    viewModel.emitSnackbar("UnifiedPush Endpoint 已复制")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("复制端点")
                            }
                        }
                        OutlinedButton(
                            onClick = { viewModel.reregisterUnifiedPush() },
                            enabled = detectedDistributors.isNotEmpty(),
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("重新注册")
                        }
                    }
                }
            }

            // 5. Built-in ntfy / WebSocket Card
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
                    Text("内置 ntfy / WebSocket 通道", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = wsUrl,
                        onValueChange = { wsUrl = it },
                        label = { Text("WebSocket 地址 (仅允许 wss://)") },
                        placeholder = { Text("wss://ntfy.sh/your-topic/ws") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = wsToken,
                        onValueChange = { wsToken = it; if (it.isNotEmpty()) clearWsToken = false },
                        label = {
                            Text(
                                if (mobilePrefs.hasNtfyWsToken) "Bearer Token（已通过 Keystore 加密保存，留空不变）"
                                else "Bearer Token（可选，Android Keystore 加密保存）",
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showWsToken) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showWsToken = !showWsToken }) {
                                Icon(
                                    imageVector = if (showWsToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = null,
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (mobilePrefs.hasNtfyWsToken) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = clearWsToken, onCheckedChange = { clearWsToken = it })
                            Text("清除已保存的 Bearer Token", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Button(
                        onClick = {
                            val trimmed = wsUrl.trim()
                            if (trimmed.isNotEmpty() && !trimmed.startsWith("wss://", ignoreCase = true)) {
                                viewModel.emitSnackbar("仅支持安全加密的 wss:// 地址")
                                return@Button
                            }
                            viewModel.saveNtfyWebSocketConfig(trimmed, wsToken, clearWsToken)
                            wsToken = ""
                            clearWsToken = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("保存并连接 WebSocket")
                    }
                }
            }

            // 6. E2EE Pairing Key Card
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text("端到端加密 (E2EE) 配对密钥", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        text = if (settings?.pushE2eeHasKey == true) {
                            "状态：已配置（所有推送通知载荷均由本机 AES-256-GCM 解密，中继服务器无法读取验证码明文）"
                        } else {
                            "状态：尚未生成。点击下方按钮生成或从电脑端填入同一密钥即可完成配对。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (revealedE2eeKey != null) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = revealedE2eeKey.orEmpty(),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                viewModel.getOrCreateE2eeKey().onSuccess { key ->
                                    revealedE2eeKey = key
                                    copyTextToClipboard(context, "MailDock E2EE Key", key, sensitive = true)
                                    viewModel.emitSnackbar("E2EE 密钥已复制（已标记敏感内容）")
                                }.onFailure { err ->
                                    viewModel.emitSnackbar(viewModel.friendlyError(err))
                                }
                            }
                        }) {
                            Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("查看 / 复制密钥")
                        }
                        OutlinedButton(onClick = { showManualKeyDialog = true }) {
                            Text("手动填入电脑密钥")
                        }
                        TextButton(onClick = { showRegenKeyDialog = true }) {
                            Text("重新生成密钥", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            // 7. Chinese OEM Keep-Alive Zone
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BatteryChargingFull,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text("国产机后台保活专区", style = MaterialTheme.typography.titleMedium)
                    }
                    SettingSwitchRow(
                        title = "前台持续收信服务",
                        subtitle = "常驻低打扰通知栏，显著降低 MIUI / HarmonyOS / ColorOS / OriginOS 杀后台概率",
                        checked = mobilePrefs.keepAliveForegroundEnabled,
                        onCheckedChange = viewModel::setKeepAliveForeground,
                    )
                    HorizontalDivider(color = tokens.subtleBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("电池优化白名单", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (batteryUnrestricted) "已允许无限制后台运行 ✓" else "当前受系统电池优化限制",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (batteryUnrestricted) tokens.otpAccent
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(OemKeepAliveHelper.createBatteryOptimizationIntent(context))
                            }.onFailure {
                                viewModel.emitSnackbar("无法打开电池优化设置")
                            }
                        }) {
                            Text("前往关闭电池优化")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val target = OemKeepAliveHelper.resolve(
                                    context,
                                    OemKeepAliveHelper.createOemAutostartIntents(profile.oemBrand),
                                )
                                context.startActivity(target)
                            }.onFailure {
                                viewModel.emitSnackbar("无法打开自启动管理页面")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Launch, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("打开本机自启动管理（${oemDisplayName(profile.oemBrand)}）")
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = "${oemDisplayName(profile.oemBrand)} 保活推荐步骤：",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            OemKeepAliveHelper.getOemGuideSteps(profile.oemBrand).forEachIndexed { idx, step ->
                                Text(
                                    text = "${idx + 1}. $step",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showManualKeyDialog) {
        var inputKey by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualKeyDialog = false },
            title = { Text("手动填入电脑端 E2EE 密钥") },
            text = {
                OutlinedTextField(
                    value = inputKey,
                    onValueChange = { inputKey = it },
                    label = { Text("Base64 编码的 32 字节密钥") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            viewModel.saveManualE2eeKey(inputKey).onSuccess {
                                showManualKeyDialog = false
                                revealedE2eeKey = inputKey.trim()
                                viewModel.emitSnackbar("E2EE 配对密钥已更新")
                            }.onFailure { err ->
                                viewModel.emitSnackbar(viewModel.friendlyError(err))
                            }
                        }
                    },
                    enabled = inputKey.isNotBlank(),
                ) { Text("保存密钥") }
            },
            dismissButton = {
                TextButton(onClick = { showManualKeyDialog = false }) { Text("取消") }
            },
        )
    }

    if (showRegenKeyDialog) {
        AlertDialog(
            onDismissRequest = { showRegenKeyDialog = false },
            title = { Text("重新生成 E2EE 密钥？") },
            text = { Text("重新生成后，旧密钥加密的推送通知将无法解密，你需要把新密钥同步到电脑端 MailDock。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRegenKeyDialog = false
                        scope.launch {
                            viewModel.regenerateE2eeKey().onSuccess { newKey ->
                                revealedE2eeKey = newKey
                                copyTextToClipboard(context, "MailDock E2EE Key", newKey, sensitive = true)
                                viewModel.emitSnackbar("已重新生成密钥并复制到剪贴板")
                            }.onFailure { err ->
                                viewModel.emitSnackbar(viewModel.friendlyError(err))
                            }
                        }
                    },
                ) { Text("确认重置", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showRegenKeyDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun EnvPill(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

private fun pushChannelLabel(choice: PushChannelChoice): String = when (choice) {
    PushChannelChoice.AUTO -> "自动择优"
    PushChannelChoice.FCM -> "FCM"
    PushChannelChoice.UNIFIED_PUSH -> "UnifiedPush"
    PushChannelChoice.NTFY_WS -> "ntfy / WS"
    PushChannelChoice.LOCAL_ONLY -> "仅本地轮询"
}

private fun oemDisplayName(brand: OemBrand): String = when (brand) {
    OemBrand.PIXEL -> "Google Pixel"
    OemBrand.XIAOMI -> "小米 / Redmi / POCO"
    OemBrand.HUAWEI -> "华为"
    OemBrand.HONOR -> "荣耀"
    OemBrand.OPPO -> "OPPO / 一加 / realme"
    OemBrand.VIVO -> "vivo / iQOO"
    OemBrand.OTHER -> "标准 Android"
}

private fun detectUnifiedPushDistributors(context: Context): List<String> = runCatching {
    context.packageManager
        .queryBroadcastReceivers(Intent("org.unifiedpush.android.distributor.REGISTER"), 0)
        .filter { it.activityInfo.exported }
        .map { it.activityInfo.packageName }
        .distinct()
}.getOrDefault(emptyList())
