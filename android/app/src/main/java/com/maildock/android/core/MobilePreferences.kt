package com.maildock.android.core

import android.content.Context
import androidx.core.content.edit
import uniffi.maildock_uniffi.ForeignSecretVault

enum class PushChannelChoice { AUTO, FCM, UNIFIED_PUSH, NTFY_WS, LOCAL_ONLY }

class MobilePreferences(context: Context, private val vault: ForeignSecretVault) {
    private val prefs = context.getSharedPreferences("maildock_mobile", Context.MODE_PRIVATE)

    var keepAliveForegroundEnabled: Boolean
        get() = prefs.getBoolean("keepAlive", false)
        set(value) = prefs.edit { putBoolean("keepAlive", value) }

    var activePushChannel: PushChannelChoice
        get() = PushChannelChoice.entries.find { it.name == prefs.getString("pushChannel", null) }
            ?: PushChannelChoice.AUTO
        set(value) = prefs.edit { putString("pushChannel", value.name) }

    var ntfyWsUrl: String
        get() = prefs.getString("wsUrl", null).orEmpty()
        set(value) = prefs.edit { putString("wsUrl", value.trim()) }

    var ntfyWsToken: String
        get() = prefs.getString("wsToken", null)?.let { vault.unseal(it).decodeToString() }.orEmpty()
        set(value) = prefs.edit {
            putString("wsToken", value.takeIf(String::isNotEmpty)?.let { vault.seal(it.encodeToByteArray()) })
        }

    var unifiedPushEndpoint: String?
        get() = prefs.getString("upEndpoint", null)
        set(value) = prefs.edit { putString("upEndpoint", value) }

    internal var distributor: String?
        get() = prefs.getString("upDistributor", null)
        set(value) = prefs.edit { putString("upDistributor", value) }

    internal var registrationToken: String?
        get() = prefs.getString("upToken", null)
        set(value) = prefs.edit { putString("upToken", value) }

    var fcmDeviceToken: String?
        get() = prefs.getString("fcmToken", null)
        set(value) = prefs.edit { putString("fcmToken", value) }

    var backgroundHtmlDefault: Boolean
        get() = prefs.getBoolean("htmlDefault", false)
        set(value) = prefs.edit { putBoolean("htmlDefault", value) }

    var moreFoldersExpanded: Boolean
        get() = prefs.getBoolean("moreFoldersExpanded", false)
        set(value) = prefs.edit { putBoolean("moreFoldersExpanded", value) }

    var collapsedProviderGroups: Set<String>
        get() = prefs.getStringSet("collapsedProviderGroups", emptySet())?.toSet().orEmpty()
        set(value) = prefs.edit { putStringSet("collapsedProviderGroups", value.toSet()) }

    var railCollapsed: Boolean
        get() = prefs.getBoolean("railCollapsed", false)
        set(value) = prefs.edit { putBoolean("railCollapsed", value) }
}
