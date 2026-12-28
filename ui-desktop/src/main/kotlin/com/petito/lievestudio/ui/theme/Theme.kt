package com.petito.lievestudio.ui.theme

import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Blu del logo Lieve Studio. */
val LieveBlue = Color(0xFF006BFA)
private val LieveBlueDark = Color(0xFF0A84FF)

/** Colori aggiuntivi non coperti da Material 3: esiti, tabella, zona di rilascio. */
@Immutable
data class LieveColors(
    val success: Color,
    val warning: Color,
    val danger: Color,
    val tableHeader: Color,
    val rowDivider: Color,
    val dropZone: Color,
    val dropZoneBorder: Color,
    val newValue: Color,
    val muted: Color,
    val folderBack: Color,
    val folderFront: Color,
)

private val LightExtra = LieveColors(
    success = Color(0xFF2EAD4B),
    warning = Color(0xFFF2A60D),
    danger = Color(0xFFD93025),
    tableHeader = Color(0xFFECECEF),
    rowDivider = Color(0xFFE1E1E6),
    dropZone = Color(0xFFEEF5FF),
    dropZoneBorder = Color(0xFF3B82F6),
    newValue = LieveBlue,
    muted = Color(0xFF6B6B73),
    folderBack = Color(0xFF3FA6EA),
    folderFront = Color(0xFF66C3F6),
)

private val DarkExtra = LieveColors(
    success = Color(0xFF32D158),
    warning = Color(0xFFFFB31A),
    danger = Color(0xFFFF5A4F),
    tableHeader = Color(0xFF2C2C2F),
    rowDivider = Color(0xFF3A3A3E),
    dropZone = Color(0xFF13243D),
    dropZoneBorder = Color(0xFF2F8CFF),
    newValue = Color(0xFF3D9BFF),
    muted = Color(0xFFA1A1A8),
    folderBack = Color(0xFF3FA6EA),
    folderFront = Color(0xFF66C3F6),
)

val LocalLieveColors = staticCompositionLocalOf { LightExtra }

private val LightScheme: ColorScheme = lightColorScheme(
    primary = LieveBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAFF),
    onPrimaryContainer = Color(0xFF00285E),
    secondary = Color(0xFF5B6474),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1C1C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFF2F2F5),
    onSurfaceVariant = Color(0xFF4A4A50),
    surfaceContainer = Color(0xFFF6F6F8),
    surfaceContainerHigh = Color(0xFFEFEFF2),
    surfaceContainerHighest = Color(0xFFE8E8EC),
    surfaceContainerLow = Color(0xFFFAFAFB),
    outline = Color(0xFFC4C4CA),
    outlineVariant = Color(0xFFDCDCE1),
    error = Color(0xFFD93025),
)

/** Tema scuro coerente con Lieve: grigi neutri profondi e blu di sistema. */
private val DarkScheme: ColorScheme = darkColorScheme(
    primary = LieveBlueDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0F3566),
    onPrimaryContainer = Color(0xFFD6E6FF),
    secondary = Color(0xFFAEB4BF),
    background = Color(0xFF1E1E20),
    onBackground = Color(0xFFF2F2F4),
    surface = Color(0xFF1E1E20),
    onSurface = Color(0xFFF2F2F4),
    surfaceVariant = Color(0xFF2A2A2D),
    onSurfaceVariant = Color(0xFFC7C7CC),
    surfaceContainer = Color(0xFF252528),
    surfaceContainerHigh = Color(0xFF2C2C2F),
    surfaceContainerHighest = Color(0xFF333337),
    surfaceContainerLow = Color(0xFF222224),
    outline = Color(0xFF55555B),
    outlineVariant = Color(0xFF3F3F44),
    error = Color(0xFFFF5A4F),
)

/**
 * Scala tipografica compatta ispirata ad Android Studio (New UI): corpo 13, secondario 12,
 * titoli di sezione 15. Nessun testo oltre i 18 sp.
 */
private val LieveTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleLarge = base.titleLarge.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleMedium = base.titleMedium.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        titleSmall = base.titleSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp, letterSpacing = 0.sp),
        bodySmall = base.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
        labelLarge = base.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
        labelMedium = base.labelMedium.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
        // Dialoghi: titolo e testo restano proporzionati alla scala compatta.
        headlineMedium = base.headlineMedium.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        headlineLarge = base.headlineLarge.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    )
}

object LieveTextStyles {
    val appTitle = TextStyle(fontSize = 16.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
    val mono = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
}

/**
 * Token di dimensione condivisi da tutte le schermate (scala a 4 dp). Le schermate non usano
 * valori propri: altezze di controlli, righe e barre vengono solo da qui.
 */
object LieveDimens {
    // Spaziature
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val screenPadding = 16.dp

    // Struttura finestra
    val headerHeight = 32.dp
    val tabBarHeight = 36.dp
    val settingsMenuWidth = 264.dp
    val folderBarMinHeight = 52.dp
    /** Distanza della zona di rilascio dai tab sopra e dai controlli sotto. */
    val folderBarGap = 24.dp
    val controlHeight = 28.dp
    val actionBarHeight = 48.dp

    /** Distanza unica del contenuto (tabelle, avvisi) dai controlli sopra e dai pulsanti sotto. */
    val contentGap = 12.dp
    // La barra delle azioni ha già un margine attorno ai pulsanti: si aggiunge solo quello che manca.
    val actionBarGap = contentGap - (actionBarHeight - controlHeight) / 2

    // Controlli
    val buttonPaddingH = 12.dp
    val iconSmall = 16.dp
    val iconSettings = 18.dp
    val iconStatus = 16.dp

    // Tabelle
    /** Riga del pulsante "+" di Datare, con i suoi margini: negli altri tab resta vuota, così le tabelle partono alla stessa altezza. */
    val addRowHeight = controlHeight + 6.dp
    val tableHeaderHeight = 30.dp
    val rowHeight = 44.dp
    val columnGap = 12.dp
    val thumbWidth = 56.dp
    val thumbHeight = 36.dp

    // Forme
    val radiusSmall = 4.dp
    val radius = 6.dp
}

object LieveShapes {
    val control = RoundedCornerShape(LieveDimens.radius)
    val small = RoundedCornerShape(LieveDimens.radiusSmall)
    val panel = RoundedCornerShape(LieveDimens.radius)
}

@Composable
fun LieveTheme(dark: Boolean, content: @Composable () -> Unit) {
    val extra = if (dark) DarkExtra else LightExtra
    val scrollbar = ScrollbarStyle(
        minimalHeight = 24.dp,
        thickness = 6.dp,
        shape = RoundedCornerShape(4.dp),
        hoverDurationMillis = 300,
        unhoverColor = if (dark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.22f),
        hoverColor = if (dark) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.45f),
    )
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        typography = LieveTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(4.dp),
            small = RoundedCornerShape(6.dp),
            medium = RoundedCornerShape(6.dp),
            large = RoundedCornerShape(8.dp),
            extraLarge = RoundedCornerShape(10.dp),
        ),
    ) {
        // Desktop con mouse: nessun ingrandimento automatico dei bersagli a 48 dp (pensato per il touch).
        CompositionLocalProvider(
            LocalLieveColors provides extra,
            LocalScrollbarStyle provides scrollbar,
            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 0.dp,
            content = content,
        )
    }
}
