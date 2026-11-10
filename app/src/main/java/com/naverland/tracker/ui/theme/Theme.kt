package com.naverland.tracker.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 브랜드 원색. 화면에서는 MaterialTheme.colorScheme.primary 를 사용합니다. */
val NaverGreen = Color(0xFF03C75A)
val NaverGreenDark = Color(0xFF009F47)
val SurfaceGray = Color(0xFFF4F6F8)

/**
 * 거래유형·가격변동 등 의미 색상. 라이트/다크 테마에서 각각 충분한 대비를 갖도록 분리합니다.
 * (국내 관례: 상승 = 빨강, 하락 = 파랑)
 */
@Immutable
data class TrackerColors(
    val deal: Color,
    val lease: Color,
    val rent: Color,
    val priceDown: Color,
    val priceUp: Color,
    val relist: Color,
    val vagueFloor: Color
)

private val LightTrackerColors = TrackerColors(
    deal = Color(0xFF1976D2),
    lease = Color(0xFF00897B),
    rent = Color(0xFFEF6C00),
    priceDown = Color(0xFF1565C0),
    priceUp = Color(0xFFD32F2F),
    relist = Color(0xFFD84315),
    vagueFloor = Color(0xFF5E35B1)
)

private val DarkTrackerColors = TrackerColors(
    deal = Color(0xFF64B5F6),
    lease = Color(0xFF4DB6AC),
    rent = Color(0xFFFFB74D),
    priceDown = Color(0xFF82B1FF),
    priceUp = Color(0xFFFF8A80),
    relist = Color(0xFFFFAB91),
    vagueFloor = Color(0xFFB39DDB)
)

private val LocalTrackerColors = staticCompositionLocalOf { LightTrackerColors }

val DealBlue: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.deal
val LeaseTeal: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.lease
val RentOrange: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.rent
val PriceDownBlue: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.priceDown
val PriceUpRed: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.priceUp
val RelistOrange: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.relist
val VagueFloorPurple: Color
    @Composable @ReadOnlyComposable get() = LocalTrackerColors.current.vagueFloor

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF00A04A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3F7EB),
    onPrimaryContainer = Color(0xFF00522A),
    secondary = Color(0xFF00A04A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDF3E6),
    onSecondaryContainer = Color(0xFF00522A),
    tertiary = Color(0xFFEF6C00),
    background = SurfaceGray,
    onBackground = Color(0xFF191C1F),
    surface = Color.White,
    onSurface = Color(0xFF191C1F),
    surfaceVariant = Color(0xFFEEF1F5),
    onSurfaceVariant = Color(0xFF5B616B),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFEEF1F5),
    outline = Color(0xFFB4BAC4),
    outlineVariant = Color(0xFFE6E9EE),
    error = Color(0xFFD32F2F)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF3DDC84),
    onPrimary = Color(0xFF00391A),
    primaryContainer = Color(0xFF0F3D25),
    onPrimaryContainer = Color(0xFFA8F0C6),
    secondary = Color(0xFF3DDC84),
    onSecondary = Color(0xFF00391A),
    secondaryContainer = Color(0xFF16382A),
    onSecondaryContainer = Color(0xFFA8F0C6),
    tertiary = Color(0xFFFFB74D),
    background = Color(0xFF101214),
    onBackground = Color(0xFFE4E6EA),
    surface = Color(0xFF1B1E22),
    onSurface = Color(0xFFE4E6EA),
    surfaceVariant = Color(0xFF282C32),
    onSurfaceVariant = Color(0xFFA6ACB6),
    surfaceContainerHigh = Color(0xFF23272C),
    surfaceContainerHighest = Color(0xFF282C32),
    outline = Color(0xFF5A606A),
    outlineVariant = Color(0xFF30353B),
    error = Color(0xFFFF8A80)
)

// 한글은 기본 행간이 답답해 보이므로 본문·라벨 행간을 조금 넓히고 제목 자간을 줄입니다.
private val AppTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp, letterSpacing = 0.sp),
        bodySmall = base.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp),
        labelMedium = base.labelMedium.copy(letterSpacing = 0.sp),
        labelSmall = base.labelSmall.copy(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp)
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NaverLandTrackerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalTrackerColors provides if (darkTheme) DarkTrackerColors else LightTrackerColors
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}
