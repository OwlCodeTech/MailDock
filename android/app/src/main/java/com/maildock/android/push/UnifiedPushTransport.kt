package com.maildock.android.push

import android.app.BroadcastOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.maildock.android.core.MobilePreferences
import java.security.SecureRandom
import java.util.Base64

private const val DISTRIBUTOR = "org.unifiedpush.android.distributor."

internal fun Context.sendToDistributor(pkg: String, action: String, token: String, id: String? = null) {
    val intent = Intent(DISTRIBUTOR + action).setPackage(pkg)
        .putExtra("token", token)
        .putExtra("application", packageName) // Older distributors
        .putExtra("pi", PendingIntent.getBroadcast(this, 0,
            Intent().setPackage("org.unifiedpush.dummy_app"), PendingIntent.FLAG_IMMUTABLE))
    if (id != null) intent.putExtra("id", id)
    if (Build.VERSION.SDK_INT >= 34) {
        val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true)
        sendBroadcast(intent, null, options.toBundle())
    } else sendBroadcast(intent)
}

class UnifiedPushTransport(private val prefs: MobilePreferences) : PushTransport {
    override val id = "unified_push"
    override val displayName = "UnifiedPush"

    private fun distributor(context: Context): String? {
        val packages = context.packageManager.queryBroadcastReceivers(Intent(DISTRIBUTOR + "REGISTER"), 0)
            .filter { it.activityInfo.exported }.map { it.activityInfo.packageName }.distinct()
        // Never switch an existing token to a different app. Avoid arbitrary choices if several are installed.
        return prefs.distributor?.takeIf { it in packages } ?: packages.singleOrNull()
    }

    override fun isAvailable(context: Context) = distributor(context) != null

    override suspend fun start(context: Context) {
        val pkg = requireNotNull(distributor(context))
        if (prefs.distributor != pkg) stop(context)
        val token = prefs.registrationToken ?: Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
        prefs.distributor = pkg
        prefs.registrationToken = token
        context.sendToDistributor(pkg, "REGISTER", token)
    }

    override suspend fun stop(context: Context) {
        val token = prefs.registrationToken
        val pkg = prefs.distributor
        prefs.registrationToken = null
        prefs.unifiedPushEndpoint = null
        prefs.distributor = null
        if (pkg != null && token != null) context.sendToDistributor(pkg, "UNREGISTER", token)
    }

    override fun statusSummary() = if (prefs.unifiedPushEndpoint != null) "UnifiedPush 已注册" else "UnifiedPush 注册中"
}
