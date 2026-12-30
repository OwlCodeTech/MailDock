package com.maildock.android.ui

import androidx.compose.ui.graphics.Color
import com.maildock.android.ui.theme.CanonicalAccentPresets
import com.maildock.android.ui.theme.DEFAULT_ACCENT_COLOR_ID
import com.maildock.android.ui.theme.HslColor
import com.maildock.android.ui.theme.buildMailDockColorScheme
import com.maildock.android.ui.theme.buildMailDockExtraColors
import com.maildock.android.ui.theme.colorToHsl
import com.maildock.android.ui.theme.composeColorToHex
import com.maildock.android.ui.theme.contrastRatio
import com.maildock.android.ui.theme.hexToComposeColor
import com.maildock.android.ui.theme.hexToHsl
import com.maildock.android.ui.theme.hslToColor
import com.maildock.android.ui.theme.hslToHex
import com.maildock.android.ui.theme.isValidAccentHex
import com.maildock.android.ui.theme.normalizeAccentHexOrNull
import com.maildock.android.ui.theme.resolveAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AccentPaletteTest {

    @Test
    fun canonicalPresetsResolveToEightDistinctColorsAndLabels() {
        val expectedIds = listOf(
            "graphite",
            "ocean",
            "sage",
            "amber",
            "terracotta",
            "indigo",
            "plum",
            "slate",
        )
        assertEquals(8, CanonicalAccentPresets.size)
        assertEquals(expectedIds, CanonicalAccentPresets.map { it.id })

        val resolvedList = expectedIds.map { resolveAccentColor(it) }
        assertEquals(8, resolvedList.map { it.labelZh }.toSet().size)
        assertEquals(8, resolvedList.map { it.lightSeedHex }.toSet().size)

        resolvedList.forEach { resolved ->
            assertFalse(resolved.isCustom)
            assertEquals(resolved.rawNormalized, resolved.presetId)
            assertTrue(resolved.labelZh.isNotBlank())
        }

        // Graphite has distinct light and dark swatch seeds (#3F444D / #C8CDD6)
        val graphite = resolveAccentColor("GRAPHITE")
        assertEquals("graphite", graphite.presetId)
        assertEquals("石墨墨岩", graphite.labelZh)
        assertEquals("#3f444d", graphite.lightSeedHex)
        assertEquals("#c8cdd6", graphite.darkSeedHex)
        assertNotEquals(graphite.swatchColor(darkTheme = false), graphite.swatchColor(darkTheme = true))
    }

    @Test
    fun customHexParsingFormattingAndFallbackToGraphite() {
        // Uppercase, lowercase, whitespace trimming
        val upper = resolveAccentColor("  #225CC7  ")
        assertTrue(upper.isCustom)
        assertNull(upper.presetId)
        assertEquals("#225cc7", upper.rawNormalized)
        assertEquals("#225CC7", upper.labelZh)
        assertEquals("#225cc7", upper.lightSeedHex)

        val lower = resolveAccentColor("#3a7d5c")
        assertTrue(lower.isCustom)
        assertEquals("#3a7d5c", lower.rawNormalized)
        assertEquals("#3A7D5C", lower.labelZh)

        // Preset names with whitespace/uppercase resolve cleanly
        assertEquals("terracotta", resolveAccentColor("  TerraCotta ").presetId)

        // Empty / null / invalid values safely fall back to graphite
        val invalidInputs = listOf(
            null,
            "",
            "   ",
            "#fff",
            "225cc7",
            "#gggggg",
            "#12345",
            "#1234567",
            "emerald",
            "javascript:alert(1)",
        )
        invalidInputs.forEach { bad ->
            val fallback = resolveAccentColor(bad)
            assertEquals("Expected graphite fallback for $bad", DEFAULT_ACCENT_COLOR_ID, fallback.presetId)
            assertFalse(fallback.isCustom)
        }

        assertEquals("#abcdef", normalizeAccentHexOrNull(" #AbCdEf "))
        assertTrue(isValidAccentHex("#00ff11"))
        assertFalse(isValidAccentHex("#fff"))
        assertNull(normalizeAccentHexOrNull("not-a-color"))
    }

    @Test
    fun contrastSafetyAcrossExtremeLightAndDarkCustomColorsAndAllPresets() {
        val candidates = CanonicalAccentPresets.map { it.id } + listOf(
            "#f5f5f5",
            "#ffffff",
            "#111111",
            "#000000",
            "#ffee00",
            "#00d4ff",
            "#ff2266",
            "#225cc7",
        )

        candidates.forEach { raw ->
            val accent = resolveAccentColor(raw)
            listOf(false, true).forEach { dark ->
                val scheme = buildMailDockColorScheme(accent, darkTheme = dark)
                val extra = buildMailDockExtraColors(accent, darkTheme = dark)

                // onPrimary must always meet WCAG AA (>= 4.5:1) against primary
                val onPrimaryContrast = contrastRatio(scheme.primary, scheme.onPrimary)
                assertTrue(
                    "onPrimary contrast too low ($onPrimaryContrast) for $raw (dark=$dark)",
                    onPrimaryContrast >= 4.5,
                )

                // onPrimaryContainer must meet WCAG AA (>= 4.5:1) against primaryContainer
                val onContainerContrast = contrastRatio(scheme.primaryContainer, scheme.onPrimaryContainer)
                assertTrue(
                    "onPrimaryContainer contrast too low ($onContainerContrast) for $raw (dark=$dark)",
                    onContainerContrast >= 4.5,
                )

                // Dark mode primary must be legible against dark obsidian surface (#171A20)
                if (dark) {
                    val darkSurfaceContrast = contrastRatio(scheme.primary, scheme.surface)
                    assertTrue(
                        "Dark mode primary too dark ($darkSurfaceContrast) for $raw",
                        darkSurfaceContrast >= 3.5,
                    )
                }

                // OTP chip container/foreground contrast must stay >= 4.5:1
                val otpContrast = contrastRatio(extra.otpContainer, extra.otpOnContainer)
                assertTrue(
                    "OTP container contrast too low ($otpContrast) for $raw (dark=$dark)",
                    otpContrast >= 4.5,
                )
            }
        }

        // Verify extreme light (#f5f5f5) gets dark ink onPrimary, and extreme dark (#111111) gets white onPrimary in light mode
        val lightSchemeNearWhite = buildMailDockColorScheme(resolveAccentColor("#f5f5f5"), darkTheme = false)
        assertTrue(contrastRatio(lightSchemeNearWhite.primary, lightSchemeNearWhite.onPrimary) >= 12.0)
        assertTrue(lightSchemeNearWhite.onPrimary.red < 0.2f)

        val lightSchemeNearBlack = buildMailDockColorScheme(resolveAccentColor("#111111"), darkTheme = false)
        assertEquals(Color.White, lightSchemeNearBlack.onPrimary)
    }

    @Test
    fun hslRgbHexRoundTripConsistency() {
        val sampleHexes = listOf(
            "#3f444d",
            "#225cc7",
            "#2e6f5b",
            "#a16207",
            "#b84a39",
            "#4448a8",
            "#7d4a6d",
            "#4a657c",
            "#ff0000",
            "#00ff00",
            "#0000ff",
            "#f5f5f5",
            "#111111",
        )

        sampleHexes.forEach { hex ->
            val original = hexToComposeColor(hex)
            val hsl = colorToHsl(original)
            val reconstructed = hslToColor(hsl)

            assertTrue("Red mismatch for $hex", abs(original.red - reconstructed.red) <= 0.01f)
            assertTrue("Green mismatch for $hex", abs(original.green - reconstructed.green) <= 0.01f)
            assertTrue("Blue mismatch for $hex", abs(original.blue - reconstructed.blue) <= 0.01f)
            assertEquals(hex, composeColorToHex(reconstructed))
            assertEquals(hex, hslToHex(hexToHsl(hex)))
        }

        // Hue wrapping & clamping safety
        val wrapped = hslToColor(HslColor(hue = 360f, saturation = 1f, lightness = 0.5f))
        val zeroHue = hslToColor(HslColor(hue = 0f, saturation = 1f, lightness = 0.5f))
        assertEquals(composeColorToHex(zeroHue), composeColorToHex(wrapped))
    }
}
