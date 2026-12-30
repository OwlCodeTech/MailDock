package com.maildock.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
)

private val LightExtraColors = MailDockExtraColors(
    otpAccent = Color(0xFF059669),
    otpContainer = Color(0xFFECFDF5),
    otpOnContainer = Color(0xFF065F46),
    otpMutedContainer = Color(0xFFF4F4F5),
    otpMutedContent = Color(0xFF71717A),
    unreadDot = Color(0xFF2563EB),
    starAccent = Color(0xFFF59E0B),
    securityAccent = Color(0xFFD97706),
    securityContainer = Color(0xFFFFFBEB),
    securityContent = Color(0xFFB45309),
    billingContainer = Color(0xFFF5F3FF),
    billingContent = Color(0xFF6D28D9),
    orderContainer = Color(0xFFF0F9FF),
    orderContent = Color(0xFF0369A1),
    linkContainer = Color(0xFFEFF6FF),
    linkContent = Color(0xFF1D4ED8),
    warningContainer = Color(0xFFFFFBEB),
    warningContent = Color(0xFF92400E),
    subtleBorder = Color(0xFFE4E4E7),
    cardSurface = Color(0xFFFFFFFF),
)

private val DarkExtraColors = MailDockExtraColors(
    otpAccent = Color(0xFF34D399),
    otpContainer = Color(0xFF064E3B),
    otpOnContainer = Color(0xFFA7F3D0),
    otpMutedContainer = Color(0xFF27272A),
    otpMutedContent = Color(0xFFA1A1AA),
    unreadDot = Color(0xFF60A5FA),
    starAccent = Color(0xFFFBBF24),
    securityAccent = Color(0xFFF59E0B),
    securityContainer = Color(0xFF451A03),
    securityContent = Color(0xFFFCD34D),
    billingContainer = Color(0xFF2E1065),
    billingContent = Color(0xFFC4B5FD),
    orderContainer = Color(0xFF082F49),
    orderContent = Color(0xFF7DD3FC),
    linkContainer = Color(0xFF172554),
    linkContent = Color(0xFF93C5FD),
    warningContainer = Color(0xFF422006),
    warningContent = Color(0xFFFDE68A),
    subtleBorder = Color(0xFF27272A),
    cardSurface = Color(0xFF141417),
)

val LocalMailDockColors = staticCompositionLocalOf { LightExtraColors }

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF059669),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF3F3F46),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF4F4F5),
    onSecondaryContainer = Color(0xFF18181B),
    tertiary = Color(0xFF2563EB),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF09090B),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF09090B),
    surfaceVariant = Color(0xFFF4F4F5),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainer = Color(0xFFF4F4F5),
    surfaceContainerHigh = Color(0xFFE4E4E7),
    outline = Color(0xFFD4D4D8),
    outlineVariant = Color(0xFFE4E4E7),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEF2F2),
    onErrorContainer = Color(0xFF991B1B),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF022C22),
    primaryContainer = Color(0xFF065F46),
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF18181B),
    secondaryContainer = Color(0xFF27272A),
    onSecondaryContainer = Color(0xFFF4F4F5),
    tertiary = Color(0xFF60A5FA),
    onTertiary = Color(0xFF0C192C),
    background = Color(0xFF09090B),
    onBackground = Color(0xFFFAFAFA),
    surface = Color(0xFF111114),
    onSurface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFF18181B),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF09090B),
    surfaceContainerLow = Color(0xFF111114),
    surfaceContainer = Color(0xFF18181B),
    surfaceContainerHigh = Color(0xFF27272A),
    outline = Color(0xFF3F3F46),
    outlineVariant = Color(0xFF27272A),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA),
)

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
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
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
        lineHeight = 22.sp,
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
}

@Composable
fun MailDockTheme(
    themeMode: FfiThemeMode = FfiThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        FfiThemeMode.SYSTEM -> isSystemInDarkTheme()
        FfiThemeMode.LIGHT -> false
        FfiThemeMode.DARK -> true
    }
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val extraColors = if (darkTheme) DarkExtraColors else LightExtraColors

    CompositionLocalProvider(LocalMailDockColors provides extraColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MailDockTypography,
            content = content,
        )
    }
}
