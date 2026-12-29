package com.maildock.android.transfer

data class QrScanProgress(
    val transferId: String? = null,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val scannedIndices: Set<Int> = emptySet(),
    val isComplete: Boolean = false,
    val chunks: List<String> = emptyList(),
)

sealed interface QrAcceptResult {
    data class Accepted(val progress: QrScanProgress) : QrAcceptResult
    data class Duplicate(val progress: QrScanProgress) : QrAcceptResult
    data class ResetAndAccepted(val progress: QrScanProgress) : QrAcceptResult
    data class Invalid(val reason: String, val progress: QrScanProgress) : QrAcceptResult
}

/**
 * Pure-Kotlin state machine collecting MailDock multi-part QR chunks in any order.
 * Wire format: `MD1:<index>/<total>:<4-hex-id>:<base64url-payload>` (1-indexed).
 */
class QrChunkCollector {
    private var activeTransferId: String? = null
    private var activeTotal: Int = 0
    private val collected = sortedMapOf<Int, String>()

    val progress: QrScanProgress
        get() = snapshot()

    fun reset(): QrScanProgress {
        activeTransferId = null
        activeTotal = 0
        collected.clear()
        return snapshot()
    }

    fun accept(raw: String): QrAcceptResult {
        val parsed = parseChunk(raw) ?: return QrAcceptResult.Invalid(
            reason = "不是有效的 MailDock 同步二维码",
            progress = snapshot(),
        )

        val switchingTransfer = activeTransferId != null &&
            (activeTransferId != parsed.transferId || activeTotal != parsed.total)

        if (switchingTransfer) {
            activeTransferId = parsed.transferId
            activeTotal = parsed.total
            collected.clear()
            collected[parsed.index] = parsed.raw
            return QrAcceptResult.ResetAndAccepted(snapshot())
        }

        if (activeTransferId == null) {
            activeTransferId = parsed.transferId
            activeTotal = parsed.total
        }

        val existing = collected[parsed.index]
        if (existing != null) {
            return if (existing == parsed.raw) {
                QrAcceptResult.Duplicate(snapshot())
            } else {
                QrAcceptResult.Invalid(
                    reason = "第 ${parsed.index} 片二维码内容冲突",
                    progress = snapshot(),
                )
            }
        }

        collected[parsed.index] = parsed.raw
        return QrAcceptResult.Accepted(snapshot())
    }

    private fun snapshot(): QrScanProgress {
        val count = collected.size
        val complete = activeTotal > 0 && count == activeTotal
        return QrScanProgress(
            transferId = activeTransferId,
            scannedCount = count,
            totalCount = activeTotal,
            scannedIndices = collected.keys.toSet(),
            isComplete = complete,
            chunks = if (complete) collected.values.toList() else emptyList(),
        )
    }

    internal data class ParsedChunk(
        val index: Int,
        val total: Int,
        val transferId: String,
        val payload: String,
        val raw: String,
    )

    companion object {
        private const val PREFIX = "MD1"
        private const val MAX_TOTAL_CHUNKS = 99999

        internal fun parseChunk(raw: String): ParsedChunk? {
            val trimmed = raw.trim()
            val parts = trimmed.split(':')
            if (parts.size != 4 || parts[0] != PREFIX) return null

            val seq = parts[1].split('/')
            if (seq.size != 2) return null
            val index = seq[0].toIntOrNull() ?: return null
            val total = seq[1].toIntOrNull() ?: return null
            if (index < 1 || total < 1 || index > total || total > MAX_TOTAL_CHUNKS) return null

            val transferId = parts[2]
            if (transferId.length != 4 || !transferId.all { it.isAsciiHexDigit() }) return null

            val payload = parts[3]
            if (payload.isEmpty()) return null

            return ParsedChunk(
                index = index,
                total = total,
                transferId = transferId.lowercase(),
                payload = payload,
                raw = trimmed,
            )
        }

        private fun Char.isAsciiHexDigit(): Boolean =
            this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
    }
}
