package com.maildock.android.ui

import com.maildock.android.ui.util.attachmentFileKindLabel
import com.maildock.android.ui.util.calculateInSampleSize
import com.maildock.android.ui.util.formatByteSize
import com.maildock.android.ui.util.generateStrongPassword
import com.maildock.android.ui.util.vaultEntryKindLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.maildock_uniffi.FfiAttachmentFileKind
import uniffi.maildock_uniffi.FfiVaultEntryKind

class VaultAndFilesHelpersTest {

    @Test
    fun generateStrongPasswordMeetsComplexityAndRandomness() {
        val allowedSymbols = setOf('!', '@', '#', '$', '%', '^', '&', '*', '-', '_', '=', '+')
        val samples = (1..20).map { generateStrongPassword(16) }

        samples.forEach { pw ->
            assertEquals(16, pw.length)
            assertTrue("Missing uppercase in $pw", pw.any { it in 'A'..'Z' })
            assertTrue("Missing lowercase in $pw", pw.any { it in 'a'..'z' })
            assertTrue("Missing digit in $pw", pw.any { it in '0'..'9' })
            assertTrue("Missing safe symbol in $pw", pw.any { it in allowedSymbols })
        }

        // All 20 samples should be distinct with overwhelming probability
        assertEquals(20, samples.toSet().size)

        // Custom lengths and minimum floor of 4
        assertEquals(24, generateStrongPassword(24).length)
        assertEquals(4, generateStrongPassword(2).length)
    }

    @Test
    fun formatByteSizeCoversAllBoundaries() {
        assertEquals("0 B", formatByteSize(-10L))
        assertEquals("0 B", formatByteSize(0L))
        assertEquals("512 B", formatByteSize(512L))
        assertEquals("1023 B", formatByteSize(1023L))
        assertEquals("1.0 KB", formatByteSize(1024L))
        assertEquals("1.5 KB", formatByteSize(1536L))
        assertEquals("1.0 MB", formatByteSize(1024L * 1024L))
        assertEquals("12.4 MB", formatByteSize((12.4 * 1024 * 1024).toLong()))
        assertEquals("1.2 GB", formatByteSize((1.2 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun calculateInSampleSizeDownsamplesByPowersOfTwoWithoutUpscaling() {
        // Invalid inputs fall back to 1
        assertEquals(1, calculateInSampleSize(0, 100, 200))
        assertEquals(1, calculateInSampleSize(100, -5, 200))
        assertEquals(1, calculateInSampleSize(100, 100, 0))

        // Small images are never upscaled
        assertEquals(1, calculateInSampleSize(120, 80, 200))
        assertEquals(1, calculateInSampleSize(200, 200, 200))

        // Large 4000x3000 photo downsampled for 200px thumbnail -> 32 (125x93 <= 200)
        val thumbSample = calculateInSampleSize(4000, 3000, 200)
        assertEquals(32, thumbSample)
        assertTrue(thumbSample > 0 && (thumbSample and (thumbSample - 1)) == 0)
        assertTrue(4000 / thumbSample <= 200 && 3000 / thumbSample <= 200)

        // Large 4000x3000 photo downsampled for 1600px lightbox -> 4 (1000x750 <= 1600)
        val lightboxSample = calculateInSampleSize(4000, 3000, 1600)
        assertEquals(4, lightboxSample)
        assertTrue(lightboxSample > 0 && (lightboxSample and (lightboxSample - 1)) == 0)
        assertTrue(4000 / lightboxSample <= 1600 && 3000 / lightboxSample <= 1600)
    }

    @Test
    fun attachmentFileKindAndVaultEntryKindLabelsMatchChineseUi() {
        assertEquals("图片", attachmentFileKindLabel(FfiAttachmentFileKind.IMAGE))
        assertEquals("视频", attachmentFileKindLabel(FfiAttachmentFileKind.VIDEO))
        assertEquals("文档", attachmentFileKindLabel(FfiAttachmentFileKind.DOCUMENT))
        assertEquals("音频", attachmentFileKindLabel(FfiAttachmentFileKind.AUDIO))
        assertEquals("压缩包", attachmentFileKindLabel(FfiAttachmentFileKind.ARCHIVE))
        assertEquals("其他", attachmentFileKindLabel(FfiAttachmentFileKind.OTHER))

        assertEquals("注册服务", vaultEntryKindLabel(FfiVaultEntryKind.CREDENTIAL))
        assertEquals("备忘笔记", vaultEntryKindLabel(FfiVaultEntryKind.NOTE))
    }
}
