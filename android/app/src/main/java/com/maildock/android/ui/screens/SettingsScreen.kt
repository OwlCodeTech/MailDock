package com.maildock.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.maildock.android.BuildConfig
import com.maildock.android.oem.OemKeepAliveHelper
import com.maildock.android.ui.MailDockViewModel
import com.maildock.android.ui.theme.MailDockThemeTokens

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
    val accounts by viewModel.accounts.collectAsState()
    val pushStatus by viewModel.pushStatus.collectAsState()
    val mobilePrefs by viewModel.mobilePrefs.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val tokens = MailDockThemeTokens.colors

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

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            navigationIcon = {
                if (showBackButton && onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            },
            title = { Text("设置", style = MaterialTheme.typography.titleLarge) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Quick status summary card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(1.dp, tokens.subtleBorder),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "运行状态总览",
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
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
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
                }
            }

            // Grouped Settings Menu
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
                border = BorderStroke(1.dp, tokens.subtleBorder),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    SettingsMenuRow(
                        icon = Icons.Outlined.AlternateEmail,
                        title = "邮箱账号管理",
                        subtitle = if (accounts.isEmpty()) "点击添加或管理 IMAP / OAuth2 邮箱"
                        else "${accounts.count { it.enabled }} / ${accounts.size} 个账号已启用",
                        onClick = onOpenAccounts,
                    )
                    HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(start = 56.dp))
                    SettingsMenuRow(
                        icon = Icons.Outlined.QrCodeScanner,
                        title = "多端加密同步",
                        subtitle = "扫码从电脑导入、导出二维码或 .mdock 加密包",
                        onClick = onOpenTransfer,
                    )
                    HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(start = 56.dp))
                    SettingsMenuRow(
                        icon = Icons.Outlined.NotificationsActive,
                        title = "推送通道与国产机保活",
                        subtitle = "FCM / UnifiedPush / ntfy WebSocket、E2EE 密钥与自启动",
                        onClick = onOpenPush,
                    )
                    HorizontalDivider(color = tokens.subtleBorder, modifier = Modifier.padding(start = 56.dp))
                    SettingsMenuRow(
                        icon = Icons.Outlined.Tune,
                        title = "网络代理、收信与外观",
                        subtitle = buildString {
                            append(if (settings?.proxyEnabled == true) "代理已开启" else "直连")
                            append(" · ")
                            append("每 ${settings?.pollIntervalSec ?: 60uL}s 轮询")
                            append(" · ")
                            append(if (mobilePrefs.backgroundHtmlDefault) "默认 HTML" else "纯文本省内存")
                        },
                        onClick = onOpenSyncProxy,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "MailDock Android v${BuildConfig.VERSION_NAME} · ${if (BuildConfig.FCM_ENABLED) "FCM" else "No-FCM"} · Android Keystore 硬件加密",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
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
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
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
