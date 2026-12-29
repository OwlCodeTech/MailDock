package com.maildock.android.notification

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast

class CopyOtpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(OtpNotificationManager.EXTRA_OTP_CODE) ?: return
        val id = intent.getIntExtra(OtpNotificationManager.EXTRA_NOTIFICATION_ID, 0)
        val clip = ClipData.newPlainText("MailDock OTP", code)
        clip.description.extras = PersistableBundle().apply {
            val sensitive = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE
                else "android.content.extra.IS_SENSITIVE"
            putBoolean(sensitive, true)
        }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (id < 0) context.getSystemService(NotificationManager::class.java).cancel(id)
        Toast.makeText(context, "验证码已复制", Toast.LENGTH_SHORT).show()
    }
}
