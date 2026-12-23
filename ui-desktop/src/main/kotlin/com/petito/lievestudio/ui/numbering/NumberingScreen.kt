package com.petito.lievestudio.ui.numbering

import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.components.tr
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.numbering.StartOrder
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.numbering.NumberingRowUi
import com.petito.lievestudio.presentation.numbering.NumberingUiState
import com.petito.lievestudio.presentation.numbering.StatusKind
import com.petito.lievestudio.presentation.numbering.label
import com.petito.lievestudio.ui.components.ButtonGap
import com.petito.lievestudio.ui.components.EmptyHint
import com.petito.lievestudio.ui.components.FieldLabel
import com.petito.lievestudio.ui.components.LieveIcons
import com.petito.lievestudio.ui.components.MediaThumbnail
import com.petito.lievestudio.ui.components.MenuItem
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.QuietButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.SelectField
import com.petito.lievestudio.ui.components.StatusLine
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.TableFrame
import com.petito.lievestudio.ui.components.TableHeaderCell
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LocalLieveColors

/** Colonne della tabella: numero, nome attuale (con miniatura), nuovo nome. */
private val NumberWidth = 40.dp
private val ScrollbarSpace = 8.dp

/** Durata dello spostamento delle righe che fanno posto a quella trascinata. */
private const val ROW_SHIFT_MS = 160

@Composable
fun NumberingScreen(controller: NumberingController) {
    val state by controller.state.collectAsState()
    TabScaffold(
        title = tr("Rinomina i file", "Rename files"),
        trailing = { OrderControls(state, controller) },
        status = {
            if (state.hasFolder) {
                val kind = when (state.statusKind) {
                    StatusKind.OK -> MessageKind.SUCCESS
                    StatusKind.WARNING -> MessageKind.WARNING
                    StatusKind.ERROR -> MessageKind.ERROR
                    StatusKind.INFO -> MessageKind.INFO
                }
                StatusLine(if (state.running) tr("Rinomina in corso…", "Renaming…") else state.status.localized(), kind)
            }
        },
        actions = {
            SecondaryButton(tr("Annulla rinomina", "Undo rename"), controller::requestUndo, enabled = state.canUndo && !state.running)
            ButtonGap()
            PrimaryButton(state.renameLabel.localized(), controller::requestRename, enabled = state.canRename && !state.running)
        },
    ) {
        Text(
            if (state.loadingOrder) tr("Lettura delle date di acquisizione…", "Reading capture dates…") else tr("Trascina le righe per correggere l'ordine prima di rinominare.", "Drag the rows to adjust the order before renaming."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = LieveDimens.s),
        )
        state.warnings.forEach { w -> StatusLine(w.localized(), MessageKind.WARNING, Modifier.padding(bottom = LieveDimens.xs)) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (!state.hasFolder) {
                EmptyHint(tr("Trascina una cartella sulla testata o usa Sfoglia… per iniziare.", "Drop a folder on the header or use Browse… to start."))
            } else {
                NumberingTable(state, controller)
            }
        }
    }
    Dialogs(state, controller)
}

@Composable
private fun OrderControls(state: NumberingUiState, controller: NumberingController) {
    var expanded by remember { mutableStateOf(false) }
    FieldLabel(tr("Ordine di partenza", "Starting order"))
    Spacer(Modifier.width(LieveDimens.s))
    Box {
        SelectField(
            text = state.order.label.localized(),
            onClick = { expanded = true },
            accessibleLabel = tr("Ordine di partenza", "Starting order") + ": " + state.order.label.localized(),
            enabled = state.hasFolder && !state.running,
            modifier = Modifier.width(200.dp),
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            StartOrder.entries.forEach { o ->
                MenuItem(onClick = { expanded = false; controller.selectOrder(o) }) { Text(o.label.localized(), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
    ButtonGap()
    SecondaryButton(
        tr("Inverti ordine", "Reverse order"), controller::invert,
        enabled = state.hasFolder && state.rows.size > 1 && !state.running,
        icon = LieveIcons.SwapVert,
    )
}

@Composable
private fun NumberingTable(state: NumberingUiState, controller: NumberingController) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reorder = remember(controller, listState) {
        RowReorder(listState, { controller.state.value.rows.map { it.id } }, controller::move, scope)
    }
    LaunchedEffect(reorder.dragging) { if (reorder.dragging) reorder.autoScroll() }
    // La lista seguirebbe la prima riga visibile quando cambia posto: durante il trascinamento resta ferma.
    remember(state.rows) {
        Snapshot.withoutReadObservation {
            if (reorder.dragging) listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
    }

    TableFrame(
        modifier = Modifier.fillMaxSize(),
        header = {
            TableHeaderCell(tr("N.", "No."), Modifier.width(NumberWidth))
            TableHeaderCell(tr("Nome attuale", "Current name"), Modifier.weight(1.3f))
            TableHeaderCell(tr("Nuovo nome", "New name"), Modifier.weight(1f))
            Spacer(Modifier.width(ScrollbarSpace))
        },
    ) {
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = ScrollbarSpace).reorderRows(reorder, !state.running)) {
                items(state.rows, key = { it.id.value }) { row ->
                    val lifted = reorder.liftedId == row.id
                    NumberingRow(
                        row = row,
                        enabled = !state.running,
                        highlight = reorder.liftedId == null,
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = if (reorder.liftedId != null && !lifted) tween(ROW_SHIFT_MS) else null,
                                fadeOutSpec = null,
                            )
                            .alpha(if (lifted) 0f else 1f),
                        onMoveUp = { controller.moveUp(row.id) },
                        onMoveDown = { controller.moveDown(row.id) },
                    )
                }
            }
            // La riga presa sta sempre sopra le altre e segue il cursore.
            state.rows.firstOrNull { it.id == reorder.liftedId }?.let { row ->
                Column(
                    Modifier.padding(end = ScrollbarSpace)
                        .graphicsLayer { translationY = reorder.top; shadowElevation = 8.dp.toPx() }
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    RowContent(row)
                    HorizontalDivider(color = MaterialTheme.colorScheme.primary)
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
        }
    }
}

/**
 * Riga della lista: si trascina da qualunque punto; da tastiera si sposta con le frecce.
 * Al passaggio del cursore, o con il focus, la linea inferiore diventa blu come nella riga trascinata.
 */
@Composable
private fun NumberingRow(
    row: NumberingRowUi,
    enabled: Boolean,
    highlight: Boolean,
    modifier: Modifier,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val moveUpLabel = tr("Sposta su", "Move up")
    val moveDownLabel = tr("Sposta giù", "Move down")
    val moveDescription = tr("Sposta ${row.currentName}: usa le frecce su e giù", "Move ${row.currentName}: use the up and down arrows")
    Column(modifier) {
        ContextMenuArea(items = {
            if (enabled) listOf(ContextMenuItem(moveUpLabel, onMoveUp), ContextMenuItem(moveDownLabel, onMoveDown)) else emptyList()
        }) {
            RowContent(
                row,
                Modifier.hoverable(interaction)
                    .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .onKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown || !enabled) return@onKeyEvent false
                        when (ev.key) {
                            Key.DirectionUp -> { onMoveUp(); true }
                            Key.DirectionDown -> { onMoveDown(); true }
                            else -> false
                        }
                    }
                    .focusable(enabled, interaction)
                    .semantics { contentDescription = moveDescription },
            )
        }
        val active = enabled && highlight && (hovered || focused)
        HorizontalDivider(color = if (active) MaterialTheme.colorScheme.primary else LocalLieveColors.current.rowDivider)
    }
}

/** Contenuto comune alla riga in lista e a quella trascinata. */
@Composable
private fun RowContent(row: NumberingRowUi, modifier: Modifier = Modifier) {
    val c = LocalLieveColors.current
    Row(
        modifier.fillMaxWidth().height(LieveDimens.rowHeight)
            .background(if (row.conflict) c.danger.copy(alpha = 0.10f) else Color.Transparent)
            .padding(horizontal = LieveDimens.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.position.toString(), Modifier.width(NumberWidth),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
        )
        Row(Modifier.weight(1.3f), verticalAlignment = Alignment.CenterVertically) {
            MediaThumbnail(row.thumbnailKey, row.path, row.kind, Modifier.size(LieveDimens.thumbWidth, LieveDimens.thumbHeight))
            Spacer(Modifier.width(LieveDimens.m))
            Column(Modifier.weight(1f)) {
                Text(row.currentName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val tags = buildList {
                    if (row.compressedCopy) add(tr("Copia compressa", "Compressed copy"))
                    if (row.missingSortKey) add(tr("Data mancante", "Missing date"))
                }
                if (tags.isNotEmpty()) {
                    Text(tags.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.warning)
                }
            }
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.newName,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (row.changes) FontWeight.SemiBold else FontWeight.Normal),
                color = when {
                    !row.changes -> MaterialTheme.colorScheme.onSurfaceVariant
                    row.conflict -> c.danger
                    else -> c.newValue
                },
                modifier = Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (row.conflict) Icon(LieveIcons.Error, tr("Conflitto di nome", "Name conflict"), tint = c.danger, modifier = Modifier.size(LieveDimens.iconSmall))
        }
    }
}

@Composable
private fun Dialogs(state: NumberingUiState, controller: NumberingController) {
    state.confirm?.let { c ->
        AlertDialog(
            onDismissRequest = controller::cancelDialogs,
            title = { Text(tr("Rinominare ", "Rename ") + Format.files(c.changed).localized() + "?") },
            text = {
                Column {
                    Text(tr("Cartella", "Folder") + ": ${c.folderName}")
                    Text(tr("Ordine", "Order") + ": " + c.orderLabel.localized())
                    Text(tr("File modificati: ${c.changed} · invariati: ${c.unchanged}", "Files changed: ${c.changed} · unchanged: ${c.unchanged}"))
                    Spacer(Modifier.height(LieveDimens.s))
                    Text(
                        tr(
                            "I contenuti e le estensioni non cambiano. Potrai ripristinare i nomi originali finché non cambi cartella o chiudi l'app.",
                            "Contents and extensions do not change. You can restore the original names until you change folder or quit the app.",
                        ),
                    )
                }
            },
            confirmButton = { PrimaryButton(tr("Rinomina ", "Rename ") + Format.files(c.changed).localized(), controller::confirmRename) },
            dismissButton = { QuietButton(tr("Annulla", "Cancel"), controller::cancelDialogs) },
        )
    }
    state.undoConfirm?.let { n ->
        AlertDialog(
            onDismissRequest = controller::cancelDialogs,
            title = { Text(tr("Annullare la rinomina?", "Undo the rename?")) },
            text = { Text(
                    tr("I nomi originali di ", "The original names of ") + Format.files(n).localized() + tr(
                        " verranno ripristinati, insieme all'ordine iniziale. Date e compressioni non vengono annullate.",
                        " will be restored, along with the initial order. Dates and compressions are not undone.",
                    ),
                ) },
            confirmButton = { PrimaryButton(tr("Ripristina nomi", "Restore names"), controller::confirmUndo) },
            dismissButton = { QuietButton(tr("Annulla", "Cancel"), controller::cancelDialogs) },
        )
    }
    state.pendingOrder?.let { order ->
        AlertDialog(
            onDismissRequest = controller::cancelOrderChange,
            title = { Text(tr("Applicare l'ordine ", "Apply the order ") + "\"" + order.label.localized() + "\"?") },
            text = { Text(tr("Le correzioni manuali dell'ordine andranno perse.", "Your manual changes to the order will be lost.")) },
            confirmButton = { PrimaryButton(tr("Applica ordine", "Apply order"), controller::confirmOrderChange) },
            dismissButton = { QuietButton(tr("Mantieni correzioni", "Keep my changes"), controller::cancelOrderChange) },
        )
    }
}
