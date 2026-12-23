package com.petito.lievestudio.ui.dates

import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.localized
import com.petito.lievestudio.ui.components.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.dates.DateRowUi
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.dates.DatesUiState
import com.petito.lievestudio.ui.components.ButtonGap
import com.petito.lievestudio.ui.components.EmptyHint
import com.petito.lievestudio.ui.components.FieldLabel
import com.petito.lievestudio.ui.components.LieveIcons
import com.petito.lievestudio.ui.components.MediaThumbnail
import com.petito.lievestudio.ui.components.NoFolderHint
import com.petito.lievestudio.ui.components.Panel
import com.petito.lievestudio.ui.components.PrimaryButton
import com.petito.lievestudio.ui.components.QuietButton
import com.petito.lievestudio.ui.components.SecondaryButton
import com.petito.lievestudio.ui.components.Segment
import com.petito.lievestudio.ui.components.SegmentedControl
import com.petito.lievestudio.ui.components.SquareIconButton
import com.petito.lievestudio.ui.components.StatusLine
import com.petito.lievestudio.ui.components.StepperField
import com.petito.lievestudio.ui.components.TabScaffold
import com.petito.lievestudio.ui.components.TableFrame
import com.petito.lievestudio.ui.components.TableHeaderCell
import com.petito.lievestudio.ui.theme.LieveDimens
import com.petito.lievestudio.ui.theme.LocalLieveColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Colonne del modulo: le etichette usano gli stessi pesi dei campi, quindi restano allineate. */
private const val W_DATE = 1.25f
private const val W_TIME = 1f
private const val W_FROM = 0.75f
private const val W_TO = 0.75f
private val FieldGap = 8.dp
private val RemoveColumn = LieveDimens.controlHeight

@Composable
fun DatesScreen(controller: DatesController) {
    val state by controller.state.collectAsState()
    var pickerFor by remember { mutableStateOf<Long?>(null) }
    var timePickerFor by remember { mutableStateOf<Long?>(null) }
    TabScaffold(
        trailing = {
            Row(
                Modifier.clip(RoundedCornerShape(LieveDimens.radiusSmall))
                    .toggleable(value = state.allMode, enabled = !state.running, role = Role.Checkbox, onValueChange = controller::setAll)
                    .padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.allMode, onCheckedChange = null, enabled = !state.running, modifier = Modifier.size(20.dp).scale(0.8f))
                Spacer(Modifier.width(4.dp))
                Text(tr("Tutti i file", "All files"), style = MaterialTheme.typography.bodyMedium)
            }
        },
        status = { DatesStatus(state) },
        actions = {
            if (state.running && state.progress != null) {
                SecondaryButton(tr("Annulla", "Cancel"), controller::cancelRun, enabled = !state.cancelling)
            } else {
                PrimaryButton(state.applyLabel.localized(), controller::requestApply, enabled = state.canApply)
            }
        },
    ) {
        // Regole, avvisi e anteprima scorrono insieme; la barra delle azioni resta fissa in basso.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val previewHeight = maxOf(maxHeight - 130.dp, 220.dp)
            val outer = rememberScrollState()
            Column(Modifier.fillMaxSize().verticalScroll(outer).padding(end = 10.dp)) {
                RulesForm(state, controller, onPickDate = { pickerFor = it }, onPickTime = { timePickerFor = it })
                HorizontalDivider(Modifier.padding(vertical = LieveDimens.s), color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Text(
                        Format.files(state.selectedCount).localized() + if (state.selectedCount == 1) tr(" selezionato", " selected") else tr(" selezionati", " selected"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Notices(state, controller)
                if (state.hasFolder) {
                    Box(Modifier.height(previewHeight).fillMaxWidth().padding(top = LieveDimens.xs)) {
                        if (state.result != null) ResultPanel(state, controller) else PreviewTable(state)
                    }
                }
            }
            // Fuori dalla colonna: centrato sull'intera area come in Rinomina, senza salti al cambio tab.
            if (!state.hasFolder) NoFolderHint()
            VerticalScrollbar(rememberScrollbarAdapter(outer), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
    pickerFor?.let { id ->
        val row = state.rows.firstOrNull { it.input.id == id }
        DatePickerFor(row?.input?.dateText.orEmpty(), onDismiss = { pickerFor = null }) { picked ->
            controller.updateDate(id, picked.format(Format.DATE))
            pickerFor = null
        }
    }
    timePickerFor?.let { id ->
        val row = state.rows.firstOrNull { it.input.id == id }
        TimePickerFor(row?.input?.timeText.orEmpty(), onDismiss = { timePickerFor = null }) { picked ->
            controller.updateTime(id, picked.format(Format.TIME))
            timePickerFor = null
        }
    }
    Dialogs(state, controller)
}

@Composable
private fun DatesStatus(state: DatesUiState) {
    val progress = state.progress
    if (state.running && progress != null) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                (if (state.cancelling) tr("Arresto dopo il file corrente… ", "Stopping after the current file… ") else tr("Aggiornamento ", "Updating ")) +
                    progress.done + tr(" di ", " of ") + progress.total + (progress.current?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { if (progress.total == 0) 0f else progress.done.toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    } else {
        StatusLine(tr("Le modifiche si applicano agli originali.", "Changes are applied to the original files."), MessageKind.WARNING)
    }
}

@Composable
private fun RulesForm(state: DatesUiState, controller: DatesController, onPickDate: (Long) -> Unit, onPickTime: (Long) -> Unit) {
    Column {
        Row(Modifier.padding(bottom = LieveDimens.xs)) {
            FieldLabel(tr("Data", "Date"), Modifier.weight(W_DATE).padding(end = FieldGap))
            FieldLabel(tr("Ora di base", "Base time"), Modifier.weight(W_TIME).padding(end = FieldGap))
            FieldLabel(tr("Da", "From"), Modifier.weight(W_FROM).padding(end = FieldGap))
            FieldLabel(tr("A", "To"), Modifier.weight(W_TO).padding(end = FieldGap))
            Spacer(Modifier.width(RemoveColumn))
        }
        // Molti intervalli: scorrimento verticale con etichette sempre comprensibili.
        Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            state.rows.forEach { row -> RuleRow(row, state.running, controller, onPickDate, onPickTime) }
        }
        Box(Modifier.padding(top = 6.dp)) {
            SquareIconButton(LieveIcons.Add, tr("Aggiungi intervallo", "Add range"), enabled = !state.allMode && !state.running && state.hasFolder, onClick = controller::addRow)
        }
    }
}

@Composable
private fun RuleRow(row: DateRowUi, running: Boolean, controller: DatesController, onPickDate: (Long) -> Unit, onPickTime: (Long) -> Unit) {
    val id = row.input.id
    val n = row.index
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepperField(
                value = row.input.dateText, onValueChange = { controller.updateDate(id, it) },
                onStep = { controller.stepDate(id, it.toLong()) },
                accessibleLabel = tr("Data, intervallo $n", "Date, range $n"), leadingIcon = LieveIcons.Calendar, onLeadingClick = { onPickDate(id) }, leadingLabel = tr("Seleziona data", "Select date"),
                enabled = row.dateTimeEnabled && !running, isError = row.dateError, placeholder = tr("GG/MM/AAAA", "DD/MM/YYYY"),
                modifier = Modifier.weight(W_DATE).padding(end = FieldGap),
            )
            StepperField(
                value = row.input.timeText, onValueChange = { controller.updateTime(id, it) },
                onStep = { controller.stepTime(id, it.toLong()) },
                accessibleLabel = tr("Ora di base, intervallo $n", "Base time, range $n"), leadingIcon = LieveIcons.Clock, onLeadingClick = { onPickTime(id) }, leadingLabel = tr("Seleziona ora", "Select time"),
                enabled = row.dateTimeEnabled && !running, isError = row.timeError, placeholder = "HH:mm",
                modifier = Modifier.weight(W_TIME).padding(end = FieldGap),
            )
            StepperField(
                value = row.input.fromText, onValueChange = { controller.updateFrom(id, it) },
                onStep = { controller.stepFrom(id, it.toLong()) },
                accessibleLabel = tr("Da, intervallo $n", "From, range $n"), numeric = true,
                enabled = row.boundsEnabled && !running, isError = row.fromError,
                modifier = Modifier.weight(W_FROM).padding(end = FieldGap),
            )
            StepperField(
                value = row.input.toText, onValueChange = { controller.updateTo(id, it) },
                onStep = { controller.stepTo(id, it.toLong()) },
                accessibleLabel = tr("A, intervallo $n", "To, range $n"), numeric = true,
                enabled = row.boundsEnabled && !running, isError = row.toError,
                modifier = Modifier.weight(W_TO).padding(end = FieldGap),
            )
            Box(Modifier.width(RemoveColumn)) {
                if (row.index > 1) {
                    SquareIconButton(LieveIcons.Remove, tr("Rimuovi intervallo $n", "Remove range $n"), enabled = row.removable && !running) { controller.removeRow(id) }
                }
            }
        }
        val info = buildList {
            row.messages.forEach { add(it.localized()) }
            if (row.matches != null && row.messages.isEmpty() && row.input.fromText.isNotBlank() && row.input.toText.isNotBlank()) {
                add(Format.files(row.matches ?: 0).localized() + tr(" nell'intervallo $n", " in range $n"))
            }
        }
        if (info.isNotEmpty()) {
            Text(
                info.joinToString("  ·  "),
                color = if (row.messages.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp, start = 2.dp),
            )
        }
    }
}

@Composable
private fun Notices(state: DatesUiState, controller: DatesController) {
    state.blockingText?.localized()?.let { text ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
            StatusLine(text, MessageKind.ERROR, Modifier.weight(1f), maxLines = 3)
            if (state.allIncomplete) {
                Spacer(Modifier.width(LieveDimens.m))
                SecondaryButton(tr("Vai a Rinomina", "Go to Rename"), controller::goToNumbering)
                ButtonGap()
                SecondaryButton(tr("Usa intervalli", "Use ranges"), controller::useRanges)
            }
        }
    }
    if (state.needsOverlapChoice) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
            Text(tr("Ora ripetuta:", "Repeated hour:"), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(LieveDimens.s))
            SegmentedControl<OverlapChoice?>(
                segments = listOf(
                    Segment(OverlapChoice.EARLIER_OFFSET, tr("Prima (ora legale)", "First (daylight time)"), null, tr("Usa la prima occorrenza, ora legale", "Use the first occurrence, daylight time")),
                    Segment(OverlapChoice.LATER_OFFSET, tr("Seconda (ora solare)", "Second (standard time)"), null, tr("Usa la seconda occorrenza, ora solare", "Use the second occurrence, standard time")),
                ),
                selected = state.overlapChoice,
                onSelect = { choice -> choice?.let(controller::setOverlapChoice) },
                equalWidth = false,
            )
        }
    }
    state.notices.forEach { StatusLine(it.localized(), MessageKind.WARNING, Modifier.padding(vertical = 2.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreviewTable(state: DatesUiState) {
    val c = LocalLieveColors.current
    val listState = rememberLazyListState()
    TableFrame(
        modifier = Modifier.fillMaxSize(),
        header = {
            TableHeaderCell("File", Modifier.weight(1.1f))
            TableHeaderCell(tr("Data e ora attuali", "Current date and time"), Modifier.weight(1f))
            TableHeaderCell(tr("Nuova data e ora", "New date and time"), Modifier.weight(1f))
        },
    ) {
        if (state.preview.isEmpty()) {
            EmptyHint(if (state.metadataLoading) tr("Lettura dei metadati…", "Reading metadata…") else tr("Nessun file corrisponde agli intervalli.", "No files match the ranges."))
            return@TableFrame
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 8.dp)) {
                items(state.preview, key = { it.id.value }) { row ->
                    Row(
                        Modifier.fillMaxWidth().height(LieveDimens.rowHeight)
                            .background(if (row.blocking) c.danger.copy(alpha = 0.08f) else Color.Transparent)
                            .padding(horizontal = LieveDimens.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(Modifier.weight(1.1f), verticalAlignment = Alignment.CenterVertically) {
                            MediaThumbnail(row.thumbnailKey, row.path, row.kind, Modifier.size(LieveDimens.thumbWidth, LieveDimens.thumbHeight))
                            Spacer(Modifier.width(LieveDimens.m))
                            Text(row.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        // Il dettaglio mostra il tag sorgente e la data di modifica del file.
                        TooltipArea(
                            tooltip = {
                                Surface(shape = RoundedCornerShape(LieveDimens.radiusSmall), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                                    Text(
                                        "Tag: " + (row.currentSource ?: tr("nessuno", "none")) + "\n" +
                                            tr("Modifica file: ", "File modified: ") + (row.fileModified ?: tr("Non disponibile", "Not available")),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(6.dp),
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(row.current.localized(), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.next.localized(),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (row.excluded) FontWeight.Normal else FontWeight.SemiBold),
                                color = if (row.excluded) MaterialTheme.colorScheme.onSurfaceVariant else c.newValue,
                                maxLines = 1,
                            )
                            row.warning?.let {
                                Text(it.localized(), style = MaterialTheme.typography.bodySmall, color = if (row.blocking) c.danger else c.warning, maxLines = 1)
                            }
                        }
                    }
                    HorizontalDivider(color = c.rowDivider)
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(2.dp))
        }
    }
}

@Composable
private fun ResultPanel(state: DatesUiState, controller: DatesController) {
    val result = state.result ?: return
    val language = LocalLanguage.current
    Panel(Modifier.fillMaxSize()) {
        Row(Modifier.padding(LieveDimens.m), verticalAlignment = Alignment.CenterVertically) {
            StatusLine(result.summary.localized(), result.kind, Modifier.weight(1f), maxLines = 3)
            SecondaryButton(tr("Copia registro", "Copy log"), { controller.copyLog(language) })
            ButtonGap()
            QuietButton(tr("Nuova anteprima", "New preview"), controller::dismissResult)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).padding(LieveDimens.m)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                result.details.forEach { Text(it.localized(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 1.dp)) }
                if (result.details.isEmpty()) Text(tr("Tutti i file previsti sono stati aggiornati e verificati.", "All planned files were updated and verified."), style = MaterialTheme.typography.bodyMedium)
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun Dialogs(state: DatesUiState, controller: DatesController) {
    state.confirm?.let { c ->
        AlertDialog(
            onDismissRequest = controller::cancelDialog,
            title = { Text(if (c.count == 1) tr("Aggiornare 1 file originale?", "Update 1 original file?") else tr("Aggiornare ${c.count} file originali?", "Update ${c.count} original files?")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Le date verranno modificate senza creare copie di sicurezza.", "Dates will be changed without making backup copies."))
                    Text(tr("Cartella", "Folder") + ": ${c.folderName}")
                    c.ranges.forEach { Text("• " + it.localized()) }
                    if (c.excluded > 0) Text(tr("Esclusi: ${c.excluded}", "Excluded: ${c.excluded}"))
                }
            },
            confirmButton = { PrimaryButton(tr("Aggiorna ", "Update ") + Format.files(c.count).localized(), controller::confirmApply) },
            dismissButton = { QuietButton(tr("Annulla", "Cancel"), controller::cancelDialog) },
        )
    }
}

/** Popup "Seleziona data" (icona calendario): titolo e testi sono quelli del DatePicker di Material 3. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DatePickerFor(current: String, onDismiss: () -> Unit, onPicked: (LocalDate) -> Unit) {
    val initial = Format.parseDate(current).valueOrNull() ?: LocalDate.now()
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            QuietButton("OK", {
                pickerState.selectedDateMillis?.let { onPicked(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss()
            })
        },
        dismissButton = { QuietButton(tr("Annulla", "Cancel"), onDismiss) },
    ) {
        DatePicker(state = pickerState)
    }
}

/** Popup "Seleziona ora" (icona orologio), sempre a 24 ore. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerFor(current: String, onDismiss: () -> Unit, onPicked: (LocalTime) -> Unit) {
    val initial = Format.parseTime(current).valueOrNull() ?: LocalTime.NOON
    val pickerState = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    TimePickerDialog(
        onDismissRequest = onDismiss,
        // Senza un limite il dialogo di Material occuperebbe tutta l'altezza della finestra.
        modifier = Modifier.height(400.dp),
        title = { Text(tr("Seleziona ora", "Select time"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = LieveDimens.l)) },
        confirmButton = { QuietButton("OK", { onPicked(LocalTime.of(pickerState.hour, pickerState.minute)) }) },
        dismissButton = { QuietButton(tr("Annulla", "Cancel"), onDismiss) },
    ) {
        // Orizzontale: entra anche nella finestra alla dimensione minima.
        TimePicker(state = pickerState, layoutType = TimePickerLayoutType.Horizontal)
    }
}
