package com.maildock.android.push

import android.content.Context
import android.os.Build
import com.maildock.android.BuildConfig
import com.maildock.android.core.PushChannelChoice

enum class OemBrand { PIXEL, XIAOMI, HUAWEI, HONOR, OPPO, VIVO, OTHER }

data class DevicePushProfile(
    val isGmsAvailable: Boolean,
    val isFcmCompiled: Boolean,
    val oemBrand: OemBrand,
    val isChineseRom: Boolean,
    val recommendedChannel: PushChannelChoice,
    val recommendationReason: String,
)

object DeviceEnvironmentDetector {
    fun detect(context: Context) = profile(
        Build.MANUFACTURER, Build.BRAND, hasGms(context), BuildConfig.FCM_ENABLED,
    )

    private fun hasGms(context: Context): Boolean {
        return try {
            val api = Class.forName("com.google.android.gms.common.GoogleApiAvailability")
            val instance = api.getMethod("getInstance").invoke(null)
            api.getMethod("isGooglePlayServicesAvailable", Context::class.java).invoke(instance, context) == 0
        } catch (_: ClassNotFoundException) {
            // The no-Firebase build has no Play services SDK. Check for the enabled package.
            runCatching { context.packageManager.getApplicationInfo("com.google.android.gms", 0).enabled }
                .getOrDefault(false)
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
    }

    fun brand(manufacturer: String, brand: String): OemBrand {
        for (name in listOf(brand, manufacturer)) {
            when (name.trim().lowercase()) {
                "google", "pixel" -> return OemBrand.PIXEL
                "xiaomi", "redmi", "poco" -> return OemBrand.XIAOMI
                "huawei" -> return OemBrand.HUAWEI
                "honor" -> return OemBrand.HONOR
                "oppo", "oneplus", "realme" -> return OemBrand.OPPO
                "vivo", "iqoo" -> return OemBrand.VIVO
            }
        }
        return OemBrand.OTHER
    }

    fun profile(manufacturer: String, brand: String, gms: Boolean, fcm: Boolean): DevicePushProfile {
        val oem = brand(manufacturer, brand)
        val chinese = oem != OemBrand.PIXEL && oem != OemBrand.OTHER
        val (channel, reason) = when {
            gms && fcm -> PushChannelChoice.FCM to "Google Play 服务可用，建议使用 FCM"
            chinese -> PushChannelChoice.LOCAL_ONLY to "建议开启前台收信和自启动，也可配置 UnifiedPush 或 ntfy"
            else -> PushChannelChoice.LOCAL_ONLY to "FCM 不可用，使用本地定时收信"
        }
        return DevicePushProfile(gms, fcm, oem, chinese, channel, reason)
    }
}
