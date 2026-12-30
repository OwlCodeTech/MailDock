package com.maildock.android.transfer

import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.security.SecureRandom
import java.util.Random

const val MAX_SEALED_JSON_BYTES = 2 * 1024 * 1024

internal const val TRANSFER_PASSPHRASE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

private val defaultSecureRandom = SecureRandom()

/**
 * Generates a 12-character transfer passphrase formatted as `XXXX-XXXX-XXXX`
 * from the unambiguous alphabet `ABCDEFGHJKLMNPQRSTUVWXYZ23456789` (matches Desktop TransferPanel).
 */
fun generateTransferPassphrase(random: Random = defaultSecureRandom): String {
    val sb = StringBuilder(14)
    for (i in 0 until 12) {
        if (i == 4 || i == 8) sb.append('-')
        sb.append(TRANSFER_PASSPHRASE_ALPHABET[random.nextInt(TRANSFER_PASSPHRASE_ALPHABET.length)])
    }
    return sb.toString()
}

/**
 * Validates pasted sealed `.mdock` JSON text before opening the passphrase dialog.
 * Trims surrounding whitespace, rejects blank/oversized payloads, and requires a single JSON object.
 */
fun validatePastedSealedJson(
    raw: String,
    maxBytes: Int = MAX_SEALED_JSON_BYTES,
): Result<String> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return Result.failure(IllegalArgumentException("请先粘贴加密 JSON 内容"))
    }
    val byteLength = trimmed.toByteArray(Charsets.UTF_8).size
    if (maxBytes <= 0 || byteLength > maxBytes) {
        val limitLabel = when {
            maxBytes >= 1024 * 1024 && maxBytes % (1024 * 1024) == 0 -> "${maxBytes / (1024 * 1024)}MB"
            maxBytes >= 1024 && maxBytes % 1024 == 0 -> "${maxBytes / 1024}KB"
            else -> "${maxBytes.coerceAtLeast(0)}B"
        }
        return Result.failure(IllegalArgumentException("加密 JSON 内容过大（超过 $limitLabel 限制）"))
    }
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
        return Result.failure(IllegalArgumentException("请输入有效的加密 JSON 对象（需以 { 开头并以 } 结尾）"))
    }
    return try {
        val tokener = JSONTokener(trimmed)
        val parsed = tokener.nextValue()
        if (parsed !is JSONObject) {
            Result.failure(IllegalArgumentException("加密内容必须是 JSON 对象"))
        } else if (tokener.nextClean() != '\u0000') {
            Result.failure(IllegalArgumentException("JSON 对象后存在多余内容，请检查粘贴是否完整"))
        } else {
            Result.success(trimmed)
        }
    } catch (_: JSONException) {
        Result.failure(IllegalArgumentException("JSON 格式无效，请检查是否完整复制了 .mdock 内容"))
    }
}

/**
 * Keeps export account selection synced as accounts load, are added/imported, or are deleted,
 * while respecting an explicit "deselect all" made by the user.
 */
fun reconcileSelectedAccountIds(
    currentAccountIds: Set<String>,
    previousKnownIds: Set<String>,
    previousSelectedIds: Set<String>,
): Set<String> {
    if (currentAccountIds.isEmpty()) return emptySet()
    val kept = previousSelectedIds.intersect(currentAccountIds)
    val newlyAdded = currentAccountIds - previousKnownIds
    return kept + newlyAdded
}
