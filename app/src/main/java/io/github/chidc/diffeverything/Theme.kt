package io.github.chidc.diffeverything

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.os.Build
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat

private fun ColorScheme.withBlueAccents() = copy(
    primaryFixed = Color(0xffC6E7FF), primaryFixedDim = Color(0xff89D2FF),
    onPrimaryFixed = Color(0xff001F32), onPrimaryFixedVariant = Color(0xff004B73),
    secondaryFixed = Color(0xffDCEBF2), secondaryFixedDim = Color(0xffB2CCDC),
    onSecondaryFixed = Color(0xff0B202B), onSecondaryFixedVariant = Color(0xff2B4351),
    tertiaryFixed = Color(0xffABEBFF), tertiaryFixedDim = Color(0xff6AD8FF),
    onTertiaryFixed = Color(0xff001F29), onTertiaryFixedVariant = Color(0xff005166),
)

private val Day = lightColorScheme(
    primary = Color(0xff00669D), onPrimary = Color.White,
    primaryContainer = Color(0xffC6E7FF), onPrimaryContainer = Color(0xff003F65),
    secondary = Color(0xff455F70), onSecondary = Color.White,
    secondaryContainer = Color(0xffDCEBF2), onSecondaryContainer = Color(0xff233F50),
    tertiary = Color(0xff00769D), onTertiary = Color.White,
    tertiaryContainer = Color(0xffABEBFF), onTertiaryContainer = Color(0xff004156),
    error = Color(0xffB51E39), errorContainer = Color(0xffFFDAD8), onErrorContainer = Color(0xff78031D),
    background = Color(0xffF5FAFF), onBackground = Color(0xff111D26),
    surface = Color(0xffF5FAFF), onSurface = Color(0xff111D26),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xffEDF5FB),
    surfaceContainer = Color(0xffE6F0F6), surfaceContainerHigh = Color(0xffDDEBF4),
    surfaceContainerHighest = Color(0xffD8E5ED), surfaceVariant = Color(0xffDEEBF2),
    onSurfaceVariant = Color(0xff455A66), outline = Color(0xff687F8D), outlineVariant = Color(0xffB9CCD6),
    inverseSurface = Color(0xff24343D), inverseOnSurface = Color(0xffEEF6FC), inversePrimary = Color(0xff91D4FF),
    surfaceTint = Color(0xff00669D), surfaceBright = Color.White, surfaceDim = Color(0xffD4E1E9),
).withBlueAccents()
private val Night = darkColorScheme(
    primary = Color(0xff89D2FF), onPrimary = Color(0xff003452),
    primaryContainer = Color(0xff004B73), onPrimaryContainer = Color(0xffD5EFFF),
    secondary = Color(0xffB2CCDC), onSecondary = Color(0xff213946),
    secondaryContainer = Color(0xff2B4351), onSecondaryContainer = Color(0xffD0EBFB),
    tertiary = Color(0xff6AD8FF), onTertiary = Color(0xff003747),
    tertiaryContainer = Color(0xff005166), onTertiaryContainer = Color(0xffB1EFFF),
    error = Color(0xffFFB2BA), errorContainer = Color(0xff881334), onErrorContainer = Color(0xffFFDBE2),
    background = Color(0xff0C151B), onBackground = Color(0xffDEEAF1),
    surface = Color(0xff0C151B), onSurface = Color(0xffE0ECF4),
    surfaceContainerLowest = Color(0xff111E26), surfaceContainerLow = Color(0xff17242D),
    surfaceContainer = Color(0xff1D2D37), surfaceContainerHigh = Color(0xff253642),
    surfaceContainerHighest = Color(0xff304450), surfaceVariant = Color(0xff394C57),
    onSurfaceVariant = Color(0xffBAD1DF), outline = Color(0xff859EA9), outlineVariant = Color(0xff3A505B),
    surfaceTint = Color(0xff89D2FF), surfaceDim = Color(0xff0C151B), surfaceBright = Color(0xff314451),
    inverseSurface = Color(0xffDEEAF1), inverseOnSurface = Color(0xff24343D), inversePrimary = Color(0xff00669D),
).withBlueAccents()
val c: ColorScheme @Composable get() = MaterialTheme.colorScheme
val type: Typography @Composable get() = MaterialTheme.typography
val movement: MotionScheme @Composable get() = MaterialTheme.motionScheme
val LocalDark = staticCompositionLocalOf { false }
val LocalMotion = staticCompositionLocalOf { true }
val panel: Color @Composable get() = if (LocalDark.current) c.surfaceContainerLow else c.surfaceContainerLowest
val isDark @Composable get() = LocalDark.current
val addition @Composable get() = if (isDark) Color(0xff77E1BD) else Color(0xff006D50)
val warm @Composable get() = if (isDark) Color(0xffFFB67E) else Color(0xff8C4703)
val warmBg @Composable get() = if (isDark) Color(0xff573014) else Color(0xffFFE1C7)
val cardShape = RoundedCornerShape(26.dp)
val listShape = RoundedCornerShape(20.dp)
val mono = FontFamily.Monospace

@Composable
fun DiffTheme(vm: DiffModel, content: @Composable () -> Unit) {
    val dark = when (vm.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    val activity = LocalHost.current
    val palette = remember(dark, vm.dynamic, androidx.compose.ui.platform.LocalConfiguration.current) {
        if (vm.dynamic && Build.VERSION.SDK_INT >= 31) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else if (dark) Night else Day
    }
    val font = remember {
        Typography().let { t -> Typography(
            headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold,letterSpacing = (-0.7).sp),
            headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold,letterSpacing = (-0.5).sp),
            headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
            titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold,letterSpacing = 0.sp),
            titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            bodyMedium = t.bodyMedium.copy(letterSpacing = 0.sp),
            bodySmall = t.bodySmall.copy(letterSpacing = 0.sp),
            labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        ) }
    }
    SideEffect {
        WindowCompat.getInsetsController(activity.window,activity.window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    CompositionLocalProvider(LocalDark provides dark, LocalMotion provides vm.motion) {
        MaterialExpressiveTheme(colorScheme = palette, motionScheme = if (vm.motion) MotionScheme.expressive()
            else MotionScheme.standard(), typography = font, content = content)
    }
}

@Composable fun stateColor(entry: Entry) = when {
    entry.uncertain -> warm
    entry.status == "equal" || entry.status == "done" || entry.status == "synced" -> c.tertiary
    entry.status == "conflict" || entry.status == "error" -> c.error
    else -> c.primary
}
@Composable fun changeColor(kind: Change): Color = when(kind) {
    Change.ADDED -> addition
    Change.REMOVED -> c.error
    Change.DOWNGRADE -> warm
    Change.UPGRADE -> c.primary
    Change.MODIFIED -> c.tertiary
    Change.INCOMPLETE -> warm
    Change.SAME -> c.onSurfaceVariant
}
@Composable fun tone(color: Color) = lerp(panel, color, if (isDark) .19f else .105f)
fun taskIcon(task: Task): Int = when(task) {
    Task.DIFF -> R.drawable.ic_difference
    Task.IMAGE -> R.drawable.ic_compare
    Task.OCR -> R.drawable.ic_document_scanner
    Task.VISUAL -> R.drawable.ic_picture_as_pdf
    Task.MERGE -> R.drawable.ic_call_merge
    Task.PATCH -> R.drawable.ic_extension
    Task.APPLY -> R.drawable.ic_file_open
    Task.SYNC -> R.drawable.ic_sync
    Task.GIT -> R.drawable.ic_account_tree
    Task.BENCH -> R.drawable.ic_speed
}
fun originIcon(origin: Origin) = when(origin) {
    Origin.APP -> R.drawable.ic_apps
    Origin.ARCHIVED -> R.drawable.ic_inventory_2
    Origin.FILE -> R.drawable.ic_description
    Origin.TEXT -> R.drawable.ic_edit_note
    Origin.TREE -> R.drawable.ic_folder
    Origin.LINK -> R.drawable.ic_link
    Origin.EXAMPLE -> R.drawable.ic_science
}
