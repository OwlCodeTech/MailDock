package com.maildock.android.oem

import com.maildock.android.push.DeviceEnvironmentDetector
import com.maildock.android.push.OemBrand
import org.junit.Assert.*
import org.junit.Test

class OemKeepAliveHelperTest {
    @Test fun autostartTargetsFollowDetectedBrand() {
        val names = mapOf("Redmi" to "com.miui.", "Huawei" to "com.huawei.", "Honor" to "com.hihonor.",
            "realme" to "com.coloros.", "iQOO" to "com.iqoo.")
        names.forEach { (name, prefix) ->
            val oem = DeviceEnvironmentDetector.brand(name, "")
            assertTrue(OemKeepAliveHelper.components(oem).any { it.startsWith(prefix) })
            assertTrue(OemKeepAliveHelper.getOemGuideSteps(oem).size >= 2)
        }
        assertTrue(OemKeepAliveHelper.components(OemBrand.PIXEL).isEmpty())
    }

    @Test fun firstResolvableTargetOrFinalApplicationSettings() {
        val targets = OemKeepAliveHelper.components(OemBrand.OPPO) + "application_details"
        assertEquals(targets.first(), OemKeepAliveHelper.firstSupported(targets) { true })
        assertEquals(targets[1], OemKeepAliveHelper.firstSupported(targets) { it != targets.first() })
        assertEquals("application_details", OemKeepAliveHelper.firstSupported(targets) { false })
    }
}
