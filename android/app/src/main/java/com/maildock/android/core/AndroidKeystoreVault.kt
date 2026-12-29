package com.maildock.android.core

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import uniffi.maildock_uniffi.FfiException
import uniffi.maildock_uniffi.ForeignSecretVault
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

class AndroidKeystoreVault : ForeignSecretVault {
    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "maildock_vault_master_v1"
    }

    private val key by lazy {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        store.getKey(ALIAS, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build())
                generateKey()
            }
    }

    val isHardwareBacked: Boolean
        get() = runCatching {
            val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER)
                .getKeySpec(key, KeyInfo::class.java) as KeyInfo
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 31) {
                info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE
            } else info.isInsideSecureHardware
        }.getOrDefault(false)

    override fun seal(plaintext: ByteArray) = vaultCall { VaultWireFormat.seal(key, plaintext) }
    override fun unseal(sealed: String) = vaultCall { VaultWireFormat.unseal(key, sealed) }
}

private inline fun <T> vaultCall(block: () -> T): T = try {
    block()
} catch (e: FfiException.Vault) {
    throw e
} catch (_: Exception) {
    throw FfiException.Vault("Vault operation failed")
}

internal object VaultWireFormat {
    private const val PREFIX = "v2:ak:"
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun seal(key: SecretKey, plaintext: ByteArray): String = vaultCall {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        require(cipher.iv.size == IV_BYTES)
        PREFIX + Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plaintext))
    }

    fun unseal(key: SecretKey, sealed: String): ByteArray = vaultCall {
        require(sealed.startsWith(PREFIX))
        val bytes = Base64.getDecoder().decode(sealed.substring(PREFIX.length))
        require(bytes.size >= IV_BYTES + TAG_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BYTES * 8, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }
}
