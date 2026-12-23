package com.leepy0.aanavi.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp

// 색은 여기서만 정한다. 중립 회색에 강조 1색, 경고는 tertiary, 삭제는 error를 쓴다.
private val Light = lightColorScheme(
    primary = Color(0xFF3350E0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E9FF),
    onPrimaryContainer = Color(0xFF22379F),
    secondaryContainer = Color(0xFFE4E9FF),
    onSecondaryContainer = Color(0xFF22379F),
    tertiary = Color(0xFF4A3000),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF1D6),
    onTertiaryContainer = Color(0xFF4A3000),
    error = Color(0xFFB3261E),
    background = Color(0xFFF6F7FA),
    onBackground = Color(0xFF171A21),
    surface = Color(0xFFF6F7FA),
    onSurface = Color(0xFF171A21),
    onSurfaceVariant = Color(0xFF525A6A),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color(0xFFECEEF3),
    outline = Color(0xFF747C8C),
    outlineVariant = Color(0xFFE2E5EC),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFAEBBFF),
    onPrimary = Color(0xFF101C5C),
    primaryContainer = Color(0xFF2A3563),
    onPrimaryContainer = Color(0xFFDDE3FF),
    secondaryContainer = Color(0xFF2A3563),
    onSecondaryContainer = Color(0xFFDDE3FF),
    tertiary = Color(0xFFFFD48A),
    onTertiary = Color(0xFF3A2600),
    tertiaryContainer = Color(0xFF3B2B0C),
    onTertiaryContainer = Color(0xFFFFE3B3),
    error = Color(0xFFFFB4AB),
    background = Color(0xFF101218),
    onBackground = Color(0xFFF0F2F7),
    surface = Color(0xFF101218),
    onSurface = Color(0xFFF0F2F7),
    onSurfaceVariant = Color(0xFFB1B8C6),
    surfaceContainerLowest = Color(0xFF1B1E27),
    surfaceContainerLow = Color(0xFF1B1E27),
    surfaceContainer = Color(0xFF1B1E27),
    surfaceContainerHigh = Color(0xFF232732),
    surfaceContainerHighest = Color(0xFF282C37),
    outline = Color(0xFF8C94A4),
    outlineVariant = Color(0xFF2B303C),
)

// 한글이 낱말 중간에서 줄바꿈되지 않게 한다. 휴대폰 언어가 한국어가 아니어도 되도록 글의 언어를 정해 둔다. 지원하지 않는 Android 버전에서는 예전처럼 바뀐다.
private fun TextStyle.byWord() = copy(
    localeList = LocaleList("ko"),
    lineBreak = LineBreak(LineBreak.Strategy.HighQuality, LineBreak.Strictness.Normal, LineBreak.WordBreak.Phrase)
)

private val Type = Typography().run {
    copy(
        displayMedium = displayMedium.byWord(),
        headlineLarge = headlineLarge.byWord(),
        headlineSmall = headlineSmall.byWord(),
        titleLarge = titleLarge.byWord(),
        titleMedium = titleMedium.byWord(),
        titleSmall = titleSmall.byWord(),
        bodyLarge = bodyLarge.byWord(),
        bodyMedium = bodyMedium.byWord(),
        labelLarge = labelLarge.byWord(),
    )
}

@Composable
fun AaNaviTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    typography = Type,
    shapes = Shapes(medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(24.dp)),
    content = content,
)
