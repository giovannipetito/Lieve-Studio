package com.petito.lievestudio.ui.window

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.CompositionLocalProvider
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.components.tr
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
import com.petito.lievestudio.ui.components.FolderGlyph
import com.petito.lievestudio.ui.components.LieveIcons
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

    CompositionLocalProvider(LocalLanguage provides state.language) {
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize()) {
                    // Testata, tab e cartella accettano il rilascio di una cartella.
                    Column(
                        Modifier.fillMaxWidth().fileDropTarget(onHover = { hovering = it }, onDrop = window::dropOnHeader),
                    ) {
                        headerContainer { Header(state, window::setTheme, window::setLanguage, leadingInset, onHeaderDoubleClick) }
                        TabBar(state.tab, window::selectTab)
                        FolderBar(state.folder, hovering, onBrowse = window::browse, copyText = copyText)
                    }
                    // Distanza dalla zona di rilascio; ospita l'avanzamento senza spostare il contenuto.
                    Box(Modifier.fillMaxWidth().height(LieveDimens.folderBarGap), contentAlignment = Alignment.Center) {
                        state.activeOperation?.localized()?.let { operation ->
                            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = operation })
                        }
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
}

@Composable
private fun Header(
    state: WindowUiState,
    onTheme: (ThemePreference) -> Unit,
    onLanguage: (Language) -> Unit,
    leadingInset: androidx.compose.ui.unit.Dp,
    onDoubleClick: (() -> Unit)?,
) {
    Box(
        Modifier.fillMaxWidth().height(LieveDimens.headerHeight)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .then(if (onDoubleClick != null) Modifier.onEmptyAreaDoubleClick(onDoubleClick) else Modifier),
    ) {
        Column(Modifier.align(Alignment.Center).padding(start = leadingInset), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Lieve Studio", style = LieveTextStyles.appTitle, modifier = Modifier.semantics { heading() })
            Text(
                tr("Organizza. Ricorda. Riduci.", "Organize. Remember. Reduce."),
                style = LieveTextStyles.slogan, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = LieveDimens.screenPadding)) {
            SettingsMenu(state.theme, onTheme, state.language, onLanguage)
        }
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

/** Tab attaccati alla testata, a tutta larghezza e di pari misura. */
@Composable
private fun TabBar(tab: Tab, onSelect: (Tab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tabs = listOf(Tab.NUMBERING to LieveIcons.Numbered, Tab.DATES to LieveIcons.Calendar, Tab.COMPRESS to LieveIcons.Compress)
    Row(Modifier.fillMaxWidth().height(LieveDimens.tabBarHeight).background(colors.outlineVariant).selectableGroup()) {
        tabs.forEachIndexed { index, (value, icon) ->
            val selected = value == tab
            val label = value.label.localized()
            val description = label + tr(", scorciatoia ", ", shortcut ") + (index + 1)
            // Lo sfondo della barra affiora come linea sopra, sotto e tra due tab non attivi.
            if (index > 0 && !selected && tabs[index - 1].first != tab) Spacer(Modifier.width(1.dp))
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .padding(vertical = if (selected) 0.dp else 1.dp)
                    .background(if (selected) colors.primary else colors.surfaceContainer)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(value) })
                    .semantics { contentDescription = description },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val content = if (selected) colors.onPrimary else colors.onSurface
                Icon(icon, null, tint = content, modifier = Modifier.size(LieveDimens.iconTab))
                Spacer(Modifier.width(LieveDimens.s))
                Text(label, color = content, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(folder: FolderUi, hovering: Boolean, onBrowse: () -> Unit, copyText: (String) -> Unit) {
    val c = LocalLieveColors.current
    val borderColor = if (hovering) MaterialTheme.colorScheme.primary else c.dropZoneBorder
    Row(
        Modifier
            .padding(start = LieveDimens.screenPadding, end = LieveDimens.screenPadding, top = LieveDimens.l)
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
                    val folderDescription = tr("Cartella", "Folder") + " $folderName, ${folder.path}"
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            folderName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = folderDescription },
                        )
                        IconButton(onClick = { copyText(folder.path.orEmpty()) }, modifier = Modifier.size(22.dp)) {
                            Icon(LieveIcons.Copy, contentDescription = tr("Copia percorso", "Copy path"), modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                Text(tr("Nessuna cartella", "No folder"), style = MaterialTheme.typography.titleLarge)
            }
            val summaryColor = if (folder.status == FolderStatus.FAILED) c.danger else MaterialTheme.colorScheme.onSurfaceVariant
            Text(folder.summary.localized(), style = MaterialTheme.typography.bodySmall, color = summaryColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(LieveDimens.m))
        Text(
            tr("Trascina qui una cartella", "Drop a folder here"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.width(LieveDimens.m))
        SecondaryButton(tr("Sfoglia…", "Browse…"), onBrowse)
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
            StatusLine(message.text.localized(), message.kind, Modifier.weight(1f, fill = false), maxLines = 4)
            Spacer(Modifier.width(LieveDimens.s))
            IconButton(onClick = { onDismiss(message.id) }, modifier = Modifier.size(24.dp)) {
                Icon(LieveIcons.Close, contentDescription = tr("Chiudi messaggio", "Close message"), modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun WindowDialogs(state: WindowUiState, window: WindowController) {
    state.pendingFolderChange?.let { pending ->
        AlertDialog(
            onDismissRequest = window::cancelFolderChange,
            title = { Text(tr("Cambiare cartella?", "Change folder?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Nuova cartella", "New folder") + ": ${pending.path.fileName}")
                    pending.warnings.forEach { Text("• " + it.localized()) }
                }
            },
            confirmButton = { PrimaryButton(tr("Cambia cartella", "Change folder"), window::confirmFolderChange) },
            dismissButton = { QuietButton(tr("Annulla", "Cancel"), window::cancelFolderChange) },
        )
    }
    state.closeRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { if (!req.closing) window.keepWaiting() },
            title = { Text(tr("Operazione in corso", "Operation in progress")) },
            text = {
                val operation = req.operationLabel.localized()
                Text(
                    when {
                        req.closing -> tr("Chiusura in attesa del termine sicuro: ", "Waiting to close safely: ") + operation.lowercase() + "…"
                        req.cancellable -> "$operation. " + tr(
                            "Puoi attendere la fine oppure annullare in modo sicuro e chiudere.",
                            "You can wait for it to finish, or cancel safely and close.",
                        )
                        else -> "$operation. " + tr(
                            "Puoi attendere la fine oppure chiudere automaticamente al termine.",
                            "You can wait for it to finish, or close automatically when done.",
                        )
                    },
                )
            },
            confirmButton = {
                if (!req.closing) {
                    PrimaryButton(
                        if (req.cancellable) tr("Annulla e chiudi", "Cancel and close") else tr("Chiudi al termine", "Close when done"),
                        { if (req.cancellable) window.cancelAndClose() else window.closeWhenDone() },
                    )
                }
            },
            dismissButton = { if (!req.closing) QuietButton(tr("Attendi", "Wait"), window::keepWaiting) },
        )
    }
    state.recovery?.let { rec ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("Rinomina interrotta", "Interrupted rename")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        tr(
                            "Ripristino incompleto. Alcuni file hanno ancora nomi temporanei. Prima di altre modifiche puoi riportarli ai nomi di partenza.",
                            "Recovery incomplete. Some files still have temporary names. Before making other changes you can restore their starting names.",
                        ),
                    )
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        rec.lines.forEach { Text(it, style = LieveTextStyles.mono) }
                    }
                }
            },
            confirmButton = {
                PrimaryButton(tr("Ripristina nomi originali", "Restore original names"), window::recoverAll, enabled = !rec.running)
            },
            dismissButton = { QuietButton(tr("Più tardi", "Later"), window::postponeRecovery, enabled = !rec.running) },
        )
    }
    if (state.missingTools.isNotEmpty()) {
        var shown by remember { mutableStateOf(true) }
        if (shown) {
            AlertDialog(
                onDismissRequest = { shown = false },
                title = { Text(tr("Strumenti non disponibili", "Tools not available")) },
                text = {
                    Text(
                        state.missingTools.joinToString(", ") +
                            (if (state.missingTools.size == 1) tr(" non è disponibile", " is not available") else tr(" non sono disponibili", " are not available")) +
                            tr(
                                " in questa installazione. Le funzioni che li usano sono disattivate; le altre restano utilizzabili.",
                                " in this installation. Features that use them are turned off; the others still work.",
                            ),
                    )
                },
                confirmButton = { PrimaryButton(tr("Ho capito", "Got it"), { shown = false }) },
            )
        }
    }
}
