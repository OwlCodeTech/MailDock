package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maildock.android.BuildConfig
import com.maildock.android.oem.OemKeepAliveHelper
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.components.LiquidGlassTopBar
import com.maildock.android.ui.components.LocalFloatingNavBarClearance
import com.maildock.android.ui.components.ThemePaletteSheet
import com.maildock.android.ui.emptyUpdateSettingsInput
import com.maildock.android.ui.theme.DEFAULT_ACCENT_COLOR_ID
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.theme.resolveAccentColor
import com.maildock.android.ui.util.normalizeAliasDomainInput
import com.maildock.android.ui.util.normalizeSenderRuleInput
import com.maildock.android.ui.util.notificationModeSummary
import kotlinx.coroutines.launch
import uniffi.maildock_uniffi.FfiNotificationMode
import uniffi.maildock_uniffi.FfiPushRelayMode
import uniffi.maildock_uniffi.FfiThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MailDockViewModel,
    onOpenAccounts: () -> Unit,
    onOpenTransfer: () -> Unit,
    onOpenPush: () -> Unit,
    onOpenSyncProxy: () -> Unit,
    showBackButton: Boolean = false,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val accounts by viewModel.accounts.collectAsState()
    val pushStatus by viewModel.pushStatus.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val tokens = MailDockThemeTokens.colors
    val bottomClearance = LocalFloatingNavBarClearance.current

    var showPaletteSheet by remember { mutableStateOf(false) }

    var batteryUnrestricted by remember {
        mutableStateOf(runCatching { OemKeepAliveHelper.isIgnoringBatteryOptimizations(context) }.getOrDefault(false))
    }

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

    val currentThemeMode = settings?.theme ?: FfiThemeMode.SYSTEM
    val currentAccentRaw = settings?.accentColor ?: DEFAULT_ACCENT_COLOR_ID
    val resolvedAccent = remember(currentAccentRaw) { resolveAccentColor(currentAccentRaw) }
    val themeModeLabel = when (currentThemeMode) {
        FfiThemeMode.SYSTEM -> "跟随系统"
        FfiThemeMode.LIGHT -> "浅色"
        FfiThemeMode.DARK -> "深色"
    }

    Column(Modifier.fillMaxSize()) {
        LiquidGlassTopBar(
            navigationIcon = if (showBackButton && onBack != null) {
                {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            } else {
                null
            },
            title = { Text("设置", style = MaterialTheme.typography.titleLarge) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomClearance + 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Clean status overview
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
                    Text(
                        text = "状态概览",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatusMetricTile(
                            title = "已接入邮箱",
                            value = "${accounts.size} 个",
                            modifier = Modifier.weight(1f),
                        )
                        StatusMetricTile(
                            title = "后台保活",
                            value = when {
                                mobilePrefs.keepAliveForegroundEnabled && batteryUnrestricted -> "最佳"
                                mobilePrefs.keepAliveForegroundEnabled || batteryUnrestricted -> "部分开启"
                                else -> "未配置"
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "推送通道",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = pushStatus,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    val needsBackgroundPopupSetup = !mobilePrefs.keepAliveForegroundEnabled &&
                        (settings?.pushRelayMode ?: FfiPushRelayMode.DISABLED) == FfiPushRelayMode.DISABLED
                    if (needsBackgroundPopupSetup) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "锁屏/退后台及时弹窗需开启「前台持续收信」或配置推送通道",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = onOpenPush,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = "去开启",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Grouped Settings Menu
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(0.8.dp, tokens.subtleBorder),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // Quick Appearance & Theme Accent Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPaletteSheet = true }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(text = "外观与主题色", style = MaterialTheme.typography.titleMedium)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = themeModeLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "·",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(resolvedAccent.swatchColor(tokens.isDark))
                                        .border(0.6.dp, tokens.subtleBorder, CircleShape),
                                )
                                Text(
                                    text = resolvedAccent.labelZh,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(
                        thickness = 0.6.dp,
                        color = tokens.subtleBorder,
                        modifier = Modifier.padding(start = 54.dp),
                    )
                    SettingsMenuRow(
                        icon = Icons.Outlined.AlternateEmail,
                        title = "邮箱账号管理",
                        subtitle = if (accounts.isEmpty()) "添加或管理 IMAP / OAuth2 邮箱"
                        else "${accounts.count { it.enabled }} / ${accounts.size} 个账号已启用",
                        onClick = onOpenAccounts,
                    )
                    HorizontalDivider(
                        thickness = 0.6.dp,
                        color = tokens.subtleBorder,
                        modifier = Modifier.padding(start = 54.dp),
                    )
                    SettingsMenuRow(
                        icon = Icons.Outlined.QrCodeScanner,
                        title = "多端加密同步",
                        subtitle = "扫码从电脑导入、导出二维码或 .mdock 备份",
                        onClick = onOpenTransfer,
                    )
                    HorizontalDivider(
                        thickness = 0.6.dp,
                        color = tokens.subtleBorder,
                        modifier = Modifier.padding(start = 54.dp),
                    )
                    SettingsMenuRow(
                        icon = Icons.Outlined.NotificationsActive,
                        title = "推送通道与国产机保活",
                        subtitle = "FCM / UnifiedPush / ntfy、E2EE 密钥与自启动",
                        onClick = onOpenPush,
                    )
                    HorizontalDivider(
                        thickness = 0.6.dp,
                        color = tokens.subtleBorder,
                        modifier = Modifier.padding(start = 54.dp),
                    )
                    SettingsMenuRow(
                        icon = Icons.Outlined.Tune,
                        title = "网络代理与收信偏好",
                        subtitle = buildString {
                            append(if (settings?.proxyEnabled == true) "代理已开启" else "直连")
                            append(" · ")
                            append("每 ${settings?.pollIntervalSec ?: 30uL}s 轮询")
                            append(" · ")
                            append(if (mobilePrefs.backgroundHtmlDefault) "默认 HTML" else "纯文本优先")
                        },
                        onClick = onOpenSyncProxy,
                    )
                }
            }

            // Quick Reading & Smart Notification Strategy
            val currentNotificationMode = settings?.notificationMode ?: FfiNotificationMode.SMART_IMPORTANT
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(0.8.dp, tokens.subtleBorder),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "智能通知策略",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        val modes = listOf(
                            FfiNotificationMode.OTP_ONLY to "仅验证码",
                            FfiNotificationMode.SMART_IMPORTANT to "智能重要",
                            FfiNotificationMode.ALL to "全部邮件",
                        )
                        modes.forEachIndexed { idx, (mode, label) ->
                            SegmentedButton(
                                selected = currentNotificationMode == mode,
                                onClick = { viewModel.updateNotificationMode(mode) },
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
                        text = notificationModeSummary(currentNotificationMode),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(thickness = 0.6.dp, color = tokens.subtleBorder)
                    SettingSwitchRow(
                        title = "自动加载远程图片",
                        subtitle = "阅读 HTML 邮件时自动显示远程图片，关闭可拦截追踪像素",
                        checked = settings?.autoLoadRemoteImages ?: true,
                        onCheckedChange = { viewModel.updateAutoLoadRemoteImages(it) },
                    )
                }
            }

            var senderRuleTab by remember { mutableIntStateOf(0) }
            var senderRuleInput by remember { mutableStateOf("") }
            var isSavingSenderRules by remember { mutableStateOf(false) }
            val vipSenders = settings?.vipSenders.orEmpty()
            val mutedSenders = settings?.mutedSenders.orEmpty()

            SenderNotificationRulesCard(
                selectedTab = senderRuleTab,
                vipSenders = vipSenders,
                mutedSenders = mutedSenders,
                ruleInput = senderRuleInput,
                isSaving = isSavingSenderRules,
                onSelectTab = { senderRuleTab = it },
                onRuleInputChange = { senderRuleInput = it },
                onAddRule = {
                    val normalized = normalizeSenderRuleInput(senderRuleInput)
                    if (normalized.isEmpty()) return@SenderNotificationRulesCard
                    if (senderRuleTab == 0) {
                        if (normalized in vipSenders) {
                            senderRuleInput = ""
                            viewModel.emitSnackbar("该规则已在 VIP 列表中")
                            return@SenderNotificationRulesCard
                        }
                        isSavingSenderRules = true
                        viewModel.updateNotificationSenderRules(
                            vipSenders = vipSenders + normalized,
                            mutedSenders = mutedSenders.filterNot { it == normalized },
                        ) { result ->
                            isSavingSenderRules = false
                            result.onSuccess {
                                senderRuleInput = ""
                                viewModel.emitSnackbar("已添加 VIP 规则 $normalized")
                            }
                        }
                    } else {
                        if (normalized in mutedSenders) {
                            senderRuleInput = ""
                            viewModel.emitSnackbar("该规则已在静音列表中")
                            return@SenderNotificationRulesCard
                        }
                        isSavingSenderRules = true
                        viewModel.updateNotificationSenderRules(
                            vipSenders = vipSenders.filterNot { it == normalized },
                            mutedSenders = mutedSenders + normalized,
                        ) { result ->
                            isSavingSenderRules = false
                            result.onSuccess {
                                senderRuleInput = ""
                                viewModel.emitSnackbar("已静音规则 $normalized（验证码仍放行）")
                            }
                        }
                    }
                },
                onRemoveRule = { target ->
                    isSavingSenderRules = true
                    if (senderRuleTab == 0) {
                        viewModel.updateNotificationSenderRules(
                            vipSenders = vipSenders.filterNot { it == target },
                        ) { result ->
                            isSavingSenderRules = false
                            result.onSuccess {
                                viewModel.emitSnackbar("已移除 VIP 规则 $target")
                            }
                        }
                    } else {
                        viewModel.updateNotificationSenderRules(
                            mutedSenders = mutedSenders.filterNot { it == target },
                        ) { result ->
                            isSavingSenderRules = false
                            result.onSuccess {
                                viewModel.emitSnackbar("已移除静音规则 $target")
                            }
                        }
                    }
                },
            )

            var domainInput by remember { mutableStateOf("") }
            var isSavingDomains by remember { mutableStateOf(false) }
            val aliasDomains = settings?.aliasDomains.orEmpty()

            AliasDomainsSettingsCard(
                domains = aliasDomains,
                domainInput = domainInput,
                isSaving = isSavingDomains,
                onDomainInputChange = { domainInput = it },
                onAddDomain = {
                    val normalized = normalizeAliasDomainInput(domainInput)
                    if (normalized.isEmpty()) return@AliasDomainsSettingsCard
                    if (normalized in aliasDomains) {
                        domainInput = ""
                        viewModel.emitSnackbar("该域名已添加")
                        return@AliasDomainsSettingsCard
                    }
                    isSavingDomains = true
                    viewModel.updateAliasDomains(aliasDomains + normalized) { result ->
                        isSavingDomains = false
                        result.onSuccess {
                            domainInput = ""
                            viewModel.emitSnackbar("已添加域名 $normalized")
                        }
                    }
                },
                onRemoveDomain = { target ->
                    isSavingDomains = true
                    viewModel.updateAliasDomains(aliasDomains.filterNot { it == target }) { result ->
                        isSavingDomains = false
                        result.onSuccess {
                            viewModel.emitSnackbar("已移除域名 $target")
                        }
                    }
                },
            )

            Spacer(Modifier.height(2.dp))
            Text(
                text = "MailDock Android v${BuildConfig.VERSION_NAME} · ${if (BuildConfig.FCM_ENABLED) "FCM" else "No-FCM"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }

    if (showPaletteSheet) {
        ThemePaletteSheet(
            currentAccentColor = currentAccentRaw,
            currentThemeMode = currentThemeMode,
            onSelectThemeMode = { nextMode ->
                scope.launch {
                    viewModel.updateSettings(
                        emptyUpdateSettingsInput().copy(theme = nextMode),
                    ).onFailure { err ->
                        viewModel.emitSnackbar("切换外观失败：${viewModel.friendlyError(err)}")
                    }
                }
            },
            onApplyAccentColor = { nextAccent ->
                scope.launch {
                    viewModel.updateSettings(
                        emptyUpdateSettingsInput().copy(accentColor = nextAccent),
                    ).onFailure { err ->
                        viewModel.emitSnackbar("保存主题色失败：${viewModel.friendlyError(err)}")
                    }
                }
            },
            onDismiss = { showPaletteSheet = false },
        )
    }
}

@Composable
private fun StatusMetricTile(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun SettingsMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun SenderNotificationRulesCard(
    selectedTab: Int,
    vipSenders: List<String>,
    mutedSenders: List<String>,
    ruleInput: String,
    isSaving: Boolean,
    onSelectTab: (Int) -> Unit,
    onRuleInputChange: (String) -> Unit,
    onAddRule: () -> Unit,
    onRemoveRule: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val activeRules = if (selectedTab == 0) vipSenders else mutedSenders
    val canAdd = !isSaving && normalizeSenderRuleInput(ruleInput).isNotEmpty()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(0.8.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "重要发件人 (VIP) 与静音发件人",
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                val tabs = listOf(
                    "VIP 重要发件人 (${vipSenders.size})",
                    "已静音发件人 (${mutedSenders.size})",
                )
                tabs.forEachIndexed { idx, label ->
                    SegmentedButton(
                        selected = selectedTab == idx,
                        onClick = { onSelectTab(idx) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = tabs.size),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (activeRules.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    activeRules.forEach { rule ->
                        InputChip(
                            selected = false,
                            enabled = !isSaving,
                            onClick = { onRemoveRule(rule) },
                            label = {
                                Text(
                                    text = rule,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "移除 $rule",
                                    modifier = Modifier.size(15.dp),
                                )
                            },
                        )
                    }
                }
            } else {
                Text(
                    text = if (selectedTab == 0) {
                        "暂未添加 VIP 重要发件人，也可在收件箱长按任意邮件一键设置"
                    } else {
                        "暂未静音任何发件人，也可在收件箱长按任意邮件一键静音"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = ruleInput,
                    onValueChange = onRuleInputChange,
                    placeholder = { Text("user@example.com 或 @domain.com") },
                    singleLine = true,
                    enabled = !isSaving,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (canAdd) onAddRule() },
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onAddRule,
                    enabled = canAdd,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text("添加", style = MaterialTheme.typography.labelLarge)
                }
            }

            Text(
                text = if (selectedTab == 0) {
                    "VIP 发件人的收件箱新邮件始终弹窗提醒；精确邮箱优先级高于 @域名 规则。"
                } else {
                    "已静音发件人的普通新邮件不再弹窗提醒，但验证码邮件仍会自动放行。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AliasDomainsSettingsCard(
    domains: List<String>,
    domainInput: String,
    isSaving: Boolean,
    onDomainInputChange: (String) -> Unit,
    onAddDomain: () -> Unit,
    onRemoveDomain: (String) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val canAdd = !isSaving && normalizeAliasDomainInput(domainInput).isNotEmpty()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(0.8.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "自定义域名与无限别名",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Text(
                text = "配合 Cloudflare Email Routing Catch-all 转发，自动识别原收件别名并在账密库一键生成专属别名邮箱。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (domains.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    domains.forEach { domain ->
                        InputChip(
                            selected = false,
                            enabled = !isSaving,
                            onClick = { onRemoveDomain(domain) },
                            label = {
                                Text(
                                    text = "@$domain",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "移除 $domain",
                                    modifier = Modifier.size(15.dp),
                                )
                            },
                        )
                    }
                }
            } else {
                Text(
                    text = "暂未配置自定义域名（单收件人转发与 + 别名仍会自动识别）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = domainInput,
                    onValueChange = onDomainInputChange,
                    placeholder = { Text("例如 example.com") },
                    singleLine = true,
                    enabled = !isSaving,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = { if (canAdd) onAddDomain() },
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = onAddDomain,
                    enabled = canAdd,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text("添加", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
