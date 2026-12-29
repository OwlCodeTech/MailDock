package com.maildock.android.core

import org.junit.Assert.*
import org.junit.Test
import uniffi.maildock_uniffi.FfiException
import java.util.Base64
import javax.crypto.KeyGenerator

class VaultWireFormatTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun roundTripUsesFreshIvAndFullTag() {
        for (plain in listOf(byteArrayOf(), "验证码\u0000".encodeToByteArray(), ByteArray(256) { it.toByte() })) {
            val sealed = VaultWireFormat.seal(key, plain)
            assertTrue(sealed.startsWith("v2:ak:"))
            assertNotEquals(sealed, VaultWireFormat.seal(key, plain))
            assertEquals(12 + plain.size + 16, Base64.getDecoder().decode(sealed.substring(6)).size)
            assertArrayEquals(plain, VaultWireFormat.unseal(key, sealed))
        }
    }

    @Test fun rejectsMalformedInputAsVaultError() {
        val valid = VaultWireFormat.seal(key, byteArrayOf(1))
        for (bad in listOf(valid.replaceFirst("v2:", "v1:"), "v2:ak:%", "v2:ak:", "v2:ak:AA==")) {
            assertThrows(FfiException.Vault::class.java) { VaultWireFormat.unseal(key, bad) }
        }
    }

    @Test fun rejectsChangedIvCiphertextAndTag() {
        val bytes = Base64.getDecoder().decode(VaultWireFormat.seal(key, byteArrayOf(1)).substring(6))
        for (index in listOf(0, 12, bytes.lastIndex)) {
            val copy = bytes.copyOf()
            copy[index] = (copy[index].toInt() xor 1).toByte()
            assertThrows(FfiException.Vault::class.java) {
                VaultWireFormat.unseal(key, "v2:ak:" + Base64.getEncoder().encodeToString(copy))
            }
        }
    }
}
