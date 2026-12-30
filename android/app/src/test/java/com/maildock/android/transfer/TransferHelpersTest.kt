package com.maildock.android.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class TransferHelpersTest {

    private val passphraseRegex = Regex("^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$")
    private val ambiguousChars = setOf('0', 'O', '1', 'I')

    @Test
    fun generateTransferPassphraseMatchesFormatAlphabetAndRandomness() {
        val samples = (1..30).map { generateTransferPassphrase() }

        for (passphrase in samples) {
            assertEquals("Expected length 14 for '$passphrase'", 14, passphrase.length)
            assertTrue("Format mismatch for '$passphrase'", passphraseRegex.matches(passphrase))
            assertFalse(
                "Ambiguous character found in '$passphrase'",
                passphrase.any { it in ambiguousChars },
            )
        }

        // Across 30 draws from 32^12 space, collisions are astronomically unlikely
        assertEquals(30, samples.toSet().size)
    }

    @Test
    fun generateTransferPassphraseUsesInjectedRandomDeterministically() {
        val first = generateTransferPassphrase(Random(123456L))
        val second = generateTransferPassphrase(Random(123456L))
        assertEquals(first, second)
        assertTrue(passphraseRegex.matches(first))
    }

    @Test
    fun validatePastedSealedJsonRejectsBlankNonJsonArrayMalformedAndOversized() {
        assertTrue(validatePastedSealedJson("").isFailure)
        assertTrue(validatePastedSealedJson("   \n\t  ").isFailure)
        assertTrue(validatePastedSealedJson("not json at all").isFailure)
        assertTrue(validatePastedSealedJson("[1, 2, 3]").isFailure)
        assertTrue(validatePastedSealedJson("\"just a string\"").isFailure)
        assertTrue(validatePastedSealedJson("12345").isFailure)
        assertTrue(validatePastedSealedJson("{\"v\":1").isFailure)
        assertTrue(validatePastedSealedJson("{\"v\":1} trailing").isFailure)
        assertTrue(validatePastedSealedJson("{\"v\":1}{\"v\":2}").isFailure)

        val oversizedPayload = "{\"data\":\"${"a".repeat(256)}\"}"
        assertTrue(validatePastedSealedJson(oversizedPayload, maxBytes = 64).isFailure)

        // Multi-byte UTF-8 boundary check (each CJK char is 3 UTF-8 bytes)
        val utf8Payload = "{\"k\":\"一二三四五\"}" // 8 ASCII + 15 UTF-8 = 23 bytes
        assertTrue(validatePastedSealedJson(utf8Payload, maxBytes = 22).isFailure)
        assertTrue(validatePastedSealedJson(utf8Payload, maxBytes = 23).isSuccess)
    }

    @Test
    fun validatePastedSealedJsonAcceptsAndTrimsValidJsonObject() {
        val raw = "  \n  {\"v\":1,\"kdf\":\"argon2id\",\"ciphertext\":\"abc\"}  \r\n "
        val result = validatePastedSealedJson(raw)
        assertTrue("Expected success, got ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(
            "{\"v\":1,\"kdf\":\"argon2id\",\"ciphertext\":\"abc\"}",
            result.getOrThrow(),
        )
    }

    @Test
    fun reconcileSelectedAccountIdsHandlesInitialLoadDeselectAllAddAndDelete() {
        // Initial async load selects all accounts
        val afterLoad = reconcileSelectedAccountIds(
            currentAccountIds = setOf("a1", "a2"),
            previousKnownIds = emptySet(),
            previousSelectedIds = emptySet(),
        )
        assertEquals(setOf("a1", "a2"), afterLoad)

        // User explicitly clicks "deselect all" and same accounts re-emit after sync
        val afterSyncWhileDeselected = reconcileSelectedAccountIds(
            currentAccountIds = setOf("a1", "a2"),
            previousKnownIds = setOf("a1", "a2"),
            previousSelectedIds = emptySet(),
        )
        assertEquals(emptySet<String>(), afterSyncWhileDeselected)

        // Deleting an account drops it; adding/importing a new account selects it
        val afterChurn = reconcileSelectedAccountIds(
            currentAccountIds = setOf("a2", "a3"),
            previousKnownIds = setOf("a1", "a2"),
            previousSelectedIds = setOf("a1"),
        )
        assertEquals(setOf("a3"), afterChurn)
    }
}
