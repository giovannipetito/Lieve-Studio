package com.petito.lievestudio.ui.window

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.application.port.ThemePreference
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.FolderStatus
import com.petito.lievestudio.presentation.window.FolderUi
import com.petito.lievestudio.presentation.window.WindowController
import com.petito.lievestudio.presentation.window.WindowUiState
import com.petito.lievestudio.ui.compression.CompressScreen
import com.petito.lievestudio.ui.components.AppBadge
import com.petito.lievestudio.ui.components.FolderGlyph
import com.petito.lievestudio.ui.components.LieveIcons
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.StatusLine
import com.petito.lievestudio.ui.components.dashedBorder
import com.petito.lievestudio.ui.components.fileDropTarget
import com.petito.lievestudio.ui.dates.DatesScreen
import com.petito.lievestudio.ui.numbering.NumberingScreen
import com.petito.lievestudio.ui.theme.LieveTextStyles
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LieveShapes
import com.petito.lievestudio.ui.theme.LocalLieveColors
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.QuietButton
import com.petito.lievestudio.ui.components.SecondaryButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

/**
 * Finestra: testata stabile, tre tab fissi, cartella condivisa, area del tab attivo.
 * La finestra non cambia dimensione al cambio tab: i contenuti scorrono all'interno.
 */
@Composable
fun MainContent(
    window: WindowController,
    numbering: NumberingController,
    dates: DatesController,
    compress: CompressController,
    copyText: (String) -> Unit,
    leadingInset: androidx.compose.ui.unit.Dp,
    /** Doppio clic sulle aree vuote della testata (Mac: ingrandisci/ripristina come la barra del titolo). */
    onHeaderDoubleClick: (() -> Unit)? = null,
    /** Contenitore della testata fornito dalla finestra (es. area trascinabile su Mac). */
    headerContainer: @Composable (@Composable () -> Unit) -> Unit = { it() },
) {
    val state by window.state.collectAsState()
    var hovering by remember { mutableStateOf(false) }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // Testata, tab e cartella accettano il rilascio di una cartella.
                Column(
                    Modifier.fillMaxWidth().fileDropTarget(onHover = { hovering = it }, onDrop = window::dropOnHeader),
                ) {
                    headerContainer { Header(state.theme, window::setTheme, leadingInset, onHeaderDoubleClick) }
                    TabBar(state.tab, window::selectTab)
                    FolderBar(state.folder, hovering, onBrowse = window::browse, copyText = copyText)
                }
                if (state.activeOperation != null) {
                    LinearProgressIndicator(
                        Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = state.activeOperation!! },
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (state.tab) {
                        Tab.NUMBERING -> NumberingScreen(numbering)
                        Tab.DATES -> DatesScreen(dates)
                        Tab.COMPRESS -> CompressScreen(compress)
                    }
                }
            }
            MessageBar(state, window::dismissMessage, Modifier.align(Alignment.BottomCenter).padding(bottom = LieveDimens.actionBarHeight + LieveDimens.s))
        }
    }
    WindowDialogs(state, window)
}

@Composable
private fun Header(
    theme: ThemePreference?,
    onTheme: (ThemePreference) -> Unit,
    leadingInset: androidx.compose.ui.unit.Dp,
    onDoubleClick: (() -> Unit)?,
) {
    Box(
        Modifier.fillMaxWidth().height(LieveDimens.headerHeight)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(if (onDoubleClick != null) Modifier.onEmptyAreaDoubleClick(onDoubleClick) else Modifier),
    ) {
        Row(Modifier.align(Alignment.Center).padding(start = leadingInset), verticalAlignment = Alignment.CenterVertically) {
            AppBadge()
            Spacer(Modifier.width(LieveDimens.s))
            Column {
                Text("Lieve Studio", style = LieveTextStyles.appTitle, modifier = Modifier.semantics { heading() })
                Text("Organizza. Ricorda. Libera.", style = LieveTextStyles.slogan, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val dark = theme == ThemePreference.DARK || (theme == null && androidx.compose.foundation.isSystemInDarkTheme())
        SegmentedControl(
            segments = listOf(
                Segment(ThemePreference.LIGHT, null, LieveIcons.Sun, "Tema chiaro"),
                Segment(ThemePreference.DARK, null, LieveIcons.Moon, "Tema scuro"),
            ),
            selected = if (dark) ThemePreference.DARK else ThemePreference.LIGHT,
            onSelect = onTheme,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = LieveDimens.screenPadding).width(64.dp),
        )
    }
}

/**
 * Doppio clic che non è stato consumato da un controllo figlio (pulsanti, interruttore tema):
 * si osserva il passaggio Main dopo i figli e non si consuma nulla, così il trascinamento
 * della finestra e il rilascio di cartelle continuano a funzionare.
 */
private fun Modifier.onEmptyAreaDoubleClick(onDoubleClick: () -> Unit): Modifier = pointerInput(onDoubleClick) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            if (event.type != PointerEventType.Press || !event.buttons.isPrimaryPressed) continue
            val clicks = (event.nativeEvent as? java.awt.event.MouseEvent)?.clickCount ?: 0
            if (clicks == 2 && event.changes.none { it.isConsumed }) onDoubleClick()
        }
    }
}

@Composable
private fun TabBar(tab: Tab, onSelect: (Tab) -> Unit) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = LieveDimens.screenPadding, vertical = LieveDimens.s),
        contentAlignment = Alignment.Center,
    ) {
        SegmentedControl(
            segments = listOf(
                Segment(Tab.NUMBERING, Tab.NUMBERING.label, LieveIcons.Numbered, "Numera, scorciatoia 1"),
                Segment(Tab.DATES, Tab.DATES.label, LieveIcons.Calendar, "Date e orari, scorciatoia 2"),
                Segment(Tab.COMPRESS, Tab.COMPRESS.label, LieveIcons.Compress, "Comprimi, scorciatoia 3"),
            ),
            selected = tab,
            onSelect = onSelect,
            height = LieveDimens.tabBarHeight,
            iconSize = LieveDimens.iconTab,
            modifier = Modifier.widthIn(max = LieveDimens.tabBarMaxWidth).fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(folder: FolderUi, hovering: Boolean, onBrowse: () -> Unit, copyText: (String) -> Unit) {
    val c = LocalLieveColors.current
    val borderColor = if (hovering) MaterialTheme.colorScheme.primary else c.dropZoneBorder
    Row(
        Modifier
            .padding(horizontal = LieveDimens.screenPadding)
            .fillMaxWidth()
            .heightIn(min = LieveDimens.folderBarMinHeight)
            .clip(LieveShapes.panel)
            .background(if (hovering) MaterialTheme.colorScheme.primaryContainer else c.dropZone)
            .dashedBorder(borderColor, LieveDimens.radius, if (hovering) 2.dp else 1.dp)
            .padding(horizontal = LieveDimens.m, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FolderGlyph(Modifier.size(width = 32.dp, height = 26.dp))
        Spacer(Modifier.width(LieveDimens.m))
        Column(Modifier.weight(1f)) {
            val folderName = folder.name
            if (folderName != null) {
                TooltipArea(
                    tooltip = {
                        Surface(shape = LieveShapes.small, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                            Text(folder.path.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(6.dp))
                        }
                    },
                    tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            folderName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "Cartella $folderName, ${folder.path}" },
                        )
                        IconButton(onClick = { copyText(folder.path.orEmpty()) }, modifier = Modifier.size(22.dp)) {
                            Icon(LieveIcons.Copy, contentDescription = "Copia percorso", modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                Text("Nessuna cartella", style = MaterialTheme.typography.titleLarge)
            }
            val summaryColor = if (folder.status == FolderStatus.FAILED) c.danger else MaterialTheme.colorScheme.onSurfaceVariant
            Text(folder.summary, style = MaterialTheme.typography.bodySmall, color = summaryColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(LieveDimens.m))
        Text(
            "Trascina qui una cartella",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.width(LieveDimens.m))
        SecondaryButton("Sfoglia…", onBrowse)
    }
}

@Composable
private fun MessageBar(state: WindowUiState, onDismiss: (Long) -> Unit, modifier: Modifier) {
    val message = state.message ?: return
    LaunchedEffect(message.id) {
        if (message.kind == MessageKind.INFO || message.kind == MessageKind.SUCCESS) {
            delay(6000)
            onDismiss(message.id)
        }
    }
    Surface(
        modifier = modifier.padding(horizontal = LieveDimens.screenPadding).widthIn(max = 640.dp),
        shape = LieveShapes.panel,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 8.dp,
    ) {
        Row(Modifier.padding(start = LieveDimens.m, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusLine(message.text, message.kind, Modifier.weight(1f, fill = false), maxLines = 4)
            Spacer(Modifier.width(LieveDimens.s))
            IconButton(onClick = { onDismiss(message.id) }, modifier = Modifier.size(24.dp)) {
                Icon(LieveIcons.Close, contentDescription = "Chiudi messaggio", modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun WindowDialogs(state: WindowUiState, window: WindowController) {
    state.pendingFolderChange?.let { pending ->
        AlertDialog(
            onDismissRequest = window::cancelFolderChange,
            title = { Text("Cambiare cartella?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nuova cartella: ${pending.path.fileName}")
                    pending.warnings.forEach { Text("• $it") }
                }
            },
            confirmButton = { PrimaryButton("Cambia cartella", window::confirmFolderChange) },
            dismissButton = { QuietButton("Annulla", window::cancelFolderChange) },
        )
    }
    state.closeRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { if (!req.closing) window.keepWaiting() },
            title = { Text("Operazione in corso") },
            text = {
                Text(
                    if (req.closing) "Chiusura in attesa del termine sicuro: ${req.operationLabel.lowercase()}…"
                    else "${req.operationLabel}. Puoi attendere la fine oppure " +
                        (if (req.cancellable) "annullare in modo sicuro e chiudere." else "chiudere automaticamente al termine."),
                )
            },
            confirmButton = {
                if (!req.closing) {
                    PrimaryButton(
                        if (req.cancellable) "Annulla e chiudi" else "Chiudi al termine",
                        { if (req.cancellable) window.cancelAndClose() else window.closeWhenDone() },
                    )
                }
            },
            dismissButton = { if (!req.closing) QuietButton("Attendi", window::keepWaiting) },
        )
    }
    state.recovery?.let { rec ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Rinomina interrotta") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ripristino incompleto. Alcuni file hanno ancora nomi temporanei. Prima di altre modifiche puoi riportarli ai nomi di partenza.")
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        rec.lines.forEach { Text(it, style = LieveTextStyles.mono) }
                    }
                }
            },
            confirmButton = {
                PrimaryButton("Ripristina nomi originali", window::recoverAll, enabled = !rec.running)
            },
            dismissButton = { QuietButton("Più tardi", window::postponeRecovery, enabled = !rec.running) },
        )
    }
    if (state.missingTools.isNotEmpty()) {
        var shown by remember { mutableStateOf(true) }
        if (shown) {
            AlertDialog(
                onDismissRequest = { shown = false },
                title = { Text("Strumenti non disponibili") },
                text = {
                    Text(
                        "${state.missingTools.joinToString(", ")} non " +
                            (if (state.missingTools.size == 1) "è disponibile" else "sono disponibili") +
                            " in questa installazione. Le funzioni che li usano sono disattivate; le altre restano utilizzabili.",
                    )
                },
                confirmButton = { PrimaryButton("Ho capito", { shown = false }) },
            )
        }
    }
}
