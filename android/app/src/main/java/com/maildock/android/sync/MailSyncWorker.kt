package com.maildock.android.sync

import android.content.Context
import androidx.work.*
import com.maildock.android.core.mailDock
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

class MailSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val batch = applicationContext.mailDock.repository.syncAllInbox()
        if (batch.statuses.isNotEmpty() && batch.statuses.all { it.error != null } && runAttemptCount < 3)
            Result.retry() else Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    // Expedited requests on Android 8–11 require WorkManager's foreground notification.
    override suspend fun getForegroundInfo() = ForegroundInfo(
        102, applicationContext.mailDock.notifications.buildKeepAliveNotification("正在同步邮件"),
    )

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<MailSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(online).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "maildock_periodic", ExistingPeriodicWorkPolicy.UPDATE, request,
            )
        }

        fun enqueueOneShot(context: Context, reason: String) {
            val request = OneTimeWorkRequestBuilder<MailSyncWorker>()
                .addTag(reason)
                .setConstraints(online)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("maildock_wake", ExistingWorkPolicy.KEEP, request)
        }
    }
}
