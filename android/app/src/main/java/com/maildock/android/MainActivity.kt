package com.maildock.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.maildock.android.core.mailDock
import com.maildock.android.notification.OtpNotificationManager
import com.maildock.android.sync.MailSyncForegroundService
import com.maildock.android.ui.MailDockApp
import com.maildock.android.ui.MailDockViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: MailDockViewModel by viewModels()
    private val pendingDeepLinkMessageId = MutableStateFlow<String?>(null)
    private var notificationPrompted = false

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        extractDeepLink(intent)

        if (!notificationPrompted && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPrompted = true
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val runtime = mailDock
        if (runtime.preferences.keepAliveForegroundEnabled) {
            MailSyncForegroundService.start(this)
        }
        lifecycleScope.launch {
            runtime.push.initialize()
            viewModel.refreshMobilePrefs()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.runForegroundAutoSyncLoop()
            }
        }

        setContent {
            MailDockApp(
                viewModel = viewModel,
                deepLinkMessageId = pendingDeepLinkMessageId,
                onConsumeDeepLink = { pendingDeepLinkMessageId.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractDeepLink(intent)
    }

    private fun extractDeepLink(intent: Intent?) {
        val messageId = intent?.getStringExtra(OtpNotificationManager.EXTRA_MESSAGE_ID)
            ?.takeIf { it.isNotBlank() }
        if (messageId != null) {
            pendingDeepLinkMessageId.value = messageId
            intent.removeExtra(OtpNotificationManager.EXTRA_MESSAGE_ID)
        }
    }
}
