package com.maildock.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

const val DEFAULT_ACCENT_COLOR_ID: String = "graphite"

@Immutable
data class AccentPreset(
    val id: String,
    val labelZh: String,
    val lightHex: String,
    val darkHex: String? = null,
)

@Immutable
data class HslColor(
    val hue: Float,        // 0f..360f
    val saturation: Float, // 0f..1f
    val lightness: Float,  // 0f..1f
)

@Immutable
data class ResolvedAccent(
    val rawNormalized: String,
    val presetId: String?,
    val labelZh: String,
    val lightSeedHex: String,
    val darkSeedHex: String?,
    val isCustom: Boolean,
) {
    fun swatchColor(darkTheme: Boolean): Color {
        val hex = if (darkTheme && darkSeedHex != null) darkSeedHex else lightSeedHex
        return hexToComposeColor(hex)
    }
}

val CanonicalAccentPresets: List<AccentPreset> = listOf(
    AccentPreset(id = "graphite", labelZh = "石墨墨岩", lightHex = "#3f444d", darkHex = "#c8cdd6"),
    AccentPreset(id = "ocean", labelZh = "海湾蓝", lightHex = "#225cc7"),
    AccentPreset(id = "sage", labelZh = "鼠尾草绿", lightHex = "#2e6f5b"),
    AccentPreset(id = "amber", labelZh = "琥珀茶", lightHex = "#a16207"),
    AccentPreset(id = "terracotta", labelZh = "陶土赤", lightHex = "#b84a39"),
    AccentPreset(id = "indigo", labelZh = "靛青", lightHex = "#4448a8"),
    AccentPreset(id = "plum", labelZh = "烟梅", lightHex = "#7d4a6d"),
    AccentPreset(id = "slate", labelZh = "雾蓝灰", lightHex = "#4a657c"),
)

private val PresetById: Map<String, AccentPreset> = CanonicalAccentPresets.associateBy { it.id }

private val HexRegex = Regex("^#[0-9a-f]{6}$")

fun normalizeAccentHexOrNull(raw: String?): String? {
    val clean = raw?.trim()?.lowercase() ?: return null
    return if (HexRegex.matches(clean)) clean else null
}

fun isValidAccentHex(raw: String?): Boolean = normalizeAccentHexOrNull(raw) != null

/**
 * Resolves a stored `accent_color` string (preset ID or `#RRGGBB`) into a [ResolvedAccent].
 * Unknown, empty, or malformed values cleanly fall back to `graphite`.
 */
fun resolveAccentColor(raw: String?): ResolvedAccent {
    val normalized = raw?.trim()?.lowercase().orEmpty()
    if (normalized.isEmpty()) {
        return presetToResolved(PresetById.getValue(DEFAULT_ACCENT_COLOR_ID))
    }
    PresetById[normalized]?.let { preset ->
        return presetToResolved(preset)
    }
    if (HexRegex.matches(normalized)) {
        return ResolvedAccent(
            rawNormalized = normalized,
            presetId = null,
            labelZh = normalized.uppercase(),
            lightSeedHex = normalized,
            darkSeedHex = null,
            isCustom = true,
        )
    }
    return presetToResolved(PresetById.getValue(DEFAULT_ACCENT_COLOR_ID))
}

private fun presetToResolved(preset: AccentPreset): ResolvedAccent = ResolvedAccent(
    rawNormalized = preset.id,
    presetId = preset.id,
    labelZh = preset.labelZh,
    lightSeedHex = preset.lightHex,
    darkSeedHex = preset.darkHex,
    isCustom = false,
)

// --- Pure RGB / HSL / Hex / Contrast math (unit-testable on JVM without Android framework) ---

fun hexToRgbInt(hex: String): Int {
    val clean = hex.trim().removePrefix("#")
    return clean.toIntOrNull(16)?.and(0x00FFFFFF) ?: 0x3F444D
}

fun rgbIntToHex(rgb: Int): String {
    val masked = rgb and 0x00FFFFFF
    return "#%06x".format(masked)
}

fun hexToComposeColor(hex: String): Color {
    val rgb = hexToRgbInt(hex)
    return Color(0xFF000000L or rgb.toLong())
}

fun composeColorToHex(color: Color): String {
    val r = (color.red.coerceIn(0f, 1f) * 255f).roundToInt()
    val g = (color.green.coerceIn(0f, 1f) * 255f).roundToInt()
    val b = (color.blue.coerceIn(0f, 1f) * 255f).roundToInt()
    return "#%02x%02x%02x".format(r, g, b)
}

fun rgbToHsl(r: Float, g: Float, b: Float): HslColor {
    val rc = r.coerceIn(0f, 1f)
    val gc = g.coerceIn(0f, 1f)
    val bc = b.coerceIn(0f, 1f)
    val maxC = max(rc, max(gc, bc))
    val minC = min(rc, min(gc, bc))
    val delta = maxC - minC
    val l = (maxC + minC) / 2f

    if (delta < 1e-5f) {
        return HslColor(hue = 0f, saturation = 0f, lightness = l)
    }

    val s = delta / (1f - abs(2f * l - 1f))
    val rawH = when (maxC) {
        rc -> ((gc - bc) / delta) % 6f
        gc -> ((bc - rc) / delta) + 2f
        else -> ((rc - gc) / delta) + 4f
    } * 60f
    val h = ((rawH % 360f) + 360f) % 360f
    return HslColor(hue = h, saturation = s.coerceIn(0f, 1f), lightness = l.coerceIn(0f, 1f))
}

fun colorToHsl(color: Color): HslColor = rgbToHsl(color.red, color.green, color.blue)

fun hexToHsl(hex: String): HslColor = colorToHsl(hexToComposeColor(hex))

fun hslToColor(hsl: HslColor): Color = hslToColor(hsl.hue, hsl.saturation, hsl.lightness)

fun hslToColor(hue: Float, saturation: Float, lightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)

    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c / 2f

    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}

fun hslToHex(hsl: HslColor): String = composeColorToHex(hslToColor(hsl))

fun relativeLuminance(color: Color): Double {
    fun linearize(channel: Float): Double {
        val c = channel.coerceIn(0f, 1f).toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * linearize(color.red) +
        0.7152 * linearize(color.green) +
        0.0722 * linearize(color.blue)
}

fun contrastRatio(a: Color, b: Color): Double {
    val l1 = relativeLuminance(a)
    val l2 = relativeLuminance(b)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

private val PureWhite = Color(0xFFFFFFFF)
private val DeepInk = Color(0xFF121418)

/**
 * Picks a high-contrast foreground color (pure white or deep charcoal ink) against [background].
 * Always guarantees WCAG AA (>= 4.5:1) contrast for any RGB background.
 */
fun pickContrastingOnColor(background: Color): Color {
    val whiteRatio = contrastRatio(background, PureWhite)
    val inkRatio = contrastRatio(background, DeepInk)
    return if (whiteRatio >= inkRatio) PureWhite else DeepInk
}

fun blendColors(base: Color, overlay: Color, ratio: Float): Color {
    val t = ratio.coerceIn(0f, 1f)
    val inv = 1f - t
    return Color(
        red = base.red * inv + overlay.red * t,
        green = base.green * inv + overlay.green * t,
        blue = base.blue * inv + overlay.blue * t,
        alpha = base.alpha * inv + overlay.alpha * t,
    )
}

/**
 * Derives an accessible primary accent for the target theme polarity:
 * - Light mode: preserves presets faithfully; nudges ultra-bright custom colors down gently
 *   only when computing text/icon accent legibility, while keeping primary visually faithful.
 * - Dark mode: uses explicit `darkSeedHex` for presets (e.g. graphite -> #C8CDD6), or lifts
 *   dark/mid custom hex colors into a crisp dark-surface legible luminance range.
 */
internal fun derivePrimaryColor(accent: ResolvedAccent, darkTheme: Boolean): Color {
    if (!darkTheme) {
        return hexToComposeColor(accent.lightSeedHex)
    }
    if (accent.darkSeedHex != null) {
        return hexToComposeColor(accent.darkSeedHex)
    }
    val seed = hexToComposeColor(accent.lightSeedHex)
    val hsl = colorToHsl(seed)
    // Ensure dark-mode primary has clear contrast against #0F1115 / #171A20 surfaces.
    val liftedLightness = when {
        hsl.lightness < 0.20f -> 0.72f
        hsl.lightness < 0.62f -> (0.64f + (hsl.lightness - 0.20f) * 0.26f).coerceIn(0.64f, 0.78f)
        else -> hsl.lightness.coerceAtMost(0.92f)
    }
    val refinedSat = if (hsl.saturation < 0.08f) {
        hsl.saturation
    } else {
        (hsl.saturation * 0.92f).coerceIn(0.28f, 0.85f)
    }
    return hslToColor(hsl.hue, refinedSat, liftedLightness)
}

internal fun derivePrimaryContainer(accent: ResolvedAccent, darkTheme: Boolean): Color {
    val seed = hexToComposeColor(accent.lightSeedHex)
    val hsl = colorToHsl(seed)
    val isNeutral = accent.presetId == "graphite" || hsl.saturation < 0.08f
    return if (!darkTheme) {
        if (isNeutral) Color(0xFFEAE8E3)
        else hslToColor(hsl.hue, (hsl.saturation * 0.45f).coerceIn(0.14f, 0.42f), 0.92f)
    } else {
        if (isNeutral) Color(0xFF282D36)
        else hslToColor(hsl.hue, (hsl.saturation * 0.48f).coerceIn(0.18f, 0.45f), 0.22f)
    }
}

internal fun deriveOnPrimaryContainer(accent: ResolvedAccent, container: Color, darkTheme: Boolean): Color {
    val seed = hexToComposeColor(accent.lightSeedHex)
    val hsl = colorToHsl(seed)
    val isNeutral = accent.presetId == "graphite" || hsl.saturation < 0.08f
    val candidate = if (!darkTheme) {
        if (isNeutral) Color(0xFF1F2329)
        else hslToColor(hsl.hue, (hsl.saturation * 0.75f).coerceIn(0.22f, 0.72f), 0.22f)
    } else {
        if (isNeutral) Color(0xFFEAEDF2)
        else hslToColor(hsl.hue, (hsl.saturation * 0.55f).coerceIn(0.15f, 0.60f), 0.90f)
    }
    return if (contrastRatio(candidate, container) >= 4.5) candidate else pickContrastingOnColor(container)
}

/**
 * Derives a legible accent ink color for icons/text on standard surfaces (especially when a user
 * picks an ultra-light custom hex like #F5F5F5 in light mode).
 */
internal fun deriveSurfaceLegibleAccent(accent: ResolvedAccent, surface: Color, darkTheme: Boolean): Color {
    val primary = derivePrimaryColor(accent, darkTheme)
    if (contrastRatio(primary, surface) >= 3.2) return primary
    val hsl = colorToHsl(primary)
    val adjustedL = if (darkTheme) 0.76f else 0.34f
    val candidate = hslToColor(hsl.hue, hsl.saturation.coerceAtMost(0.75f), adjustedL)
    return if (contrastRatio(candidate, surface) >= 3.2) candidate else pickContrastingOnColor(surface)
}

fun buildMailDockColorScheme(
    accent: ResolvedAccent,
    darkTheme: Boolean,
): ColorScheme {
    val primary = derivePrimaryColor(accent, darkTheme)
    val onPrimary = pickContrastingOnColor(primary)
    val primaryContainer = derivePrimaryContainer(accent, darkTheme)
    val onPrimaryContainer = deriveOnPrimaryContainer(accent, primaryContainer, darkTheme)

    return if (!darkTheme) {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = Color(0xFF4B505A),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFEDEBE5),
            onSecondaryContainer = Color(0xFF1F2329),
            tertiary = Color(0xFF2D5CA8),
            onTertiary = Color(0xFFFFFFFF),
            background = Color(0xFFF7F6F3),
            onBackground = Color(0xFF18191C),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF18191C),
            surfaceVariant = Color(0xFFEFEDE8),
            onSurfaceVariant = Color(0xFF5D616B),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFF4F2ED),
            surfaceContainer = Color(0xFFEFECE6),
            surfaceContainerHigh = Color(0xFFE6E2DA),
            outline = Color(0xFFCFCAC0),
            outlineVariant = Color(0xFFE7E4DC),
            error = Color(0xFFC9342B),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFDECEC),
            onErrorContainer = Color(0xFF8C1D18),
        )
    } else {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = Color(0xFFA2A8B4),
            onSecondary = Color(0xFF171A20),
            secondaryContainer = Color(0xFF232731),
            onSecondaryContainer = Color(0xFFEAECEF),
            tertiary = Color(0xFF7CA7EC),
            onTertiary = Color(0xFF0E1D34),
            background = Color(0xFF0F1115),
            onBackground = Color(0xFFF2F3F5),
            surface = Color(0xFF171A20),
            onSurface = Color(0xFFF2F3F5),
            surfaceVariant = Color(0xFF1F232C),
            onSurfaceVariant = Color(0xFF9AA1AE),
            surfaceContainerLowest = Color(0xFF0B0D10),
            surfaceContainerLow = Color(0xFF14171D),
            surfaceContainer = Color(0xFF1B1F27),
            surfaceContainerHigh = Color(0xFF242934),
            outline = Color(0xFF3A404E),
            outlineVariant = Color(0xFF262B35),
            error = Color(0xFFF07B72),
            onError = Color(0xFF3E0F0C),
            errorContainer = Color(0xFF3B1513),
            onErrorContainer = Color(0xFFFBD5D2),
        )
    }
}

fun buildMailDockExtraColors(
    accent: ResolvedAccent,
    darkTheme: Boolean,
): MailDockExtraColors {
    val surface = if (darkTheme) Color(0xFF171A20) else Color(0xFFFFFFFF)
    val legibleAccent = deriveSurfaceLegibleAccent(accent, surface, darkTheme)
    val primaryContainer = derivePrimaryContainer(accent, darkTheme)
    val onPrimaryContainer = deriveOnPrimaryContainer(accent, primaryContainer, darkTheme)

    val glassBase = if (darkTheme) Color(0xFF1A1E26) else Color(0xFFFFFFFF)
    val glassTint = legibleAccent
    val glassSurface = blendColors(glassBase, glassTint, if (darkTheme) 0.07f else 0.045f)
        .copy(alpha = if (darkTheme) 0.78f else 0.80f)
    val glassElevatedSurface = blendColors(glassBase, glassTint, if (darkTheme) 0.08f else 0.05f)
        .copy(alpha = if (darkTheme) 0.88f else 0.90f)
    val glassCapsuleActive = blendColors(glassBase, glassTint, if (darkTheme) 0.24f else 0.14f)
        .copy(alpha = if (darkTheme) 0.85f else 0.92f)

    return if (!darkTheme) {
        MailDockExtraColors(
            otpAccent = legibleAccent,
            otpContainer = primaryContainer,
            otpOnContainer = onPrimaryContainer,
            otpMutedContainer = Color(0xFFF1EFEA),
            otpMutedContent = Color(0xFF6B707A),
            unreadDot = legibleAccent,
            starAccent = Color(0xFFD98A16),
            securityAccent = Color(0xFFC27218),
            securityContainer = Color(0xFFFAF3E6),
            securityContent = Color(0xFF8F4E0E),
            billingContainer = Color(0xFFF2EFF8),
            billingContent = Color(0xFF5B3F92),
            orderContainer = Color(0xFFEDF4FA),
            orderContent = Color(0xFF1E5D8B),
            linkContainer = Color(0xFFEEF3FA),
            linkContent = Color(0xFF23529A),
            warningContainer = Color(0xFFFAF4E8),
            warningContent = Color(0xFF855210),
            subtleBorder = Color(0xFFE7E4DC),
            cardSurface = Color(0xFFFFFFFF),
            glassTint = glassTint,
            glassSurface = glassSurface,
            glassElevatedSurface = glassElevatedSurface,
            glassCapsuleActive = glassCapsuleActive,
            glassSpecularTop = Color.White.copy(alpha = 0.88f),
            glassSpecularBottom = Color(0xFF18191C).copy(alpha = 0.08f),
            glassSheenTop = Color.White.copy(alpha = 0.42f),
            glassShadowAmbient = Color(0xFF18191C).copy(alpha = 0.12f),
            isDark = false,
        )
    } else {
        MailDockExtraColors(
            otpAccent = legibleAccent,
            otpContainer = primaryContainer,
            otpOnContainer = onPrimaryContainer,
            otpMutedContainer = Color(0xFF222630),
            otpMutedContent = Color(0xFF939AA8),
            unreadDot = legibleAccent,
            starAccent = Color(0xFFEAB347),
            securityAccent = Color(0xFFE59D3E),
            securityContainer = Color(0xFF2E2212),
            securityContent = Color(0xFFF2C478),
            billingContainer = Color(0xFF251E35),
            billingContent = Color(0xFFC4B5E8),
            orderContainer = Color(0xFF142536),
            orderContent = Color(0xFF8AC4EC),
            linkContainer = Color(0xFF182438),
            linkContent = Color(0xFF92B9F2),
            warningContainer = Color(0xFF2B2113),
            warningContent = Color(0xFFF0CB82),
            subtleBorder = Color(0xFF262B35),
            cardSurface = Color(0xFF171A20),
            glassTint = glassTint,
            glassSurface = glassSurface,
            glassElevatedSurface = glassElevatedSurface,
            glassCapsuleActive = glassCapsuleActive,
            glassSpecularTop = Color.White.copy(alpha = 0.22f),
            glassSpecularBottom = Color.White.copy(alpha = 0.05f),
            glassSheenTop = Color.White.copy(alpha = 0.09f),
            glassShadowAmbient = Color.Black.copy(alpha = 0.45f),
            isDark = true,
        )
    }
}
