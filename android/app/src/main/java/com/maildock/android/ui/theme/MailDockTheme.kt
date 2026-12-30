package com.maildock.android.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import uniffi.maildock_uniffi.FfiThemeMode

@Immutable
data class MailDockExtraColors(
    val otpAccent: Color,
    val otpContainer: Color,
    val otpOnContainer: Color,
    val otpMutedContainer: Color,
    val otpMutedContent: Color,
    val unreadDot: Color,
    val starAccent: Color,
    val securityAccent: Color,
    val securityContainer: Color,
    val securityContent: Color,
    val billingContainer: Color,
    val billingContent: Color,
    val orderContainer: Color,
    val orderContent: Color,
    val linkContainer: Color,
    val linkContent: Color,
    val warningContainer: Color,
    val warningContent: Color,
    val subtleBorder: Color,
    val cardSurface: Color,
    val glassTint: Color,
    val glassSurface: Color,
    val glassElevatedSurface: Color,
    val glassCapsuleActive: Color,
    val glassSpecularTop: Color,
    val glassSpecularBottom: Color,
    val glassSheenTop: Color,
    val glassShadowAmbient: Color,
    val isDark: Boolean,
)

private val DefaultResolvedAccent = resolveAccentColor(DEFAULT_ACCENT_COLOR_ID)
private val DefaultLightExtraColors = buildMailDockExtraColors(DefaultResolvedAccent, darkTheme = false)

val LocalMailDockColors = staticCompositionLocalOf { DefaultLightExtraColors }
val LocalMailDockAccent = staticCompositionLocalOf { DefaultResolvedAccent }

val OtpHeroTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Bold,
    fontSize = 28.sp,
    lineHeight = 34.sp,
    letterSpacing = 2.sp,
    fontFeatureSettings = "tnum",
)

val OtpChipTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.SemiBold,
    fontSize = 14.sp,
    lineHeight = 18.sp,
    letterSpacing = 1.sp,
    fontFeatureSettings = "tnum",
)

private val MailDockTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 12.sp,
    ),
)

object MailDockThemeTokens {
    val colors: MailDockExtraColors
        @Composable get() = LocalMailDockColors.current

    val accent: ResolvedAccent
        @Composable get() = LocalMailDockAccent.current
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun MailDockTheme(
    themeMode: FfiThemeMode = FfiThemeMode.SYSTEM,
    accentColor: String = DEFAULT_ACCENT_COLOR_ID,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        FfiThemeMode.SYSTEM -> isSystemInDarkTheme()
        FfiThemeMode.LIGHT -> false
        FfiThemeMode.DARK -> true
    }
    val resolvedAccent = remember(accentColor) { resolveAccentColor(accentColor) }
    val colorScheme = remember(resolvedAccent, darkTheme) {
        buildMailDockColorScheme(resolvedAccent, darkTheme)
    }
    val extraColors = remember(resolvedAccent, darkTheme) {
        buildMailDockExtraColors(resolvedAccent, darkTheme)
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(
        LocalMailDockColors provides extraColors,
        LocalMailDockAccent provides resolvedAccent,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MailDockTypography,
            content = content,
        )
    }
}
