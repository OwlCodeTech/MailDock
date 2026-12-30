package com.maildock.android.notification

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.maildock.android.MainActivity
import com.maildock.android.R
import com.maildock.android.sync.SyncNowReceiver
import uniffi.maildock_uniffi.FfiNewOtpEvent
import uniffi.maildock_uniffi.FfiPushOtpPayload

data class OtpAlert(
    val accountId: String,
    val accountLabel: String,
    val fromName: String,
    val subject: String,
    val otpCode: String,
    val dedupKey: String,
    val localMessageId: String? = null,
    val autoCopied: Boolean = false,
) {
    // Reserve positive IDs for the ongoing service.
    val notificationId get() = ("$accountId\u0000$dedupKey".hashCode() or Int.MIN_VALUE)

    companion object {
        private fun key(mid: String?, validity: UInt, uid: UInt) =
            mid?.trim()?.takeIf(String::isNotEmpty)?.let { "mid:$it" } ?: "uid:$validity:$uid"

        fun from(event: FfiNewOtpEvent) = with(event) {
            OtpAlert(
                accountId = accountId,
                accountLabel = accountLabel,
                fromName = fromName,
                subject = subject,
                otpCode = otpCode,
                dedupKey = key(messageId, uidValidity, uid),
                localMessageId = localMessageId,
                autoCopied = autoCopied,
            )
        }

        fun from(event: FfiPushOtpPayload) = with(event) {
            OtpAlert(
                accountId = accountId,
                accountLabel = accountLabel,
                fromName = fromName,
                subject = subject,
                otpCode = otpCode,
                dedupKey = key(messageId, uidValidity, uid),
                autoCopied = false,
            )
        }
    }
}

fun formatOtpDisplay(code: String) = when (code.length) {
    6, 8 -> code.chunked(code.length / 2).joinToString(" ")
    else -> code
}

fun formatOtpNotificationTitle(otp: OtpAlert): String = if (otp.autoCopied) {
    "验证码 ${formatOtpDisplay(otp.otpCode)}（已自动复制） · ${otp.accountLabel}"
} else {
    "验证码 ${formatOtpDisplay(otp.otpCode)} · ${otp.accountLabel}"
}

class OtpNotificationManager(private val context: Context) {
    companion object {
        const val EXTRA_OTP_CODE = "otpCode"
        const val EXTRA_NOTIFICATION_ID = "notificationId"
        const val EXTRA_MESSAGE_ID = "messageId"
        const val SERVICE_ID = 101
        private const val OTP = "maildock_otp"
        private const val SERVICE = "maildock_sync_service"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    }

    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        manager.createNotificationChannels(listOf(
            NotificationChannel(OTP, "验证码提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
            NotificationChannel("maildock_mail", "新邮件提醒", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(SERVICE, "后台收信保活", NotificationManager.IMPORTANCE_MIN).apply {
                enableVibration(false)
                setSound(null, null)
                setShowBadge(false)
            },
        ))
    }

    private fun open(id: Int, messageId: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )
        if (messageId != null) intent.putExtra(EXTRA_MESSAGE_ID, messageId)
        return PendingIntent.getActivity(context, id, intent, FLAGS)
    }

    fun showOtpNotification(otp: OtpAlert) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val id = otp.notificationId
        val copy = Intent(context, CopyOtpReceiver::class.java)
            .putExtra(EXTRA_OTP_CODE, otp.otpCode)
            .putExtra(EXTRA_NOTIFICATION_ID, id)
        val notification = NotificationCompat.Builder(context, OTP)
            .setSmallIcon(R.drawable.ic_maildock)
            .setContentTitle(formatOtpNotificationTitle(otp))
            .setContentText("${otp.fromName} — ${otp.subject}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setAutoCancel(true)
            .setContentIntent(open(id, otp.localMessageId))
            .addAction(0, "复制验证码", PendingIntent.getBroadcast(context, id, copy, FLAGS))
            .build()
        manager.notify(id, notification)
    }

    fun buildKeepAliveNotification(statusText: String): Notification {
        val refresh = PendingIntent.getBroadcast(context, SERVICE_ID, Intent(context, SyncNowReceiver::class.java), FLAGS)
        return NotificationCompat.Builder(context, SERVICE)
            .setSmallIcon(R.drawable.ic_maildock)
            .setContentTitle("MailDock · 后台收信")
            .setContentText(statusText)
            .setContentIntent(open(SERVICE_ID))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, "立即刷新", refresh)
            .addAction(0, "打开", open(SERVICE_ID))
            .build()
    }

    fun updateKeepAliveNotification(statusText: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        manager.notify(SERVICE_ID, buildKeepAliveNotification(statusText))
    }
}
