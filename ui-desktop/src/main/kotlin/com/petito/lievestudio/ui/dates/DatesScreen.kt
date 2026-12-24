package com.petito.lievestudio.ui.dates

import com.petito.lievestudio.strings.*
import com.petito.lievestudio.ui.components.LocalLanguage
import com.petito.lievestudio.ui.components.localized
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
private val FieldGap = 8.dp
/** Dopo "A": "Tutti i file" nella prima riga, "−" nelle altre. */
private val EndColumn = 104.dp
private val CheckColumn = 40.dp

@Composable
fun DatesScreen(controller: DatesController) {
    val state by controller.state.collectAsState()
    var pickerFor by remember { mutableStateOf<Long?>(null) }
    var timePickerFor by remember { mutableStateOf<Long?>(null) }
    TabScaffold(
        toolbar = false,
        status = { DatesStatus(state) },
        actions = {
            if (state.running && state.progress != null) {
                SecondaryButton(Res.string.cancel.localized(), controller::cancelRun, enabled = !state.cancelling)
            } else {
                SecondaryButton(Res.string.discard_changes.localized(), controller::discardChanges, enabled = state.pending)
                ButtonGap()
                PrimaryButton(state.applyLabel.localized(), controller::requestApply, enabled = state.canApply)
            }
        },
    ) {
        // Regole, avvisi e anteprima scorrono insieme; la barra delle azioni resta fissa in basso.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val previewHeight = maxOf(maxHeight - LieveDimens.folderBarGap - 100.dp, 220.dp)
            val outer = rememberScrollState()
            Column(Modifier.fillMaxSize().verticalScroll(outer).padding(end = 10.dp)) {
                RulesForm(state, controller, onPickDate = { pickerFor = it }, onPickTime = { timePickerFor = it })
                HorizontalDivider(Modifier.padding(vertical = LieveDimens.s), color = MaterialTheme.colorScheme.outlineVariant)
                Notices(state, controller)
                if (state.hasFolder) {
                    Box(Modifier.height(previewHeight).fillMaxWidth().padding(top = LieveDimens.xs)) {
                        if (state.result != null) ResultPanel(state, controller) else PreviewTable(state, controller)
                    }
                }
            }
            // Fuori dalla colonna: centrato sull'intera area come in Rinomina, senza salti al cambio tab.
            if (!state.hasFolder) Box(Modifier.padding(top = LieveDimens.folderBarGap + LieveDimens.toolbarHeight)) { NoFolderHint() }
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
                (if (state.cancelling) {
                    Res.string.dates_stopping.localized(progress.done, progress.total)
                } else {
                    Res.string.dates_updating.localized(progress.done, progress.total)
                }) + (progress.current?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            LinearProgressIndicator(
                progress = { if (progress.total == 0) 0f else progress.done.toFloat() / progress.total },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun RulesForm(state: DatesUiState, controller: DatesController, onPickDate: (Long) -> Unit, onPickTime: (Long) -> Unit) {
    // Etichette nello spazio sotto la zona di rilascio: i campi sono alla stessa altezza dei controlli di Rinomina.
    Column(Modifier.padding(top = LieveDimens.folderBarGap - 14.dp)) {
        Row(Modifier.padding(bottom = 1.dp)) {
            FieldLabel(Res.string.dates_field_date.localized(), Modifier.weight(1f).padding(end = FieldGap))
            FieldLabel(Res.string.dates_field_base_time.localized(), Modifier.weight(1f).padding(end = FieldGap))
            FieldLabel(Res.string.dates_field_from.localized(), Modifier.weight(1f).padding(end = FieldGap))
            FieldLabel(Res.string.dates_field_to.localized(), Modifier.weight(1f).padding(end = FieldGap))
            Spacer(Modifier.width(EndColumn))
        }
        // Molti intervalli: scorrimento verticale con etichette sempre comprensibili.
        Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.rows.forEach { row -> RuleRow(state, row, highlighted = row.active && state.rows.size > 1 && !state.allMode, controller, onPickDate, onPickTime) }
        }
        Box(Modifier.padding(top = 3.dp)) {
            SquareIconButton(LieveIcons.Add, Res.string.dates_range_add.localized(), enabled = state.canAddRange, onClick = controller::addRow)
        }
    }
}

@Composable
private fun RuleRow(state: DatesUiState, row: DateRowUi, highlighted: Boolean, controller: DatesController, onPickDate: (Long) -> Unit, onPickTime: (Long) -> Unit) {
    val id = row.input.id
    val n = row.index
    Column {
        val highlight = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).drawBehind {
                    if (!highlighted) return@drawBehind
                    val out = 3.dp.toPx()
                    drawRoundRect(highlight, Offset(-out, -out), Size(size.width - FieldGap.toPx() + 2 * out, size.height + 2 * out), CornerRadius(LieveDimens.radius.toPx()))
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepperField(
                        value = row.input.dateText, onValueChange = { controller.updateDate(id, it) },
                        onStep = { controller.stepDate(id, it.toLong()) },
                        accessibleLabel = Res.string.dates_field_date_range.localized(n), leadingIcon = LieveIcons.Calendar, onLeadingClick = { onPickDate(id) }, leadingLabel = Res.string.dates_pick_date.localized(),
                        enabled = row.dateTimeEnabled, isError = row.dateError, placeholder = Res.string.dates_date_placeholder.localized(),
                        modifier = Modifier.weight(1f).padding(end = FieldGap),
                    )
                    StepperField(
                        value = row.input.timeText, onValueChange = { controller.updateTime(id, it) },
                        onStep = { controller.stepTime(id, it.toLong()) },
                        accessibleLabel = Res.string.dates_field_base_time_range.localized(n), leadingIcon = LieveIcons.Clock, onLeadingClick = { onPickTime(id) }, leadingLabel = Res.string.dates_pick_time.localized(),
                        enabled = row.dateTimeEnabled, isError = row.timeError, placeholder = "HH:mm",
                        modifier = Modifier.weight(1f).padding(end = FieldGap),
                    )
                    StepperField(
                        value = row.input.fromText, onValueChange = { controller.updateFrom(id, it) },
                        onStep = { controller.stepFrom(id, it.toLong()) },
                        accessibleLabel = Res.string.dates_field_from_range.localized(n), numeric = true,
                        enabled = row.boundsEnabled, isError = row.fromError,
                        modifier = Modifier.weight(1f).padding(end = FieldGap),
                    )
                    StepperField(
                        value = row.input.toText, onValueChange = { controller.updateTo(id, it) },
                        onStep = { controller.stepTo(id, it.toLong()) },
                        accessibleLabel = Res.string.dates_field_to_range.localized(n), numeric = true,
                        enabled = row.boundsEnabled, isError = row.toError,
                        modifier = Modifier.weight(1f).padding(end = FieldGap),
                    )
                }
                // I campi di un intervallo non attivo sono bloccati: un clic in qualsiasi punto lo rende attivo.
                if (row.activatable) {
                    Box(
                        Modifier.matchParentSize().padding(end = FieldGap).clip(RoundedCornerShape(LieveDimens.radiusSmall))
                            .clickable(onClickLabel = Res.string.dates_range_activate.localized(n), role = Role.Button) { controller.activateRow(id) },
                    )
                }
            }
            Box(Modifier.width(EndColumn)) {
                if (row.index == 1) {
                    AllFilesCheckbox(state, controller)
                } else {
                    SquareIconButton(LieveIcons.Remove, Res.string.dates_range_remove.localized(n), enabled = row.removable) { controller.removeRow(id) }
                }
            }
        }
        if (row.messages.isNotEmpty()) {
            Text(
                row.messages.map { it.localized() }.joinToString("  ·  "),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 2.dp, start = 2.dp),
            )
        }
    }
}

@Composable
private fun AllFilesCheckbox(state: DatesUiState, controller: DatesController) {
    Row(
        Modifier.height(LieveDimens.controlHeight).clip(RoundedCornerShape(LieveDimens.radiusSmall))
            .toggleable(value = state.allMode, enabled = state.editable, role = Role.Checkbox, onValueChange = controller::setAll)
            .padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = state.allMode, onCheckedChange = null, enabled = state.editable, modifier = Modifier.size(20.dp).scale(0.8f))
        Spacer(Modifier.width(4.dp))
        Text(Res.string.dates_all_files.localized(), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun Notices(state: DatesUiState, controller: DatesController) {
    state.blockingText?.localized()?.let { text ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
            StatusLine(text, MessageKind.ERROR, Modifier.weight(1f), maxLines = 3)
            if (state.blocked) {
                Spacer(Modifier.width(LieveDimens.m))
                SecondaryButton(Res.string.dates_go_to_rename.localized(), controller::goToNumbering)
            }
        }
    }
    if (state.needsOverlapChoice) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
            Text(Res.string.dates_repeated_hour.localized(), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(LieveDimens.s))
            SegmentedControl<OverlapChoice?>(
                segments = listOf(
                    Segment(OverlapChoice.EARLIER_OFFSET, Res.string.dates_repeated_hour_first.localized(), null, Res.string.dates_repeated_hour_first_description.localized()),
                    Segment(OverlapChoice.LATER_OFFSET, Res.string.dates_repeated_hour_second.localized(), null, Res.string.dates_repeated_hour_second_description.localized()),
                ),
                selected = state.overlapChoice,
                onSelect = { choice -> choice?.let(controller::setOverlapChoice) },
                enabled = state.editable,
                equalWidth = false,
            )
        }
    }
    state.notices.forEach { StatusLine(it.localized(), MessageKind.WARNING, Modifier.padding(vertical = 2.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PreviewTable(state: DatesUiState, controller: DatesController) {
    val c = LocalLieveColors.current
    val listState = rememberLazyListState()
    TableFrame(
        modifier = Modifier.fillMaxSize(),
        header = {
            TableHeaderCell(Res.string.file.localized(), Modifier.weight(1.1f))
            TableHeaderCell(Res.string.dates_column_current.localized(), Modifier.weight(1f))
            TableHeaderCell(Res.string.dates_column_new.localized(), Modifier.weight(1f))
            Spacer(Modifier.width(CheckColumn))
        },
    ) {
        if (state.preview.isEmpty()) {
            if (state.noMedia) EmptyHint(Res.string.no_media_in_folder.localized())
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
                                        Res.string.dates_tooltip_tag.localized(row.currentSource ?: Res.string.none.text()) + "\n" +
                                            Res.string.dates_tooltip_modified.localized(row.fileModified ?: Res.string.not_available.text()),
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
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (row.checked) FontWeight.SemiBold else FontWeight.Normal),
                                color = if (row.checked) c.newValue else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            row.warning?.let {
                                Text(it.localized(), style = MaterialTheme.typography.bodySmall, color = if (row.blocking) c.danger else c.warning, maxLines = 1)
                            }
                        }
                        val description = Res.string.dates_select_file.localized(row.fileName)
                        Box(
                            Modifier.width(CheckColumn).fillMaxHeight()
                                .toggleable(value = row.checked, enabled = row.checkable, role = Role.Checkbox) { controller.toggleFile(row.id) }
                                .semantics { contentDescription = description },
                            contentAlignment = Alignment.Center,
                        ) {
                            Checkbox(checked = row.checked, onCheckedChange = null, enabled = row.checkable, modifier = Modifier.size(20.dp).scale(0.8f))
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
            SecondaryButton(Res.string.dates_copy_log.localized(), { controller.copyLog(language) })
            ButtonGap()
            QuietButton(Res.string.dates_new_preview.localized(), controller::dismissResult)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f).padding(LieveDimens.m)) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                result.details.forEach { Text(it.localized(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 1.dp)) }
                if (result.details.isEmpty()) Text(Res.string.dates_result_all_updated.localized(), style = MaterialTheme.typography.bodyMedium)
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
            title = { Text(if (c.count == 1) Res.string.dates_confirm_title_one.localized() else Res.string.dates_confirm_title_other.localized(c.count)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(Res.string.dates_confirm_no_backup.localized())
                    Text(Res.string.folder_named.localized(c.folderName))
                    c.ranges.forEach { Text("• " + it.localized()) }
                    if (c.excluded > 0) Text(Res.string.dates_confirm_excluded.localized(c.excluded))
                }
            },
            confirmButton = { PrimaryButton(Res.string.update_files.localized(Format.files(c.count)), controller::confirmApply) },
            dismissButton = { QuietButton(Res.string.cancel.localized(), controller::cancelDialog) },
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
            QuietButton(Res.string.ok.localized(), {
                pickerState.selectedDateMillis?.let { onPicked(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss()
            })
        },
        dismissButton = { QuietButton(Res.string.cancel.localized(), onDismiss) },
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
        title = { Text(Res.string.dates_pick_time.localized(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = LieveDimens.l)) },
        confirmButton = { QuietButton(Res.string.ok.localized(), { onPicked(LocalTime.of(pickerState.hour, pickerState.minute)) }) },
        dismissButton = { QuietButton(Res.string.cancel.localized(), onDismiss) },
    ) {
        // Orizzontale: entra anche nella finestra alla dimensione minima.
        TimePicker(state = pickerState, layoutType = TimePickerLayoutType.Horizontal)
    }
}
