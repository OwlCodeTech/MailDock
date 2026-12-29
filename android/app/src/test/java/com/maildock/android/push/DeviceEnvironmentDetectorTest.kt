package com.maildock.android.push

import com.maildock.android.core.PushChannelChoice
import org.junit.Assert.*
import org.junit.Test

class DeviceEnvironmentDetectorTest {
    @Test fun pixelNeedsBothPlayServicesAndFirebaseConfig() {
        for (gms in listOf(true, false)) for (fcm in listOf(true, false)) {
            val device = DeviceEnvironmentDetector.profile("Google", "google", gms, fcm)
            assertEquals(OemBrand.PIXEL, device.oemBrand)
            assertFalse(device.isChineseRom)
            assertEquals(if (gms && fcm) PushChannelChoice.FCM else PushChannelChoice.LOCAL_ONLY,
                device.recommendedChannel)
        }
    }

    @Test fun oemAndSubBrandMapping() {
        val brands = mapOf(
            OemBrand.XIAOMI to listOf("Xiaomi", "Redmi", "POCO"),
            OemBrand.HUAWEI to listOf("HUAWEI"),
            OemBrand.HONOR to listOf("HONOR"),
            OemBrand.OPPO to listOf("OPPO", "OnePlus", "realme"),
            OemBrand.VIVO to listOf("vivo", "iQOO"),
        )
        for ((expected, names) in brands) for (name in names) {
            val device = DeviceEnvironmentDetector.profile("unknown", name, false, true)
            assertEquals(expected, device.oemBrand)
            assertTrue(device.isChineseRom)
            assertEquals(PushChannelChoice.LOCAL_ONLY, device.recommendedChannel)
            assertTrue(device.recommendationReason.contains("自启动"))
        }
        assertEquals(OemBrand.HONOR, DeviceEnvironmentDetector.brand("Huawei", "Honor"))
        assertEquals(OemBrand.OTHER, DeviceEnvironmentDetector.brand("unknown", "unknown"))
    }
}
