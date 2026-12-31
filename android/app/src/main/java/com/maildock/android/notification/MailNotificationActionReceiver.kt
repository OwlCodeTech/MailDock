package com.maildock.android.notification

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.maildock.android.core.mailDock
import com.maildock.android.ui.emptyUpdateSettingsInput
import com.maildock.android.ui.util.ensureSenderMutedLists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MailNotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_MARK_READ = "com.maildock.android.notification.ACTION_MARK_READ"
        const val ACTION_MUTE_SENDER = "com.maildock.android.notification.ACTION_MUTE_SENDER"
        const val EXTRA_MESSAGE_ID = OtpNotificationManager.EXTRA_MESSAGE_ID
        const val EXTRA_FROM_EMAIL = "fromEmail"
        const val EXTRA_NOTIFICATION_ID = OtpNotificationManager.EXTRA_NOTIFICATION_ID

        private const val MARK_READ_REQUEST_CODE_MASK = 0x10000001
        private const val MUTE_SENDER_REQUEST_CODE_MASK = 0x10000002

        fun markReadRequestCode(notificationId: Int): Int =
            notificationId xor MARK_READ_REQUEST_CODE_MASK

        fun muteSenderRequestCode(notificationId: Int): Int =
            notificationId xor MUTE_SENDER_REQUEST_CODE_MASK
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        val appContext = context.applicationContext

        when (action) {
            ACTION_MARK_READ -> {
                val messageId = intent.getStringExtra(EXTRA_MESSAGE_ID)?.takeIf { it.isNotBlank() } ?: return
                val pendingResult = goAsync()
                appContext.mailDock.scope.launch {
                    try {
                        runCatching {
                            appContext.mailDock.repository.markMessageRead(messageId, true)
                        }
                        cancelNotification(appContext, notificationId)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            ACTION_MUTE_SENDER -> {
                val fromEmail = intent.getStringExtra(EXTRA_FROM_EMAIL)?.takeIf { it.isNotBlank() } ?: return
                val pendingResult = goAsync()
                appContext.mailDock.scope.launch {
                    try {
                        val mutedEmail = runCatching {
                            val repository = appContext.mailDock.repository
                            val current = repository.getSettings()
                            val updated = ensureSenderMutedLists(
                                fromEmail = fromEmail,
                                vipSenders = current.vipSenders,
                                mutedSenders = current.mutedSenders,
                            ) ?: return@runCatching null
                            repository.updateSettings(
                                emptyUpdateSettingsInput().copy(
                                    vipSenders = updated.vipSenders,
                                    mutedSenders = updated.mutedSenders,
                                ),
                            )
                            updated.email
                        }.getOrNull()
                        cancelNotification(appContext, notificationId)
                        if (mutedEmail != null) {
                            withContext(Dispatchers.Main.immediate) {
                                Toast.makeText(
                                    appContext,
                                    "已静音 $mutedEmail 的通知（验证码仍放行）",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun cancelNotification(context: Context, notificationId: Int) {
        if (notificationId < 0) {
            context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
        }
    }
}
