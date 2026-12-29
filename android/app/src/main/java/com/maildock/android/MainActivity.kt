package com.maildock.android

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.maildock.android.core.mailDock
import com.maildock.android.push.DeviceEnvironmentDetector
import com.maildock.android.sync.MailSyncForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profile = DeviceEnvironmentDetector.detect(this)
        val repo = mailDock.repository
        val prefs = mailDock.preferences
        setContent {
            val accounts by repo.accounts.collectAsState()
            val busy by repo.isSyncing.collectAsState()
            val push by repo.pushStatus.collectAsState()
            val scope = rememberCoroutineScope()
            var status by remember { mutableStateOf("正在打开邮箱…") }
            var keepAlive by remember { mutableStateOf(prefs.keepAliveForegroundEnabled) }
            val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

            suspend fun refresh(sync: Boolean) {
                status = try {
                    if (sync) {
                        val results = repo.syncAllInbox().statuses
                        val failed = results.count { it.error != null }
                        when {
                            results.isEmpty() -> "同步测试完成，暂无启用的邮箱"
                            failed == 0 -> "同步完成"
                            else -> "$failed 个邮箱同步失败"
                        }
                    } else {
                        repo.refresh()
                        "本地数据库已就绪"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    "邮箱操作失败，请检查设备和网络"
                } catch (_: LinkageError) {
                    "缺少此设备架构的原生库，请重新构建安装包"
                }
            }

            LaunchedEffect(Unit) {
                if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                if (keepAlive) MailSyncForegroundService.start(this@MainActivity)
                refresh(false)
            }

            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF17665E))) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Text("MailDock", style = MaterialTheme.typography.headlineLarge)
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${accounts.size} 个邮箱", style = MaterialTheme.typography.headlineSmall)
                                Text(if (busy) "正在同步…" else status)
                                Button(onClick = { scope.launch { refresh(true) } }, enabled = !busy) {
                                    Text("同步测试")
                                }
                            }
                        }
                        Text("后台收信", style = MaterialTheme.typography.titleLarge)
                        Text(push, color = MaterialTheme.colorScheme.primary)
                        Text("${profile.oemBrand} · GMS ${if (profile.isGmsAvailable) "可用" else "不可用"}" +
                            " · FCM ${if (profile.isFcmCompiled) "已配置" else "未配置"}")
                        Text(profile.recommendationReason)
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("前台持续收信", Modifier.weight(1f))
                            Switch(checked = keepAlive, onCheckedChange = { enabled ->
                                prefs.keepAliveForegroundEnabled = enabled
                                keepAlive = if (enabled) MailSyncForegroundService.start(this@MainActivity)
                                    else {
                                        stopService(android.content.Intent(this@MainActivity, MailSyncForegroundService::class.java))
                                        false
                                    }
                                prefs.keepAliveForegroundEnabled = keepAlive
                                if (enabled && !keepAlive) status = "无法启动前台服务，仍会定时收信"
                            })
                        }
                    }
                }
            }
        }
    }
}
