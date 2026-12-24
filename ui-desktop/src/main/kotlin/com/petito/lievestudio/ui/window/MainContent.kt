package com.petito.lievestudio.ui.window

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.CompositionLocalProvider
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.strings.Strings
import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.localized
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
import com.petito.lievestudio.ui.components.HintArea
import com.petito.lievestudio.ui.components.SquareIconButton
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
                        TabBar(state, window::selectTab)
                        FolderBar(state.folder, hovering, state.canRefresh, onBrowse = window::browse, onRefresh = window::refresh, onOpen = window::openInFileManager)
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
        Text(
            "Lieve Studio", style = LieveTextStyles.appTitle,
            modifier = Modifier.align(Alignment.Center).padding(start = leadingInset).semantics { heading() },
        )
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
private fun TabBar(state: WindowUiState, onSelect: (Tab) -> Unit) {
    val tab = state.tab
    val colors = MaterialTheme.colorScheme
    val tabs = Tab.entries
    Row(Modifier.fillMaxWidth().height(LieveDimens.tabBarHeight).background(colors.outlineVariant).selectableGroup()) {
        tabs.forEachIndexed { index, value ->
            val selected = value == tab
            val label = value.label.localized()
            val description = Strings.tab_description(label, index + 1).localized()
            // Lo sfondo della barra affiora come linea sopra, sotto e tra due tab non attivi.
            if (index > 0 && !selected && tabs[index - 1] != tab) Spacer(Modifier.width(1.dp))
            val enabled = state.tabEnabled(value)
            val content = @Composable {
                Box(
                    Modifier.fillMaxSize()
                        .padding(vertical = if (selected) 0.dp else 1.dp)
                        .background(if (selected) colors.primary else colors.surfaceContainer)
                        .selectable(selected = selected, enabled = enabled, role = Role.Tab, onClick = { onSelect(value) })
                        .semantics { contentDescription = description },
                    contentAlignment = Alignment.Center,
                ) {
                    val color = if (selected) colors.onPrimary else colors.onSurface
                    Text(label, color = if (enabled) color else color.copy(alpha = 0.38f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                }
            }
            val cell = Modifier.weight(1f).fillMaxHeight()
            if (enabled) Box(cell) { content() } else HintArea(Strings.tab_locked_hint.localized(), cell, content)
        }
    }
}

@Composable
private fun FolderBar(folder: FolderUi, hovering: Boolean, canRefresh: Boolean, onBrowse: () -> Unit, onRefresh: () -> Unit, onOpen: () -> Unit) {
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
                val folderDescription = Strings.folder_description(folderName, folder.path).localized()
                val open = Strings.folder_open.localized()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HintArea(folder.path.orEmpty(), Modifier.weight(1f, fill = false)) {
                        Text(
                            folderName, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { contentDescription = folderDescription },
                        )
                    }
                    Spacer(Modifier.width(2.dp))
                    HintArea(open) {
                        IconButton(onClick = onOpen, modifier = Modifier.size(22.dp)) {
                            Icon(LieveIcons.FolderOpen, contentDescription = open, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                Text(Strings.folder_none.localized(), style = MaterialTheme.typography.titleLarge)
            }
            val summaryColor = if (folder.status == FolderStatus.FAILED) c.danger else MaterialTheme.colorScheme.onSurfaceVariant
            Text(folder.summary.localized(), style = MaterialTheme.typography.bodySmall, color = summaryColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(LieveDimens.m))
        Text(
            Strings.folder_drop_here.localized(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.width(LieveDimens.m))
        SecondaryButton(Strings.folder_browse.localized(), onBrowse)
        Spacer(Modifier.width(LieveDimens.s))
        val refresh = Strings.menu_restore_folder.localized()
        HintArea(refresh) { SquareIconButton(LieveIcons.Refresh, refresh, enabled = canRefresh, onClick = onRefresh) }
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
                Icon(LieveIcons.Close, contentDescription = Strings.message_close.localized(), modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun WindowDialogs(state: WindowUiState, window: WindowController) {
    state.closeRequest?.let { req ->
        AlertDialog(
            onDismissRequest = { if (!req.closing) window.keepWaiting() },
            title = { Text(Strings.close_title.localized()) },
            text = {
                val operation = req.operationLabel.localized()
                Text(
                    when {
                        req.closing -> Strings.close_waiting(operation.lowercase()).localized()
                        req.cancellable -> "$operation. " + Strings.close_text_cancellable.localized()
                        else -> "$operation. " + Strings.close_text_wait.localized()
                    },
                )
            },
            confirmButton = {
                if (!req.closing) {
                    PrimaryButton(
                        if (req.cancellable) Strings.close_cancel_and_close.localized() else Strings.close_when_done.localized(),
                        { if (req.cancellable) window.cancelAndClose() else window.closeWhenDone() },
                    )
                }
            },
            dismissButton = { if (!req.closing) QuietButton(Strings.close_wait.localized(), window::keepWaiting) },
        )
    }
    state.recovery?.let { rec ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(Strings.recovery_title.localized()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        Strings.recovery_text.localized(),
                    )
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                        rec.lines.forEach { Text(it, style = LieveTextStyles.mono) }
                    }
                }
            },
            confirmButton = {
                PrimaryButton(Strings.recovery_confirm.localized(), window::recoverAll, enabled = !rec.running)
            },
            dismissButton = { QuietButton(Strings.recovery_later.localized(), window::postponeRecovery, enabled = !rec.running) },
        )
    }
    if (state.missingTools.isNotEmpty()) {
        var shown by remember { mutableStateOf(true) }
        if (shown) {
            AlertDialog(
                onDismissRequest = { shown = false },
                title = { Text(Strings.tools_missing_title.localized()) },
                text = {
                    Text(
                        state.missingTools.joinToString(", ").let { names ->
                            if (state.missingTools.size == 1) {
                                Strings.tools_missing_text_one(names).localized()
                            } else {
                                Strings.tools_missing_text_other(names).localized()
                            }
                        },
                    )
                },
                confirmButton = { PrimaryButton(Strings.tools_missing_ok.localized(), { shown = false }) },
            )
        }
    }
}
