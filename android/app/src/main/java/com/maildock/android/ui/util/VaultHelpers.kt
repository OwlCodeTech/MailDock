package com.maildock.android.ui.util

import uniffi.maildock_uniffi.FfiVaultEntryKind
import java.security.SecureRandom

private const val PASSWORD_UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val PASSWORD_LOWER = "abcdefghijklmnopqrstuvwxyz"
private const val PASSWORD_DIGITS = "0123456789"
private const val PASSWORD_SYMBOLS = "!@#$%^&*-_=+"
private const val PASSWORD_ALL = PASSWORD_UPPER + PASSWORD_LOWER + PASSWORD_DIGITS + PASSWORD_SYMBOLS

private val secureRandom = SecureRandom()

fun generateStrongPassword(length: Int = 16): String {
    val targetLength = length.coerceAtLeast(4)
    val chars = CharArray(targetLength)
    chars[0] = PASSWORD_UPPER[secureRandom.nextInt(PASSWORD_UPPER.length)]
    chars[1] = PASSWORD_LOWER[secureRandom.nextInt(PASSWORD_LOWER.length)]
    chars[2] = PASSWORD_DIGITS[secureRandom.nextInt(PASSWORD_DIGITS.length)]
    chars[3] = PASSWORD_SYMBOLS[secureRandom.nextInt(PASSWORD_SYMBOLS.length)]
    for (i in 4 until targetLength) {
        chars[i] = PASSWORD_ALL[secureRandom.nextInt(PASSWORD_ALL.length)]
    }
    // Fisher-Yates shuffle with SecureRandom
    for (i in targetLength - 1 downTo 1) {
        val j = secureRandom.nextInt(i + 1)
        val tmp = chars[i]
        chars[i] = chars[j]
        chars[j] = tmp
    }
    return String(chars)
}

fun vaultEntryKindLabel(kind: FfiVaultEntryKind): String = when (kind) {
    FfiVaultEntryKind.CREDENTIAL -> "注册服务"
    FfiVaultEntryKind.NOTE -> "备忘笔记"
}
