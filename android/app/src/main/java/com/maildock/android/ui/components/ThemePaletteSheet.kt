package com.maildock.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maildock.android.ui.theme.AccentPreset
import com.maildock.android.ui.theme.CanonicalAccentPresets
import com.maildock.android.ui.theme.DEFAULT_ACCENT_COLOR_ID
import com.maildock.android.ui.theme.HslColor
import com.maildock.android.ui.theme.MailDockThemeTokens
import com.maildock.android.ui.theme.OtpChipTextStyle
import com.maildock.android.ui.theme.buildMailDockColorScheme
import com.maildock.android.ui.theme.buildMailDockExtraColors
import com.maildock.android.ui.theme.hexToHsl
import com.maildock.android.ui.theme.hslToColor
import com.maildock.android.ui.theme.hslToHex
import com.maildock.android.ui.theme.normalizeAccentHexOrNull
import com.maildock.android.ui.theme.pickContrastingOnColor
import com.maildock.android.ui.theme.resolveAccentColor
import uniffi.maildock_uniffi.FfiThemeMode
import kotlin.math.roundToInt

/**
 * Interactive Theme Mode & Accent Palette ModalBottomSheet.
 *
 * Includes:
 * - Optional Light / Dark / System theme mode segmented selector.
 * - 4x2 grid of the 8 canonical MailDock accent presets.
 * - Custom `#RRGGBB` color picker with smooth Hue / Saturation / Lightness gradient sliders,
 *   editable hex field, live component preview (Button, OTP Pill, Liquid Glass Pill), and reset.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePaletteSheet(
    currentAccentColor: String,
    currentThemeMode: FfiThemeMode? = null,
    onSelectThemeMode: ((FfiThemeMode) -> Unit)? = null,
    onApplyAccentColor: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val initialResolved = remember(currentAccentColor) { resolveAccentColor(currentAccentColor) }
    var draftAccent by remember(currentAccentColor) { mutableStateOf(initialResolved.rawNormalized) }

    val initialHsl = remember(currentAccentColor) { hexToHsl(initialResolved.lightSeedHex) }
    var hue by remember(currentAccentColor) { mutableFloatStateOf(initialHsl.hue) }
    var saturation by remember(currentAccentColor) { mutableFloatStateOf(initialHsl.saturation) }
    var lightness by remember(currentAccentColor) { mutableFloatStateOf(initialHsl.lightness) }
    var hexInput by remember(currentAccentColor) {
        mutableStateOf(initialResolved.lightSeedHex.uppercase())
    }
    var hexError by remember { mutableStateOf<String?>(null) }

    val draftResolved = remember(draftAccent) { resolveAccentColor(draftAccent) }

    fun syncCustomFromSliders(h: Float, s: Float, l: Float) {
        val hex = hslToHex(HslColor(h, s, l))
        draftAccent = hex
        hexInput = hex.uppercase()
        hexError = null
    }

    fun selectPreset(preset: AccentPreset) {
        draftAccent = preset.id
        val presetHsl = hexToHsl(preset.lightHex)
        hue = presetHsl.hue
        saturation = presetHsl.saturation
        lightness = presetHsl.lightness
        hexInput = preset.lightHex.uppercase()
        hexError = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.glassElevatedSurface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "外观与主题色",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = "当前：${draftResolved.labelZh}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = {
                        val defaultPreset = CanonicalAccentPresets.first { it.id == DEFAULT_ACCENT_COLOR_ID }
                        selectPreset(defaultPreset)
                        onApplyAccentColor(DEFAULT_ACCENT_COLOR_ID)
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("恢复默认", style = MaterialTheme.typography.labelLarge)
                }
            }

            // Optional Theme Mode segmented bar
            if (currentThemeMode != null && onSelectThemeMode != null) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val modes = listOf(
                        FfiThemeMode.SYSTEM to "跟随系统",
                        FfiThemeMode.LIGHT to "浅色",
                        FfiThemeMode.DARK to "深色",
                    )
                    modes.forEachIndexed { idx, (mode, title) ->
                        SegmentedButton(
                            selected = currentThemeMode == mode,
                            onClick = { onSelectThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(index = idx, count = modes.size),
                        ) {
                            Text(title, maxLines = 1)
                        }
                    }
                }
            }

            // Live Preview Card (Button + OTP Pill + Liquid Glass Pill)
            ThemeAccentLivePreviewCard(
                accentRaw = draftAccent,
                darkTheme = tokens.isDark,
            )

            // 4x2 Canonical Preset Grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "精选主题色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CanonicalAccentPresets.chunked(4).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = draftResolved.presetId == preset.id
                            PresetSwatchTile(
                                preset = preset,
                                selected = isSelected,
                                darkTheme = tokens.isDark,
                                onClick = {
                                    selectPreset(preset)
                                    onApplyAccentColor(preset.id)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.subtleBorder)

            // Custom Color Palette Section (Hue / Saturation / Lightness + Hex)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "自定义调色板",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "H ${hue.roundToInt()}° · S ${(saturation * 100f).roundToInt()}% · L ${(lightness * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Hue Slider
                GradientHslSlider(
                    label = "色相",
                    value = hue,
                    valueRange = 0f..360f,
                    gradientColors = listOf(
                        Color(0xFFE53935),
                        Color(0xFFE5B835),
                        Color(0xFF43A047),
                        Color(0xFF00ACC1),
                        Color(0xFF1E88E5),
                        Color(0xFF8E24AA),
                        Color(0xFFE53935),
                    ),
                    thumbColor = hslToColor(hue, 0.78f, 0.50f),
                    onValueChange = { nextH ->
                        hue = nextH
                        syncCustomFromSliders(nextH, saturation, lightness)
                    },
                )

                // Saturation Slider
                GradientHslSlider(
                    label = "饱和度",
                    value = saturation,
                    valueRange = 0f..1f,
                    gradientColors = listOf(
                        hslToColor(hue, 0f, lightness.coerceIn(0.25f, 0.75f)),
                        hslToColor(hue, 1f, lightness.coerceIn(0.25f, 0.75f)),
                    ),
                    thumbColor = hslToColor(hue, saturation, lightness),
                    onValueChange = { nextS ->
                        saturation = nextS
                        syncCustomFromSliders(hue, nextS, lightness)
                    },
                )

                // Lightness Slider
                GradientHslSlider(
                    label = "亮度",
                    value = lightness,
                    valueRange = 0.08f..0.92f,
                    gradientColors = listOf(
                        hslToColor(hue, saturation, 0.08f),
                        hslToColor(hue, saturation, 0.50f),
                        hslToColor(hue, saturation, 0.92f),
                    ),
                    thumbColor = hslToColor(hue, saturation, lightness),
                    onValueChange = { nextL ->
                        lightness = nextL
                        syncCustomFromSliders(hue, saturation, nextL)
                    },
                )

                // Hex input + Apply button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val liveDotColor = remember(draftResolved, tokens.isDark) {
                        draftResolved.swatchColor(tokens.isDark)
                    }
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { raw ->
                            val filtered = raw.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)
                            val normalizedInput = if (filtered.isEmpty() || filtered.startsWith("#")) filtered else "#$filtered"
                            hexInput = normalizedInput
                            val valid = normalizeAccentHexOrNull(normalizedInput)
                            if (valid != null) {
                                hexError = null
                                draftAccent = valid
                                val parsedHsl = hexToHsl(valid)
                                hue = parsedHsl.hue
                                saturation = parsedHsl.saturation
                                lightness = parsedHsl.lightness
                            } else {
                                hexError = "请输入 6 位 #RRGGBB 色值"
                            }
                        },
                        label = { Text("自定义 Hex 色值") },
                        placeholder = { Text("#225CC7") },
                        singleLine = true,
                        isError = hexError != null,
                        supportingText = hexError?.let { msg -> { Text(msg) } },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(liveDotColor)
                                    .border(1.dp, tokens.subtleBorder, CircleShape),
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onApplyAccentColor(draftResolved.rawNormalized)
                            onDismiss()
                        },
                        enabled = hexError == null,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
                        modifier = Modifier.padding(top = 8.dp),
                    ) {
                        Text("应用主题色", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun PresetSwatchTile(
    preset: AccentPreset,
    selected: Boolean,
    darkTheme: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    val swatchColor = remember(preset, darkTheme) {
        resolveAccentColor(preset.id).swatchColor(darkTheme)
    }
    val checkColor = remember(swatchColor) { pickContrastingOnColor(swatchColor) }
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else tokens.subtleBorder,
        label = "preset_tile_border_${preset.id}",
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(if (selected) 1.5.dp else 0.8.dp, borderColor),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(swatchColor)
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.surface else Color.White.copy(alpha = 0.35f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = "已选中",
                        tint = checkColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = preset.labelZh,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GradientHslSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    gradientColors: List<Color>,
    thumbColor: Color,
    onValueChange: (Float) -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(gradientColors))
                    .border(0.6.dp, tokens.subtleBorder, CircleShape),
            )
            Slider(
                value = value.coerceIn(valueRange.start, valueRange.endInclusive),
                onValueChange = onValueChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = thumbColor,
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ThemeAccentLivePreviewCard(
    accentRaw: String,
    darkTheme: Boolean,
) {
    val previewAccent = remember(accentRaw) { resolveAccentColor(accentRaw) }
    val previewScheme = remember(previewAccent, darkTheme) {
        buildMailDockColorScheme(previewAccent, darkTheme)
    }
    val previewExtra = remember(previewAccent, darkTheme) {
        buildMailDockExtraColors(previewAccent, darkTheme)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = previewScheme.background,
        border = BorderStroke(1.dp, previewExtra.subtleBorder),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "实时预览 · ${previewAccent.labelZh}",
                style = MaterialTheme.typography.labelMedium,
                color = previewScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Primary button preview
                Button(
                    onClick = {},
                    colors = ButtonDefaults.buttonColors(
                        containerColor = previewScheme.primary,
                        contentColor = previewScheme.onPrimary,
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("主按钮", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                }

                // Calm OTP pill preview
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(previewExtra.otpContainer)
                        .border(0.9.dp, previewExtra.otpAccent.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "482 916",
                        style = OtpChipTextStyle,
                        color = previewExtra.otpOnContainer,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        tint = previewExtra.otpAccent,
                        modifier = Modifier.size(13.dp),
                    )
                }

                // Liquid Glass capsule preview
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(previewExtra.glassCapsuleActive)
                        .border(
                            0.9.dp,
                            Brush.verticalGradient(
                                listOf(previewExtra.glassSpecularTop, previewExtra.glassTint.copy(alpha = 0.25f)),
                            ),
                            RoundedCornerShape(999.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "玻璃态",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = previewScheme.primary,
                    )
                }
            }
        }
    }
}

/**
 * Compact inline 8-swatch selector + palette trigger used in SyncProxySettingsScreen.
 */
@Composable
fun ThemeAccentInlineSelector(
    currentAccentColor: String,
    onSelectPreset: (String) -> Unit,
    onOpenPaletteSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MailDockThemeTokens.colors
    val resolved = remember(currentAccentColor) { resolveAccentColor(currentAccentColor) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(resolved.swatchColor(tokens.isDark))
                        .border(1.dp, tokens.subtleBorder, CircleShape),
                )
                Text(
                    text = "主题强调色 · ${resolved.labelZh}",
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            OutlinedButton(
                onClick = onOpenPaletteSheet,
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Palette,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text("自定义调色板", style = MaterialTheme.typography.labelMedium)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CanonicalAccentPresets.forEach { preset ->
                val selected = resolved.presetId == preset.id
                val swatchColor = remember(preset, tokens.isDark) {
                    resolveAccentColor(preset.id).swatchColor(tokens.isDark)
                }
                val checkTint = remember(swatchColor) { pickContrastingOnColor(swatchColor) }
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .then(
                            if (selected) {
                                Modifier.border(2.2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            } else {
                                Modifier.border(0.8.dp, tokens.subtleBorder, CircleShape)
                            },
                        )
                        .clickable { onSelectPreset(preset.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = preset.labelZh,
                            tint = checkTint,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}
