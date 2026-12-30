package com.maildock.android.ui.components

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maildock.android.ui.theme.MailDockThemeTokens

/**
 * Extra bottom clearance needed by top-level screens so scrollable content can glide behind
 * the floating Liquid Glass bottom navigation bar without its final items being obscured.
 */
val LocalFloatingNavBarClearance = compositionLocalOf { 0.dp }

data class LiquidGlassNavItem(
    val id: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val badgeCount: Int = 0,
)

/**
 * Reusable Liquid Glass surface primitive.
 *
 * Visual anatomy:
 * 1. Soft ambient elevation shadow tinted gently for light/dark polarity.
 * 2. Optional API 31+ (`RenderEffect`) diffused accent-wash underlay layer (applied strictly to a
 *    dedicated background layer, NEVER to the foreground content, keeping text & icons 100% sharp).
 * 3. Translucent glass body tinted subtly with the active theme accent.
 * 4. Gentle upper-35% vertical specular sheen simulating curved glass refraction.
 * 5. Crisp 1.dp vertical-gradient specular rim border (bright top specular edge fading softly down).
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    elevated: Boolean = false,
    shadowElevation: Dp = if (elevated) 14.dp else 10.dp,
    accentWashAlpha: Float = 1f,
    enableUnderlayGlow: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val fill = if (elevated) tokens.glassElevatedSurface else tokens.glassSurface
    val rimBrush = remember(tokens.glassSpecularTop, tokens.glassSpecularBottom, tokens.glassTint, tokens.isDark) {
        Brush.verticalGradient(
            0.0f to tokens.glassSpecularTop,
            0.42f to tokens.glassTint.copy(alpha = if (tokens.isDark) 0.14f else 0.12f),
            1.0f to tokens.glassSpecularBottom,
        )
    }

    Box(
        modifier = modifier
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        ambientColor = tokens.glassShadowAmbient,
                        spotColor = tokens.glassShadowAmbient,
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(fill)
            .border(width = 1.dp, brush = rimBrush, shape = shape),
    ) {
        // Underlay-only diffused atmospheric glow (API 31+ real RenderEffect blur on background layer only).
        if (enableUnderlayGlow && accentWashAlpha > 0f) {
            val glowColor = tokens.glassTint.copy(
                alpha = (if (tokens.isDark) 0.16f else 0.09f) * accentWashAlpha,
            )
            val secondaryGlow = if (tokens.isDark) {
                Color.White.copy(alpha = 0.04f)
            } else {
                Color.White.copy(alpha = 0.35f)
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            Modifier.graphicsLayer {
                                renderEffect = RenderEffect.createBlurEffect(
                                    28f,
                                    28f,
                                    Shader.TileMode.CLAMP,
                                ).asComposeRenderEffect()
                            }
                        } else {
                            Modifier
                        },
                    )
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(glowColor, Color.Transparent),
                                center = Offset(size.width * 0.22f, size.height * 0.15f),
                                radius = (size.maxDimension * 0.65f).coerceAtLeast(1f),
                            ),
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(secondaryGlow, Color.Transparent),
                                center = Offset(size.width * 0.82f, size.height * 0.20f),
                                radius = (size.maxDimension * 0.55f).coerceAtLeast(1f),
                            ),
                        )
                    },
            )
        }

        // Upper-35% inner vertical specular sheen (subtle refraction cue, does not obscure content).
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0.0f to tokens.glassSheenTop,
                            0.36f to Color.Transparent,
                            startY = 0f,
                            endY = size.height,
                        ),
                        size = Size(size.width, size.height * 0.45f),
                    )
                },
        )

        // Razor-sharp foreground content.
        content()
    }
}

/**
 * Floating 5-tab Liquid Glass bottom navigation bar with a spring-animated active glass capsule.
 */
@Composable
fun LiquidGlassFloatingNavBar(
    items: List<LiquidGlassNavItem>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val tokens = MailDockThemeTokens.colors
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(28.dp),
            elevated = true,
            shadowElevation = 14.dp,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 5.dp, vertical = 5.dp),
            ) {
                val tabWidth = maxWidth / items.size
                val indicatorOffset by animateDpAsState(
                    targetValue = tabWidth * selectedIndex,
                    animationSpec = spring(
                        dampingRatio = 0.78f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "liquid_glass_nav_capsule_x",
                )

                val capsuleRim = remember(tokens.glassSpecularTop, tokens.glassTint, tokens.isDark) {
                    Brush.verticalGradient(
                        0.0f to tokens.glassSpecularTop.copy(alpha = if (tokens.isDark) 0.28f else 0.92f),
                        1.0f to tokens.glassTint.copy(alpha = if (tokens.isDark) 0.22f else 0.16f),
                    )
                }

                // Sliding active Liquid Glass capsule behind the active tab
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(tabWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(23.dp))
                        .background(tokens.glassCapsuleActive)
                        .border(0.8.dp, capsuleRim, RoundedCornerShape(23.dp)),
                )

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        val selected = item.id == selectedId
                        val tint by animateColorAsState(
                            targetValue = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            label = "nav_tab_tint_${item.id}",
                        )
                        val interactionSource = remember { MutableInteractionSource() }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(23.dp))
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                ) { onSelect(item.id) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val icon = if (selected) item.selectedIcon else item.unselectedIcon
                            if (item.badgeCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                        ) {
                                            Text(
                                                text = if (item.badgeCount > 99) "99+" else "${item.badgeCount}",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    },
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = item.label,
                                        tint = tint,
                                        modifier = Modifier.size(21.dp),
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = item.label,
                                    tint = tint,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = tint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Translucent Liquid Glass top app bar with status-bar inset handling and a delicate specular
 * bottom edge. Keeps navigation icons, titles, and action buttons razor-sharp.
 */
@Composable
fun LiquidGlassTopBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val tokens = MailDockThemeTokens.colors
    val bottomEdge = tokens.subtleBorder.copy(alpha = if (tokens.isDark) 0.75f else 0.90f)
    val topSheen = tokens.glassSheenTop

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.glassElevatedSurface)
            .drawWithContent {
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to topSheen.copy(alpha = topSheen.alpha * 0.65f),
                        0.55f to Color.Transparent,
                    ),
                )
                drawContent()
                drawLine(
                    color = bottomEdge,
                    start = Offset(0f, size.height - 0.5.dp.toPx()),
                    end = Offset(size.width, size.height - 0.5.dp.toPx()),
                    strokeWidth = 0.75.dp.toPx(),
                )
            }
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                navigationIcon()
            } else {
                Spacer(Modifier.width(10.dp))
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                title()
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/**
 * Tactile Liquid Glass pill for category filters, scope reset chips, and floating compact controls.
 */
@Composable
fun LiquidGlassPill(
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val tokens = MailDockThemeTokens.colors
    val shape = RoundedCornerShape(999.dp)
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        tokens.glassSurface
    }
    val rimBrush = if (selected) {
        Brush.verticalGradient(
            0.0f to tokens.glassSpecularTop.copy(alpha = if (tokens.isDark) 0.25f else 0.7f),
            1.0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.32f),
        )
    } else {
        Brush.verticalGradient(
            0.0f to tokens.glassSpecularTop,
            1.0f to tokens.subtleBorder,
        )
    }

    Row(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(0.9.dp, rimBrush, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        content = content,
    )
}

/**
 * Elevated Liquid Glass container for custom modal dialogs (Vault editor, Transfer passphrase, etc.).
 */
@Composable
fun LiquidGlassDialogSurface(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    LiquidGlassSurface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        elevated = true,
        shadowElevation = 18.dp,
        accentWashAlpha = 0.75f,
        content = content,
    )
}
