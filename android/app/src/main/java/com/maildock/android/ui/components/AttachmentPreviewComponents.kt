package com.maildock.android.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.util.formatByteSize
import com.maildock.android.ui.util.isLocalAttachmentAvailable
import com.maildock.android.ui.util.loadDownsampledBitmap
import uniffi.maildock_uniffi.FfiAttachmentFileKind
import uniffi.maildock_uniffi.FfiAttachmentSummary

fun attachmentKindIcon(kind: FfiAttachmentFileKind): ImageVector = when (kind) {
    FfiAttachmentFileKind.IMAGE -> Icons.Outlined.Image
    FfiAttachmentFileKind.VIDEO -> Icons.Outlined.Movie
    FfiAttachmentFileKind.DOCUMENT -> Icons.Outlined.Description
    FfiAttachmentFileKind.AUDIO -> Icons.Outlined.AudioFile
    FfiAttachmentFileKind.ARCHIVE -> Icons.Outlined.FolderZip
    FfiAttachmentFileKind.OTHER -> Icons.Outlined.AttachFile
}

@Composable
fun attachmentKindColors(kind: FfiAttachmentFileKind): Pair<Color, Color> {
    val tokens = MailDockThemeTokens.colors
    return when (kind) {
        FfiAttachmentFileKind.IMAGE -> tokens.otpContainer to tokens.otpAccent
        FfiAttachmentFileKind.VIDEO -> tokens.billingContainer to tokens.billingContent
        FfiAttachmentFileKind.DOCUMENT -> tokens.linkContainer to tokens.linkContent
        FfiAttachmentFileKind.AUDIO -> tokens.orderContainer to tokens.orderContent
        FfiAttachmentFileKind.ARCHIVE -> tokens.securityContainer to tokens.securityContent
        FfiAttachmentFileKind.OTHER -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
}

@Composable
fun AttachmentThumbnailBox(
    attachment: FfiAttachmentSummary,
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val localPath = attachment.localPath
    val canDecodeThumb = attachment.fileKind == FfiAttachmentFileKind.IMAGE && isLocalAttachmentAvailable(localPath)
    var bitmap by remember(localPath, canDecodeThumb) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(localPath, canDecodeThumb) {
        bitmap = if (canDecodeThumb && localPath != null) {
            loadDownsampledBitmap(localPath, maxPx = 200)
        } else {
            null
        }
    }

    val (bg, fg) = attachmentKindColors(attachment.fileKind)
    Surface(
        modifier = modifier.size(size),
        shape = RoundedCornerShape(10.dp),
        color = bg,
    ) {
        val loaded = bitmap
        if (loaded != null && !loaded.isRecycled) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = attachment.filename,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = attachmentKindIcon(attachment.fileKind),
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(size * 0.46f),
                )
            }
        }
    }
}

@Composable
fun ImagePreviewDialog(
    attachment: FfiAttachmentSummary,
    onDismiss: () -> Unit,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onSaveAs: () -> Unit,
) {
    var bitmap by remember(attachment.localPath) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(attachment.localPath) { mutableStateOf(true) }

    LaunchedEffect(attachment.localPath) {
        loading = true
        val path = attachment.localPath
        bitmap = if (path != null) loadDownsampledBitmap(path, maxPx = 1600) else null
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xF209090B),
            contentColor = Color.White,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xB309090B))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = attachment.filename,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AccountBadgePill(
                                label = attachment.accountLabel,
                                colorHex = attachment.accountColor,
                            )
                            Text(
                                text = formatByteSize(attachment.sizeBytes.toLong()),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFD4D4D8),
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭预览",
                            tint = Color.White,
                        )
                    }
                }

                // Image canvas
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val loaded = bitmap
                    when {
                        loading -> CircularProgressIndicator(color = Color.White)
                        loaded != null && !loaded.isRecycled -> {
                            Image(
                                bitmap = loaded.asImageBitmap(),
                                contentDescription = attachment.filename,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        else -> {
                            Text(
                                text = "无法解码此图片，可尝试使用外部应用打开",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFFD4D4D8),
                            )
                        }
                    }
                }

                // Bottom action bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xCC09090B))
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LightboxActionButton(
                        icon = Icons.Outlined.OpenInNew,
                        label = "外部打开",
                        onClick = onOpenExternal,
                    )
                    LightboxActionButton(
                        icon = Icons.Outlined.Share,
                        label = "分享",
                        onClick = onShare,
                    )
                    LightboxActionButton(
                        icon = Icons.Outlined.SaveAlt,
                        label = "另存为",
                        onClick = onSaveAs,
                    )
                    LightboxActionButton(
                        icon = Icons.Outlined.Close,
                        label = "关闭",
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
}

@Composable
private fun LightboxActionButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = Color.White,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}
