package com.petito.lievestudio.presentation.dates

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.joinLocalized
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.application.dates.ApplyDates
import com.petito.lievestudio.application.dates.DateFileStatus
import com.petito.lievestudio.application.dates.DatesOutcome
import com.petito.lievestudio.application.dates.PreviewDates
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.domain.dates.DateExclusionReason
import com.petito.lievestudio.domain.dates.DatePlan
import com.petito.lievestudio.domain.dates.DateRuleInput
import com.petito.lievestudio.domain.dates.DateWarning
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.domain.dates.RuleField
import com.petito.lievestudio.domain.dates.RuleId
import com.petito.lievestudio.domain.dates.RuleIssue
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.dates.DateAssignment
import com.petito.lievestudio.domain.naming.NaturalOrderComparator
import com.petito.lievestudio.domain.naming.NumericName
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.Navigation
import com.petito.lievestudio.presentation.common.ParseResult
import com.petito.lievestudio.presentation.common.SafeCanceller
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/** Testo digitato di una riga: conservato anche quando non è valido. */
data class DateRowInput(
    val id: Long,
    val dateText: String,
    val timeText: String,
    val fromText: String,
    val toText: String,
)

data class DateRowUi(
    val input: DateRowInput,
    val index: Int,
    val dateError: Boolean,
    val timeError: Boolean,
    val fromError: Boolean,
    val toError: Boolean,
    val messages: List<Localized>,
    /** Con ALL: solo data e ora della prima riga restano attive. */
    val dateTimeEnabled: Boolean,
    val boundsEnabled: Boolean,
    val removable: Boolean,
    /** L'unico intervallo modificabile, dai campi e dalle caselle della tabella. */
    val active: Boolean,
    /** Un clic sulla riga bloccata la rende attiva. */
    val activatable: Boolean,
)

data class DatePreviewRow(
    val id: MediaId,
    val fileName: String,
    val path: Path,
    val kind: MediaKind,
    val thumbnailKey: String,
    val current: Localized,
    val currentSource: String?,
    val fileModified: String?,
    val next: Localized,
    val warning: Localized?,
    val blocking: Boolean,
    val checked: Boolean,
    val checkable: Boolean,
)

data class DatesConfirmUi(
    val folderName: String,
    val count: Int,
    val ranges: List<Localized>,
    val excluded: Int,
    val revision: Long,
)

data class DatesProgressUi(val done: Int, val total: Int, val current: String?)

data class DatesResultUi(
    val summary: Localized,
    val details: List<Localized>,
    val log: Localized,
    val kind: MessageKind,
)

data class DatesUiState(
    val hasFolder: Boolean = false,
    /** Cartella caricata ma senza foto né video. */
    val noMedia: Boolean = false,
    val rows: List<DateRowUi> = emptyList(),
    val allMode: Boolean = false,
    val preview: List<DatePreviewRow> = emptyList(),
    val selectedCount: Int = 0,
    /** Almeno un file senza nome numerico: tutto disattivato finché non si corregge in Rinomina. */
    val blocked: Boolean = false,
    /** Il modulo si può compilare: cartella con foto o video, nomi numerici, nessuna scrittura in corso. */
    val editable: Boolean = false,
    val canAddRange: Boolean = false,
    /** Valori diversi da quelli iniziali e non ancora scritti nei file. */
    val pending: Boolean = false,
    val notices: List<Localized> = emptyList(),
    val blockingText: Localized? = null,
    val needsOverlapChoice: Boolean = false,
    val overlapChoice: OverlapChoice? = null,
    val canApply: Boolean = false,
    val metadataLoading: Boolean = false,
    val confirm: DatesConfirmUi? = null,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val progress: DatesProgressUi? = null,
    val result: DatesResultUi? = null,
) {
    val applyLabel: Localized get() = Res.string.update_files.text(Format.files(selectedCount))
}

/**
 * Date e orari: data della riga + ora di base + numero del file in minuti. Il modulo non scrive
 * file al cambio di un campo; gli stessi calcolatori alimentano anteprima ed esecuzione.
 */
class DatesController(
    private val session: FolderSession,
    private val preview: PreviewDates,
    private val applyDates: ApplyDates,
    private val details: MediaDetailsCache,
    private val coordinator: OperationCoordinator,
    private val clipboard: ClipboardPort,
    private val navigation: Navigation,
    private val messages: MessageCenter,
    dispatchers: AppDispatchers,
    private val today: () -> LocalDate = { LocalDate.now() },
) : SafeCanceller {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(DatesUiState())
    val state: StateFlow<DatesUiState> = _state.asStateFlow()
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private var nextId = 1L
    private var initial = initialRow()
    private var rows: List<DateRowInput> = listOf(initial)
    private var activeId = initial.id
    private var allMode = false
    private var overlapChoice: OverlapChoice? = null
    private var snapshot: FolderSnapshot? = null
    private var metadata: Map<Path, MetadataSnapshot> = emptyMap()
    private var plan: DatePlan? = null
    private var metadataJob: Job? = null
    private var runJob: Job? = null
    private val cancelFlag = AtomicBoolean(false)

    init {
        scope.launch {
            session.state.collect { s ->
                val snap = s.snapshot
                if (snap?.sessionId != snapshot?.sessionId || snap?.revision != snapshot?.revision) onSnapshot(snap)
            }
        }
        scope.launch { coordinator.active.collect { recompute() } }
        recompute()
    }

    private fun initialRow() = DateRowInput(nextId++, today().format(Format.DATE), "12:00", "", "")

    /** Una sola riga con i valori iniziali, "Tutti i file" spento. */
    private fun resetForm() {
        initial = initialRow()
        rows = listOf(initial)
        activeId = initial.id
        allMode = false
        overlapChoice = null
    }

    /** Azzera tutto il modulo, senza conferma. */
    fun discardChanges() {
        if (_state.value.running) return
        resetForm()
        _state.update { it.copy(confirm = null, result = null) }
        recompute()
    }

    private val editable: Boolean
        get() = snapshot?.items?.isNotEmpty() == true && plan?.blockedByNames == false && !_state.value.running

    override fun cancelSafely() = cancelRun()

    private fun onSnapshot(snap: FolderSnapshot?) {
        val previous = snapshot
        snapshot = snap
        if (snap == null) {
            metadata = emptyMap(); resetForm(); recompute(); return
        }
        // Nuova cartella, oppure cartella che ora blocca il modulo: le modifiche non salvate si azzerano.
        if (previous?.sessionId != snap.sessionId || snap.items.isEmpty() || snap.items.any { numberOf(it) == null }) {
            resetForm()
            _state.update { it.copy(result = null) }
        }
        val confirm = _state.value.confirm
        if (confirm != null && confirm.revision != snap.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(Res.string.folder_changed_check_preview.text(), MessageKind.WARNING)
        }
        metadata = details.peek(snap) ?: emptyMap()
        recompute()
        loadMetadata(snap)
    }

    private fun loadMetadata(snap: FolderSnapshot) {
        metadataJob?.cancel()
        if (snap.items.isEmpty()) return
        _state.update { it.copy(metadataLoading = true) }
        metadataJob = scope.launch {
            val meta = details.get(snap)
            if (snapshot?.revision != snap.revision || snapshot?.sessionId != snap.sessionId) return@launch
            metadata = meta
            _state.update { it.copy(metadataLoading = false) }
            recompute()
        }
    }

    // ------------------------------------------------------------ Modulo

    fun updateDate(id: Long, text: String) = edit(id) { it.copy(dateText = text) }
    fun updateTime(id: Long, text: String) = edit(id) { it.copy(timeText = text) }
    fun updateFrom(id: Long, text: String) = edit(id) { it.copy(fromText = text.filter { c -> c.isDigit() || c == '-' || c == '.' || c == ',' }) }
    fun updateTo(id: Long, text: String) = edit(id) { it.copy(toText = text.filter { c -> c.isDigit() || c == '-' || c == '.' || c == ',' }) }

    fun stepDate(id: Long, days: Long) = edit(id) { r ->
        val base = Format.parseDate(r.dateText).valueOrNull() ?: today()
        r.copy(dateText = base.plusDays(days).format(Format.DATE))
    }

    fun stepTime(id: Long, minutes: Long) = edit(id) { r ->
        val base = Format.parseTime(r.timeText).valueOrNull() ?: java.time.LocalTime.NOON
        r.copy(timeText = base.plusMinutes(minutes).format(Format.TIME))
    }

    fun stepFrom(id: Long, delta: Long) = edit(id) { r -> r.copy(fromText = stepBound(r.fromText, delta)) }
    fun stepTo(id: Long, delta: Long) = edit(id) { r -> r.copy(toText = stepBound(r.toText, delta)) }

    private fun stepBound(text: String, delta: Long): String {
        val v = Format.parseBound(text).valueOrNull()
        return ((v ?: if (delta > 0) 0 else 1) + delta).coerceAtLeast(0).toString()
    }

    /** Nuovo gruppo indipendente e attivo: Da = A precedente + 1, A da completare. */
    fun addRow() {
        if (!editable || !_state.value.canAddRange) return
        val last = rows.last()
        val from = Format.parseBound(last.toText).valueOrNull()?.plus(1)?.toString() ?: ""
        val added = DateRowInput(nextId++, last.dateText, last.timeText, from, "")
        rows = rows + added
        activeId = added.id
        changed()
    }

    /** Rimuove solo la riga indicata; l'unica riga iniziale non si rimuove. */
    fun removeRow(id: Long) {
        val index = rows.indexOfFirst { it.id == id }
        if (!editable || allMode || index < 1) return
        if (activeId == id) activeId = rows[index - 1].id
        rows = rows.filter { it.id != id }
        changed()
    }

    /** Rende modificabile un altro intervallo. */
    fun activateRow(id: Long) {
        if (!editable || allMode || rows.none { it.id == id }) return
        activeId = id
        recompute()
    }

    /**
     * Clic sulla casella di un file: agisce sugli estremi dell'intervallo attivo. Senza selezione parte
     * da quel numero; poi un numero maggiore di Da sposta A e uno minore sposta Da. L'ultimo file
     * selezionato si spegne (A passa al file precedente); il numero di Da riduce la selezione a quel
     * solo file, e un altro clic la svuota.
     */
    fun toggleFile(fileId: MediaId) {
        val snap = snapshot ?: return
        if (!editable || allMode) return
        val number = snap.byId(fileId)?.let(::numberOf) ?: return
        if (lockedNumbers().any { number in it }) return
        val row = rows.first { it.id == activeId }
        val range = rangeOf(row)
        val selected = if (range == null) emptyList() else snap.items.mapNotNull(::numberOf).filter { it in range }.distinct().sorted()
        val (from, to) = when {
            range == null || selected.isEmpty() -> number to number
            selected.size == 1 && number == selected.single() -> null to null
            number == selected.last() -> range.first to selected[selected.size - 2]
            number == range.first -> number to number
            number > range.first -> range.first to number
            else -> number to range.last
        }
        edit(activeId) { it.copy(fromText = from?.toString().orEmpty(), toText = to?.toString().orEmpty()) }
    }

    private fun numberOf(item: MediaItem): Long? = (NumericName.parse(item.fileName) as? NumericName.Result.Number)?.value

    /** Estremi completi e ordinati, altrimenti null. */
    private fun rangeOf(row: DateRowInput): LongRange? {
        val from = Format.parseBound(row.fromText).valueOrNull() ?: return null
        val to = Format.parseBound(row.toText).valueOrNull() ?: return null
        return if (from in 0..to) from..to else null
    }

    /** Numeri degli intervalli non attivi: si cambiano solo dopo averli resi attivi. */
    private fun lockedNumbers(): List<LongRange> = rows.filter { it.id != activeId }.mapNotNull(::rangeOf)

    /** ALL conserva in memoria i valori: togliendolo il modulo torna com'era e si rivalida. */
    fun setAll(enabled: Boolean) {
        if (!editable) return
        allMode = enabled
        changed()
    }

    fun setOverlapChoice(choice: OverlapChoice) {
        if (!editable) return
        overlapChoice = choice
        recompute()
    }

    fun goToNumbering() = navigation.select(Tab.NUMBERING)

    private fun edit(id: Long, change: (DateRowInput) -> DateRowInput) {
        if (!editable || id != (if (allMode) rows.first().id else activeId)) return
        rows = rows.map { if (it.id == id) change(it) else it }
        changed()
    }

    /** Una nuova modifica chiude l'esito precedente, così la tabella torna visibile. */
    private fun changed() {
        _state.update { it.copy(result = null) }
        recompute()
    }

    // ------------------------------------------------------------ Calcolo

    private fun parsedRules(): List<DateRuleInput> = rows.map { r ->
        val d = Format.parseDate(r.dateText)
        val t = Format.parseTime(r.timeText)
        val f = Format.parseBound(r.fromText)
        val to = Format.parseBound(r.toText)
        DateRuleInput(
            id = RuleId(r.id),
            date = d.valueOrNull(), dateInvalid = d is ParseResult.Invalid,
            baseTime = t.valueOrNull(), timeInvalid = t is ParseResult.Invalid,
            from = f.valueOrNull(), fromInvalid = f is ParseResult.Invalid,
            to = to.valueOrNull(), toInvalid = to is ParseResult.Invalid,
        )
    }

    private fun recompute() {
        val snap = snapshot
        val pending = allMode || rows.size > 1 || rows.first().copy(id = initial.id) != initial
        if (!pending) overlapChoice = null
        _pending.value = pending
        val rules = parsedRules()
        val busy = coordinator.isBusy
        if (snap == null) {
            plan = null
            _state.update {
                it.copy(hasFolder = false, noMedia = false, rows = rowUi(rules, emptyList()), allMode = allMode, preview = emptyList(),
                    blocked = false, editable = false, canAddRange = false, pending = pending, selectedCount = 0, canApply = false, notices = emptyList(), blockingText = null)
            }
            return
        }
        val p = preview(snap, rules, allMode, overlapChoice)
        plan = p
        val indexOf = rows.mapIndexed { i, r -> RuleId(r.id) to i + 1 }.toMap()
        val previewRows = buildPreview(snap, p)
        val notices = mutableListOf<Localized>()
        if (p.assignments.any { DateWarning.DUPLICATE_NUMBER in it.warnings }) {
            notices += Res.string.dates_duplicate_numbers.text()
        }
        p.issues.filterIsInstance<RuleIssue.NoMatches>().forEach {
            notices += Res.string.dates_range_no_match.text(indexOf[it.ruleId])
        }
        val blocking = when {
            p.nonNumericCount == 1 -> Res.string.dates_non_numeric_one.text()
            p.blockedByNames -> Res.string.dates_non_numeric_other.text(p.nonNumericCount)
            p.hasGap -> Res.string.dates_error_skipped_hour.text()
            p.needsOverlapChoice -> Res.string.dates_error_repeated_hour.text()
            else -> null
        }
        _state.update {
            it.copy(
                hasFolder = true,
                noMedia = snap.items.isEmpty(),
                rows = rowUi(rules, p.issues),
                allMode = allMode,
                preview = previewRows,
                selectedCount = previewRows.count { r -> r.checked },
                blocked = p.blockedByNames,
                editable = editable,
                canAddRange = editable && !allMode && !p.hasBlockingIssues,
                pending = pending,
                notices = notices,
                blockingText = blocking,
                needsOverlapChoice = p.assignments.any { a -> DateWarning.DST_OVERLAP in a.warnings },
                overlapChoice = overlapChoice,
                canApply = p.canApply && snap.writable && !busy && !it.running,
            )
        }
    }

    private fun rowUi(rules: List<DateRuleInput>, issues: List<RuleIssue>): List<DateRowUi> {
        val indexOf = rules.mapIndexed { i, r -> r.id to i + 1 }.toMap()
        return rows.mapIndexed { i, input ->
            val id = RuleId(input.id)
            val mine = issues.filter { it.ruleId == id }
            fun bad(field: RuleField) = mine.any { (it is RuleIssue.Invalid && it.field == field) }
            val overlaps = mine.filterIsInstance<RuleIssue.Overlap>()
            val inverted = mine.any { it is RuleIssue.Inverted }
            val messages = buildList {
                if (bad(RuleField.DATE)) add(Res.string.dates_error_invalid_date.text())
                if (bad(RuleField.TIME)) add(Res.string.dates_error_invalid_time.text())
                if (bad(RuleField.FROM) || bad(RuleField.TO)) add(Res.string.dates_error_invalid_bounds.text())
                if (inverted) add(Res.string.dates_error_bounds_order.text())
                overlaps.forEach { add(Res.string.dates_error_overlapping_ranges.text(it.number, indexOf[it.ruleId], indexOf[it.otherRuleId])) }
            }
            val first = i == 0
            val active = if (allMode) first else input.id == activeId
            DateRowUi(
                input = input,
                index = i + 1,
                dateError = bad(RuleField.DATE),
                timeError = bad(RuleField.TIME),
                fromError = !allMode && (bad(RuleField.FROM) || inverted || overlaps.isNotEmpty()),
                toError = !allMode && (bad(RuleField.TO) || inverted || overlaps.isNotEmpty()),
                messages = if (allMode && !first) emptyList() else messages,
                dateTimeEnabled = editable && active,
                boundsEnabled = editable && active && !allMode,
                removable = editable && !allMode && !first,
                active = active,
                activatable = editable && !allMode && !active,
            )
        }
    }

    /** Tutti i file, per numero; in fondo quelli senza nome numerico. */
    private fun buildPreview(snap: FolderSnapshot, p: DatePlan): List<DatePreviewRow> {
        val assigned = p.assignments.associateBy { it.item.id }
        val rejected = p.exclusions.filter { it.reason != DateExclusionReason.NO_RULE }.associateBy { it.item.id }
        val locked = lockedNumbers()
        val selected = rows.mapNotNull(::rangeOf)
        val order = compareBy<Pair<MediaItem, Long?>> { it.second ?: Long.MAX_VALUE }
            .thenComparing { a, b -> NaturalOrderComparator.compare(a.first.fileName, b.first.fileName) }
        return snap.items.map { it to numberOf(it) }.sortedWith(order).map { (item, number) ->
            val a = assigned[item.id]
            val meta = metadata[snap.pathOf(item)]
            DatePreviewRow(
                id = item.id,
                fileName = item.fileName,
                path = snap.pathOf(item),
                kind = item.kind,
                thumbnailKey = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}",
                current = currentText(meta),
                currentSource = meta?.captureSource,
                fileModified = meta?.fileModifyDate,
                next = raw(a?.target?.let { Format.dateTime(it) } ?: "—"),
                warning = a?.let(::warningOf) ?: rejected[item.id]?.let {
                    if (it.reason == DateExclusionReason.NOT_NUMERIC) Res.string.dates_warning_non_numeric_name.text() else Res.string.dates_warning_number_out_of_range.text()
                },
                blocking = a?.blocking ?: (item.id in rejected),
                // Conta solo l'intervallo: una data incompleta non toglie la selezione.
                checked = number != null && (allMode || selected.any { number in it }),
                checkable = editable && !allMode && number != null && locked.none { number in it },
            )
        }
    }

    private fun warningOf(a: DateAssignment): Localized? = when {
        DateWarning.OUT_OF_RANGE in a.warnings -> Res.string.dates_warning_out_of_range.text()
        DateWarning.DST_GAP in a.warnings -> Res.string.dates_warning_skipped_hour.text()
        DateWarning.DST_OVERLAP in a.warnings -> Res.string.dates_warning_repeated_hour.text(a.offset?.id ?: Res.string.dates_warning_offset_to_choose.text())
        DateWarning.DUPLICATE_NUMBER in a.warnings -> Res.string.dates_warning_duplicate_number.text()
        else -> null
    }

    private fun currentText(meta: MetadataSnapshot?): Localized = when {
        meta == null -> if (_state.value.metadataLoading) Res.string.dates_preview_reading.text() else Res.string.not_available.text()
        meta.captureDate != null -> raw(Format.dateTime(meta.captureDate!!))
        meta.error != null -> Res.string.not_available.text()
        else -> Res.string.not_available.text()
    }

    // ------------------------------------------------------------ Esecuzione

    fun requestApply() {
        val p = plan ?: return
        val snap = snapshot ?: return
        if (!editable || !p.canApply) return
        val ranges = if (allMode) {
            val r = rows.first()
            listOf(Res.string.dates_confirm_all_files.text(r.dateText, r.timeText))
        } else {
            rows.mapIndexed { i, r -> Res.string.dates_confirm_range.text(i + 1, r.fromText, r.toText, r.dateText, r.timeText) }
        }
        _state.update {
            it.copy(
                confirm = DatesConfirmUi(snap.folderName, p.assignments.size, ranges, p.exclusions.size, snap.revision),
            )
        }
    }

    fun cancelDialog() = _state.update { it.copy(confirm = null) }

    fun confirmApply() {
        val p = plan ?: return
        val snap = snapshot ?: return
        val confirm = _state.value.confirm ?: return
        if (confirm.revision != snap.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(Res.string.folder_changed_check_preview.text(), MessageKind.WARNING)
            return
        }
        cancelFlag.set(false)
        _state.update { it.copy(confirm = null, running = true, cancelling = false, result = null, progress = DatesProgressUi(0, p.assignments.size, null)) }
        recompute() // tutti i controlli si disattivano subito
        runJob = scope.launch {
            val outcome = try {
                applyDates(p, snap, metadata, cancelFlag) { pr ->
                    _state.update { it.copy(progress = DatesProgressUi(pr.done, pr.total, pr.currentFile)) }
                }
            } catch (e: OperationBusyException) {
                DatesOutcome(emptyList(), false, Res.string.error_operation_in_progress.text(), Localized.EMPTY)
            }
            // Lavoro concluso, anche in parte: non resta nulla in sospeso. Se non è partito, i valori restano.
            if (outcome.stale == null) { resetForm(); recompute() }
            _state.update { it.copy(running = false, cancelling = false, progress = null, result = resultUi(outcome)) }
            recompute()
        }
    }

    /** Annullamento cooperativo: si conclude il file in corso, poi ci si ferma. */
    fun cancelRun() {
        if (!_state.value.running) return
        cancelFlag.set(true)
        _state.update { it.copy(cancelling = true) }
    }

    /** Copia il registro nella lingua mostrata a schermo. */
    fun copyLog(language: Language) {
        val log = _state.value.result?.let { r -> (listOf(r.summary) + r.details + listOf(Localized.EMPTY, r.log)).joinLocalized("\n") } ?: return
        clipboard.copy(log[language])
        messages.show(Res.string.log_copied.text(), MessageKind.INFO)
    }

    fun dismissResult() = _state.update { it.copy(result = null) }

    private fun resultUi(o: DatesOutcome): DatesResultUi {
        o.stale?.let { return DatesResultUi(it, emptyList(), o.log, MessageKind.WARNING) }
        val updated = o.count(DateFileStatus.UPDATED)
        val already = o.count(DateFileStatus.ALREADY_CORRECT)
        val partial = o.count(DateFileStatus.PARTIAL)
        val errors = o.count(DateFileStatus.ERROR)
        val notDone = o.count(DateFileStatus.NOT_PROCESSED)
        val parts = buildList {
            add(if (updated == 1) Res.string.dates_result_updated_one.text() else Res.string.dates_result_updated_other.text(updated))
            if (already > 0) add(if (already == 1) Res.string.dates_result_already_correct_one.text() else Res.string.dates_result_already_correct_other.text(already))
            if (partial > 0) add(if (partial == 1) Res.string.dates_result_partial_one.text() else Res.string.dates_result_partial_other.text(partial))
            if (errors > 0) add(Res.string.dates_result_errors.text(errors))
            if (notDone > 0) add(if (notDone == 1) Res.string.dates_result_not_processed_one.text() else Res.string.dates_result_not_processed_other.text(notDone))
        }
        val summary = parts.joinLocalized(", ") + "." +
            if (o.cancelled) raw(" ") + Res.string.dates_result_cancelled.text() else Localized.EMPTY
        val details = o.results.filter { it.status != DateFileStatus.UPDATED && it.status != DateFileStatus.EXCLUDED || it.message != null }
            .map { r ->
                val label = when (r.status) {
                    DateFileStatus.UPDATED -> Res.string.dates_status_updated.text()
                    DateFileStatus.ALREADY_CORRECT -> Res.string.dates_status_already_correct.text()
                    DateFileStatus.EXCLUDED -> Res.string.dates_status_excluded.text()
                    DateFileStatus.ERROR -> Res.string.dates_status_error.text()
                    DateFileStatus.PARTIAL -> Res.string.dates_status_partial.text()
                    DateFileStatus.NOT_PROCESSED -> Res.string.dates_status_not_processed.text()
                }
                raw("${r.fileName}: ") + label + (r.message?.let { raw(" — ") + it } ?: Localized.EMPTY)
            }
        val kind = when {
            errors > 0 || partial > 0 -> MessageKind.ERROR
            o.cancelled || notDone > 0 -> MessageKind.WARNING
            else -> MessageKind.SUCCESS
        }
        return DatesResultUi(summary, details, o.log, kind)
    }

    fun close() = scope.cancel()
}
