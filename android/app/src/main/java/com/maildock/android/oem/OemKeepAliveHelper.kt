package com.maildock.android.oem

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.maildock.android.BuildConfig
import com.maildock.android.push.OemBrand

object OemKeepAliveHelper {
    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    private fun appSettings() = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${BuildConfig.APPLICATION_ID}"),
    )

    fun createBatteryOptimizationIntent(context: Context): Intent =
        resolve(context, listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appSettings()))

    internal fun components(oemBrand: OemBrand) = when (oemBrand) {
        OemBrand.XIAOMI -> listOf("com.miui.securitycenter/.permcenter.autostart.AutoStartManagementActivity")
        OemBrand.HONOR, OemBrand.HUAWEI -> listOf(
            "com.huawei.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
            "com.hihonor.systemmanager/.startupmgr.ui.StartupNormalAppListActivity",
        )
        OemBrand.OPPO -> listOf(
            "com.coloros.safecenter/.permission.startup.StartupAppListActivity",
            "com.oplus.battery/.permission.startup.StartupAppListActivity",
        )
        OemBrand.VIVO -> listOf("com.iqoo.secure/.ui.phoneoptimize.AddWhiteListActivity")
        else -> emptyList()
    }

    fun createOemAutostartIntents(oemBrand: OemBrand): List<Intent> =
        components(oemBrand).map { Intent().setComponent(ComponentName.unflattenFromString(it)) } + appSettings()

    internal fun <T> firstSupported(candidates: List<T>, supported: (T) -> Boolean) =
        candidates.firstOrNull(supported) ?: candidates.last()

    fun resolve(context: Context, candidates: List<Intent>): Intent = firstSupported(candidates) {
        val info = context.packageManager.resolveActivity(it, 0)?.activityInfo
        info != null && info.exported && info.enabled &&
            (info.permission == null || context.checkSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
    }

    fun getOemGuideSteps(oemBrand: OemBrand) = when (oemBrand) {
        OemBrand.XIAOMI -> listOf("手机管家 → 应用管理 → 自启动，允许 MailDock", "省电策略选择「无限制」")
        OemBrand.HUAWEI, OemBrand.HONOR -> listOf("应用启动管理 → MailDock，关闭自动管理", "允许自启动、关联启动和后台活动")
        OemBrand.OPPO -> listOf("手机管家 → 自启动管理，允许 MailDock", "应用耗电管理 → 允许后台运行")
        OemBrand.VIVO -> listOf("i 管家 → 权限管理 → 自启动，允许 MailDock", "电池 → 后台耗电管理，允许高耗电")
        OemBrand.PIXEL -> listOf("设置 → 应用 → MailDock → 应用耗电量", "允许后台使用，选择「不受限制」")
        OemBrand.OTHER -> listOf("在应用信息中允许后台活动", "如有自启动管理，请允许 MailDock")
    }
}
