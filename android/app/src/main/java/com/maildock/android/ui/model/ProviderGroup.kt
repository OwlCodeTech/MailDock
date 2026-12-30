package com.maildock.android.ui.model

import uniffi.maildock_uniffi.FfiAccountSummary
import uniffi.maildock_uniffi.FfiProviderKind

enum class ProviderGroupId(
    val label: String,
    val glyph: String,
    val providers: List<FfiProviderKind>,
    val defaultPreset: FfiProviderKind,
) {
    GMAIL("Gmail", "G", listOf(FfiProviderKind.GMAIL), FfiProviderKind.GMAIL),
    QQ("QQ 邮箱", "Q", listOf(FfiProviderKind.QQ), FfiProviderKind.QQ),
    NETEASE(
        "网易邮箱",
        "163",
        listOf(FfiProviderKind.NETEASE163, FfiProviderKind.NETEASE126),
        FfiProviderKind.NETEASE163,
    ),
    OUTLOOK("Outlook / Hotmail", "O", listOf(FfiProviderKind.OUTLOOK), FfiProviderKind.OUTLOOK),
    CUSTOM("自定义 IMAP", "IMAP", listOf(FfiProviderKind.CUSTOM), FfiProviderKind.CUSTOM);

    fun contains(provider: FfiProviderKind): Boolean = provider in providers

    companion object {
        fun fromProvider(provider: FfiProviderKind): ProviderGroupId =
            entries.first { it.contains(provider) }
    }
}

data class ProviderGroupSection(
    val groupId: ProviderGroupId,
    val accounts: List<FfiAccountSummary>,
    val unreadCount: Int,
    val hasError: Boolean,
)

fun groupAccountsByProvider(accounts: List<FfiAccountSummary>): List<ProviderGroupSection> {
    if (accounts.isEmpty()) return emptyList()
    return ProviderGroupId.entries.mapNotNull { groupId ->
        val matching = accounts.filter { groupId.contains(it.provider) }
        if (matching.isEmpty()) null
        else ProviderGroupSection(
            groupId = groupId,
            accounts = matching,
            unreadCount = matching.sumOf { it.unreadCount.toInt() },
            hasError = matching.any { !it.lastError.isNullOrBlank() },
        )
    }
}

sealed interface InboxScope {
    data object All : InboxScope
    data class ProviderGroup(val groupId: ProviderGroupId) : InboxScope
    data class SingleAccount(val accountId: String) : InboxScope

    fun toQueryParams(): Pair<String?, List<FfiProviderKind>?> = when (this) {
        All -> null to null
        is ProviderGroup -> null to groupId.providers
        is SingleAccount -> accountId to null
    }

    fun matchesAccount(account: FfiAccountSummary): Boolean = when (this) {
        All -> true
        is ProviderGroup -> groupId.contains(account.provider)
        is SingleAccount -> account.id == accountId
    }
}

data class ScopedSyncError(
    val accountId: String?,
    val accountLabel: String,
    val error: String,
)

fun collectScopedErrors(
    scope: InboxScope,
    accounts: List<FfiAccountSummary>,
    syncErrors: Map<String, String>,
): List<ScopedSyncError> {
    val result = mutableListOf<ScopedSyncError>()
    val seenAccountIds = mutableSetOf<String>()

    accounts.filter { scope.matchesAccount(it) }.forEach { account ->
        val message = syncErrors[account.id]?.takeIf { it.isNotBlank() }
            ?: account.lastError?.takeIf { it.isNotBlank() }
        if (message != null && seenAccountIds.add(account.id)) {
            result += ScopedSyncError(
                accountId = account.id,
                accountLabel = account.label.ifBlank { account.email },
                error = message,
            )
        }
    }

    if (result.isEmpty() && scope == InboxScope.All) {
        val globalErr = syncErrors["sync"]?.takeIf { it.isNotBlank() }
        if (globalErr != null) {
            result += ScopedSyncError(
                accountId = null,
                accountLabel = "邮箱同步",
                error = globalErr,
            )
        }
    }

    return result
}
