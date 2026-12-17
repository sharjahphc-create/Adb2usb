package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class StatusColors(
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val error: Color,
    val errorContainer: Color,
    val info: Color,
    val infoContainer: Color,
    val consoleBackground: Color,
    val consoleHeader: Color,
    val consoleBorder: Color,
    val consoleText: Color,
    val consoleTimestamp: Color,
    val consoleTx: Color,
    val consoleRx: Color,
    val consoleInfo: Color,
    val consoleWarn: Color,
    val consoleError: Color,
)

private val LightStatusColors = StatusColors(
    success = SuccessLight,
    successContainer = SuccessContainerLight,
    warning = WarningLight,
    warningContainer = WarningContainerLight,
    error = ErrorLight,
    errorContainer = ErrorContainerLight,
    info = InfoLight,
    infoContainer = InfoContainerLight,
    consoleBackground = ConsoleBackground,
    consoleHeader = ConsoleHeaderBackground,
    consoleBorder = ConsoleBorder,
    consoleText = ConsoleText,
    consoleTimestamp = ConsoleTimestamp,
    consoleTx = ConsoleTx,
    consoleRx = ConsoleRx,
    consoleInfo = ConsoleInfo,
    consoleWarn = ConsoleWarn,
    consoleError = ConsoleError,
)

private val DarkStatusColors = StatusColors(
    success = SuccessDark,
    successContainer = SuccessContainerDark,
    warning = WarningDark,
    warningContainer = WarningContainerDark,
    error = ErrorDark,
    errorContainer = ErrorContainerDark,
    info = InfoDark,
    infoContainer = InfoContainerDark,
    consoleBackground = ConsoleBackground,
    consoleHeader = ConsoleHeaderBackground,
    consoleBorder = ConsoleBorder,
    consoleText = ConsoleText,
    consoleTimestamp = ConsoleTimestamp,
    consoleTx = ConsoleTx,
    consoleRx = ConsoleRx,
    consoleInfo = ConsoleInfo,
    consoleWarn = ConsoleWarn,
    consoleError = ConsoleError,
)

val LocalStatusColors = staticCompositionLocalOf { DarkStatusColors }

private val LightColorScheme = lightColorScheme(
    primary = TealPrimaryLight,
    onPrimary = TealOnPrimaryLight,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = TealOnContainerLight,
    secondary = SlateSecondaryLight,
    onSecondary = SlateOnSecondaryLight,
    secondaryContainer = SlateContainerLight,
    onSecondaryContainer = SlateOnContainerLight,
    tertiary = InfoLight,
    onTertiary = TealOnPrimaryLight,
    tertiaryContainer = InfoContainerLight,
    background = SurfaceLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceContainerLowLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceContainerLowest = SurfaceContainerLowestLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainer = SurfaceContainerLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    error = ErrorLight,
    errorContainer = ErrorContainerLight,
)

private val DarkColorScheme = darkColorScheme(
    primary = TealPrimaryDark,
    onPrimary = TealOnPrimaryDark,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = TealOnContainerDark,
    secondary = SlateSecondaryDark,
    onSecondary = SlateOnSecondaryDark,
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = SlateOnContainerDark,
    tertiary = InfoDark,
    onTertiary = OnInfoDark,
    tertiaryContainer = InfoContainerDark,
    onTertiaryContainer = OnSurfaceDark,
    background = SurfaceDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceContainerLowDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceContainerLowest = SurfaceContainerLowestDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
)

@Composable
fun DroidBridgeTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val statusColors = if (darkTheme) DarkStatusColors else LightStatusColors

    CompositionLocalProvider(LocalStatusColors provides statusColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DroidBridgeTypography,
            content = content,
        )
    }
}
