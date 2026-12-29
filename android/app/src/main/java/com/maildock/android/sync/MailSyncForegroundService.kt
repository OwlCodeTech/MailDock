package com.maildock.android.sync

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.maildock.android.core.mailDock
import com.maildock.android.notification.OtpNotificationManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class MailSyncForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refresh = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        ServiceCompat.startForeground(
            this,
            OtpNotificationManager.SERVICE_ID,
            mailDock.notifications.buildKeepAliveNotification("正在连接"),
            fgsType,
        )
    }

    private fun showStatus(text: String) {
        mailDock.notifications.updateKeepAliveNotification(text)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !mailDock.preferences.keepAliveForegroundEnabled) {
            mailDock.preferences.keepAliveForegroundEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop?.isActive != true) {
            loop = scope.launch { poll() }
        } else if (intent?.action == ACTION_SYNC_NOW) {
            refresh.trySend(Unit)
        }
        return START_STICKY
    }

    private suspend fun poll() {
        val network = getSystemService(ConnectivityManager::class.java)
        val repository = mailDock.repository
        val clock = DateTimeFormatter.ofPattern("HH:mm")
        while (currentCoroutineContext().isActive) {
            val status = try {
                val capabilities = network.getNetworkCapabilities(network.activeNetwork)
                if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true) {
                    val batch = repository.syncAllInbox()
                    val failed = batch.statuses.count { it.error != null }
                    "上次同步 ${LocalTime.now().format(clock)} · ${repository.accounts.value.size} 个邮箱" +
                        if (failed > 0) " · $failed 个失败" else ""
                } else "等待网络连接"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "同步失败，稍后重试"
            }
            currentCoroutineContext().ensureActive()
            showStatus(status)
            val delayMs = try {
                repository.nextJitteredPollDelayMs()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                60_000L
            }
            withTimeoutOrNull(delayMs) { refresh.receive() }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_SYNC_NOW = "com.maildock.android.SYNC_NOW"
        const val ACTION_STOP = "com.maildock.android.STOP"

        fun start(context: Context, action: String? = null): Boolean = try {
            ContextCompat.startForegroundService(context,
                Intent(context, MailSyncForegroundService::class.java).setAction(action))
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}

class SyncNowReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!context.mailDock.preferences.keepAliveForegroundEnabled ||
            !MailSyncForegroundService.start(context, MailSyncForegroundService.ACTION_SYNC_NOW)
        ) MailSyncWorker.enqueueOneShot(context, "manual_refresh")
    }
}
