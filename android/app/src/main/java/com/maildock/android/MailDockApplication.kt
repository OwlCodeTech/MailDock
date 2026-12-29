package com.maildock.android

import android.app.Application
import com.maildock.android.core.MailDockRuntime
import com.maildock.android.sync.MailSyncWorker
import kotlinx.coroutines.launch

class MailDockApplication : Application() {
    val runtime by lazy { MailDockRuntime(this) }

    override fun onCreate() {
        super.onCreate()
        runtime.notifications.createChannels()
        runtime.scope.launch {
            MailSyncWorker.schedulePeriodic(this@MailDockApplication)
            runtime.push.initialize()
        }
    }
}
