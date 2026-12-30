package com.maildock.android.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.theme.OtpChipTextStyle
import com.maildock.android.ui.theme.OtpHeroTextStyle
import com.maildock.android.ui.util.categoryLabel
import com.maildock.android.ui.util.formatOtpCode
import com.maildock.android.ui.util.formatRelativeTimeZh
import com.maildock.android.ui.util.isOtpFresh
import com.maildock.android.ui.util.parseComposeColor
import kotlinx.coroutines.delay
import uniffi.maildock_uniffi.FfiMailCategory

@Composable
fun AccountBadgePill(
    label: String,
    colorHex: String,
    modifier: Modifier = Modifier,
) {
    val dotColor = parseComposeColor(colorHex, MaterialTheme.colorScheme.primary)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun CategoryPill(
    category: FfiMailCategory,
    modifier: Modifier = Modifier,
) {
    if (category == FfiMailCategory.GENERAL || category == FfiMailCategory.OTP) return
    val tokens = MailDockThemeTokens.colors
    val (bg, fg) = when (category) {
        FfiMailCategory.SECURITY -> tokens.securityContainer to tokens.securityContent
        FfiMailCategory.BILLING -> tokens.billingContainer to tokens.billingContent
        FfiMailCategory.ORDER -> tokens.orderContainer to tokens.orderContent
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Text(
            text = categoryLabel(category),
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
fun ActionLinkPill(modifier: Modifier = Modifier) {
    val tokens = MailDockThemeTokens.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = tokens.linkContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Link,
                contentDescription = null,
                tint = tokens.linkContent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "验证链接",
                style = MaterialTheme.typography.labelMedium,
                color = tokens.linkContent,
            )
        }
    }
}

@Composable
fun InlineOtpChip(
    otpCode: String,
    dateTs: Long,
    nowSec: Long,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    val fresh = isOtpFresh(dateTs, nowSec = nowSec)
    var copied by remember(otpCode) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    val pulseAlpha = if (fresh) {
        val transition = rememberInfiniteTransition(label = "inline_otp_pulse")
        transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "inline_otp_pulse_alpha",
        ).value
    } else 1f

    val containerColor = if (fresh) tokens.otpContainer else tokens.otpMutedContainer
    val contentColor = if (fresh) tokens.otpOnContainer else tokens.otpMutedContent
    val borderColor = if (fresh) tokens.otpAccent.copy(alpha = 0.35f) else tokens.subtleBorder

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable {
                onCopy()
                copied = true
            }
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (fresh) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(tokens.otpAccent),
            )
            Text(
                text = "新",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = tokens.otpAccent,
            )
        }
        Text(
            text = formatOtpCode(otpCode),
            style = OtpChipTextStyle,
            color = contentColor,
        )
        Surface(
            shape = RoundedCornerShape(5.dp),
            color = if (fresh) tokens.otpAccent else MaterialTheme.colorScheme.outlineVariant,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "复制验证码",
                    tint = if (fresh) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (fresh) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun PinnedOtpHeroCard(
    otpCode: String,
    dateTs: Long,
    nowSec: Long,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val tokens = MailDockThemeTokens.colors
    val fresh = isOtpFresh(dateTs, nowSec = nowSec)
    var copied by remember(otpCode) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val pulseAlpha = if (fresh) {
        val transition = rememberInfiniteTransition(label = "otp_pulse")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "otp_pulse_alpha",
        ).value
    } else 1f

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (fresh) tokens.otpContainer else tokens.otpMutedContainer,
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (fresh) tokens.otpAccent.copy(alpha = 0.4f) else tokens.subtleBorder,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(if (fresh) tokens.otpAccent else tokens.otpMutedContent),
                    )
                    Text(
                        text = if (fresh) {
                            "有效验证码 · ${formatRelativeTimeZh(dateTs, nowMs = nowSec * 1000L)}"
                        } else {
                            "历史验证码（可能已过期） · ${formatRelativeTimeZh(dateTs, nowMs = nowSec * 1000L)}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (fresh) tokens.otpOnContainer else tokens.otpMutedContent,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = formatOtpCode(otpCode),
                    style = OtpHeroTextStyle,
                    color = if (fresh) tokens.otpOnContainer else tokens.otpMutedContent,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = {
                    onCopy()
                    copied = true
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                    contentDescription = "复制验证码",
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (copied) "已复制" else "复制",
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun ZeroAccountOnboardingCard(
    onScanQr: () -> Unit,
    onAddManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(20.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = tokens.cardSurface),
        border = BorderStroke(1.dp, tokens.subtleBorder),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = tokens.otpContainer,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.QrCodeScanner,
                        contentDescription = null,
                        tint = tokens.otpAccent,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Text(
                text = "欢迎使用 MailDock",
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = "极速聚合多邮箱与验证码。可直接扫码从电脑端 MailDock 一键加密导入全部账号、代理与推送配对，或手动添加邮箱。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onScanQr,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("扫码从电脑导入")
            }
            OutlinedButton(
                onClick = onAddManual,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("手动添加邮箱")
            }
        }
    }
}
