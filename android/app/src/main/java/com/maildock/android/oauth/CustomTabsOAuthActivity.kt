package com.maildock.android.oauth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsIntent
import com.maildock.android.core.MailDockRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import uniffi.maildock_uniffi.FfiOutlookOAuthRequest

object OAuthCallbackBus {
    private val events = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val callbacks = events.asSharedFlow()

    // Collect in the ViewModel throughout the browser hop. Rust validates state and PKCE.
    internal fun deliver(uri: Uri) {
        if (uri.isHierarchical && uri.buildUpon().clearQuery().fragment(null).build().toString() ==
            MailDockRepository.REDIRECT_URI && uri.fragment == null && !uri.getQueryParameter("state").isNullOrBlank()
        ) events.tryEmit(uri.toString())
    }
}

fun launchOutlookOAuth(context: Context, request: FfiOutlookOAuthRequest) {
    val url = Uri.parse(request.authorizeUrl)
    require(url.scheme == "https" && url.host == "login.microsoftonline.com")
    val tab = CustomTabsIntent.Builder().build()
    if (context !is Activity) tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    tab.launchUrl(context, url)
}

class CustomTabsOAuthActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == Intent.ACTION_VIEW) intent.data?.let(OAuthCallbackBus::deliver)
        finish()
    }
}
