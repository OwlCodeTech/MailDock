package com.maildock.android.ui.util

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uniffi.maildock_uniffi.FfiAttachmentFileKind
import java.io.File
import java.util.Locale

private const val THUMBNAIL_CACHE_MAX_BYTES = 4 * 1024 * 1024 // 4 MB strict cap
private const val THUMBNAIL_CACHE_MAX_ENTRY_PX = 512

private val attachmentThumbnailCache = object : LruCache<String, Bitmap>(THUMBNAIL_CACHE_MAX_BYTES) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
}

fun attachmentsRootDir(context: Context): File =
    File(context.filesDir, "attachments").apply { mkdirs() }

fun isLocalAttachmentAvailable(localPath: String?): Boolean =
    !localPath.isNullOrBlank() && File(localPath).isFile

fun clearAttachmentBitmapCache() {
    attachmentThumbnailCache.evictAll()
}

fun calculateInSampleSize(rawWidth: Int, rawHeight: Int, reqMaxPx: Int): Int {
    if (rawWidth <= 0 || rawHeight <= 0 || reqMaxPx <= 0) return 1
    var inSampleSize = 1
    while ((rawWidth / inSampleSize) > reqMaxPx || (rawHeight / inSampleSize) > reqMaxPx) {
        inSampleSize *= 2
    }
    return inSampleSize
}

suspend fun loadDownsampledBitmap(filePath: String, maxPx: Int): Bitmap? = withContext(Dispatchers.IO) {
    val file = File(filePath)
    if (!file.isFile) return@withContext null

    val cacheable = maxPx <= THUMBNAIL_CACHE_MAX_ENTRY_PX
    val cacheKey = "$filePath|${file.lastModified()}|$maxPx"
    if (cacheable) {
        attachmentThumbnailCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }
    }

    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            inPreferredConfig = if (cacheable) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(filePath, decodeOpts) ?: return@runCatching null
        if (cacheable && decoded.byteCount <= THUMBNAIL_CACHE_MAX_BYTES / 2) {
            attachmentThumbnailCache.put(cacheKey, decoded)
        }
        decoded
    }.getOrNull()
}

private fun fileProviderUri(context: Context, localPath: String): Uri? {
    val file = File(localPath)
    if (!file.isFile) return null
    return runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull()
}

fun openLocalAttachment(context: Context, localPath: String, mimeType: String): Boolean {
    val uri = fileProviderUri(context, localPath) ?: return false
    val resolvedMime = mimeType.trim().ifBlank { "*/*" }
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, resolvedMime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        context.startActivity(viewIntent)
        true
    }.getOrElse {
        runCatching {
            val chooser = Intent.createChooser(viewIntent, "选择打开方式")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

fun shareLocalAttachment(
    context: Context,
    localPath: String,
    mimeType: String,
    filename: String,
): Boolean {
    val uri = fileProviderUri(context, localPath) ?: return false
    val resolvedMime = mimeType.trim().ifBlank { "*/*" }
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = resolvedMime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, filename)
        putExtra(Intent.EXTRA_TITLE, filename)
        clipData = ClipData.newRawUri(filename, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return runCatching {
        val chooser = Intent.createChooser(sendIntent, "分享 $filename")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}

suspend fun exportLocalAttachmentToUri(
    context: Context,
    localPath: String,
    targetUri: Uri,
): Boolean = withContext(Dispatchers.IO) {
    val source = File(localPath)
    if (!source.isFile) return@withContext false
    runCatching {
        context.contentResolver.openOutputStream(targetUri)?.use { output ->
            source.inputStream().use { input ->
                input.copyTo(output)
            }
            output.flush()
            true
        } ?: false
    }.getOrDefault(false)
}

fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.1f GB", bytes / gb)
    }
}

fun attachmentFileKindLabel(kind: FfiAttachmentFileKind): String = when (kind) {
    FfiAttachmentFileKind.IMAGE -> "图片"
    FfiAttachmentFileKind.VIDEO -> "视频"
    FfiAttachmentFileKind.DOCUMENT -> "文档"
    FfiAttachmentFileKind.AUDIO -> "音频"
    FfiAttachmentFileKind.ARCHIVE -> "压缩包"
    FfiAttachmentFileKind.OTHER -> "其他"
}
