package com.petito.lievestudio.presentation.dates

import com.petito.lievestudio.application.dates.DatesProgress
import com.petito.lievestudio.presentation.common.ProgressUi
import com.petito.lievestudio.domain.model.asShown
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.joinLocalized
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.application.dates.ApplyDates
import com.petito.lievestudio.application.dates.DatesHistory
import com.petito.lievestudio.application.dates.RestoreDates
import com.petito.lievestudio.application.dates.DateFileStatus
import com.petito.lievestudio.application.dates.DatesOutcome
import com.petito.lievestudio.application.dates.PreviewDates
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.domain.dates.DatePlan
import com.petito.lievestudio.domain.dates.DateRuleInput
import com.petito.lievestudio.domain.dates.DateRules
import com.petito.lievestudio.domain.dates.DateWarning
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.domain.dates.RuleField
import com.petito.lievestudio.domain.dates.RuleId
import com.petito.lievestudio.domain.dates.RuleIssue
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.dates.DateAssignment
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.ParseResult
import com.petito.lievestudio.presentation.common.SafeCanceller
import com.petito.lievestudio.presentation.common.SummaryUi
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
import org.jetbrains.compose.resources.StringResource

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
    /** Gli errori si vedono solo dal bordo rosso dei campi. */
    val dateError: Boolean,
    val timeError: Boolean,
    val fromError: Boolean,
    val toError: Boolean,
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

data class DatesConfirmUi(val count: Int, val revision: Long)


data class DatesUiState(
    val hasFolder: Boolean = false,
    /** Cartella caricata ma senza foto né video. */
    val noMedia: Boolean = false,
    val rows: List<DateRowUi> = emptyList(),
    val allMode: Boolean = false,
    val preview: List<DatePreviewRow> = emptyList(),
    val selectedCount: Int = 0,
    /** Almeno un file senza nome numerico: solo data e ora, valide per tutti i file nell'ordine della tabella. */
    val byPosition: Boolean = false,
    /** Il modulo si può compilare: cartella con foto o video, nessuna scrittura in corso. */
    val editable: Boolean = false,
    val canAddRange: Boolean = false,
    /** Valori diversi da quelli iniziali e non ancora scritti nei file. */
    val pending: Boolean = false,
    val notices: List<Localized> = emptyList(),
    val blockingText: Localized? = null,
    val needsOverlapChoice: Boolean = false,
    val overlapChoice: OverlapChoice? = null,
    val canApply: Boolean = false,
    /** File già aggiornati in questa cartella: si possono riavere le vecchie date. */
    val canRestore: Boolean = false,
    val metadataLoading: Boolean = false,
    val confirm: DatesConfirmUi? = null,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val progress: ProgressUi? = null,
    val summary: SummaryUi? = null,
) {
    val applyLabel: Localized get() = Res.string.update_files.text(Format.files(selectedCount))
}

/**
 * Datare: data della riga + ora + numero del file (o posizione, senza nomi numerici) in minuti. Il modulo non scrive
 * file al cambio di un campo; gli stessi calcolatori alimentano anteprima ed esecuzione.
 */
class DatesController(
    private val session: FolderSession,
    private val preview: PreviewDates,
    private val applyDates: ApplyDates,
    private val restoreDates: RestoreDates,
    private val history: DatesHistory,
    private val details: MediaDetailsCache,
    private val coordinator: OperationCoordinator,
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
    /** Senza nomi numerici: tutti i file aggiornati, non si propone altro finché non cambia data o ora. */
    private var completed = false
    private var snapshot: FolderSnapshot? = null
    private var metadata: Map<Path, MetadataSnapshot> = emptyMap()
    private var plan: DatePlan? = null
    /** Motivi dei file non riusciti nell'ultimo aggiornamento: si mostrano nella loro riga finché il file non cambia. */
    private var failures: Map<Any, Localized> = emptyMap()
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

    /** Toglie le modifiche non ancora applicate; se non ce ne sono, ripristina le vecchie date nei file. */
    fun discardChanges() {
        if (_state.value.running) return
        if (!_pending.value) return restore()
        resetForm()
        _state.update { it.copy(confirm = null) }
        changed()
    }

    private val editable: Boolean
        get() = snapshot?.items?.isNotEmpty() == true && !_state.value.running

    /** Senza nomi numerici non ci sono né intervalli né caselle. */
    private val byPosition: Boolean get() = snapshot?.let { DateRules.byPosition(it.items) } == true

    override fun cancelSafely() = cancelRun()

    private fun onSnapshot(snap: FolderSnapshot?) {
        val previous = snapshot
        val wasByPosition = byPosition
        val previousVersions = previous?.items.orEmpty().map(::versionOf).toSet()
        snapshot = snap
        if (snap == null) {
            metadata = emptyMap(); resetForm(); recompute(); return
        }
        // Nuova cartella, oppure modulo diverso perché sono cambiati i nomi: le modifiche non salvate si azzerano.
        if (previous?.sessionId != snap.sessionId || snap.items.isEmpty() || byPosition != wasByPosition) {
            resetForm()
            clearOutcome()
            completed = false
        }
        if (snap.items.size > previous?.items.orEmpty().size) completed = false // file nuovi, da aggiornare
        val confirm = _state.value.confirm
        if (confirm != null && confirm.revision != snap.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(Res.string.folder_changed_check_preview.text(), MessageKind.WARNING)
        }
        // Finché si rileggono, restano visibili le date già note dei file non cambiati (o in corso di aggiornamento).
        val known = snap.items.filter { _state.value.running || versionOf(it) in previousVersions }.map { snap.pathOf(it) }.toSet()
        metadata = details.peek(snap) ?: metadata.filterKeys { it in known }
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
     * Clic sulla casella di un file: cambia sempre quella casella, spostando gli estremi dell'intervallo attivo.
     * Accesa, si spegne: la prima sposta Da al file seguente, le altre spostano A al file precedente (un
     * intervallo non ha buchi, quindi si spengono anche le successive). Spenta, l'intervallo si allarga fino a lei.
     */
    fun toggleFile(fileId: MediaId) {
        val snap = snapshot ?: return
        if (!editable || allMode || byPosition) return
        val number = snap.byId(fileId)?.let(DateRules::numberOf) ?: return
        if (lockedNumbers().any { number in it }) return
        val row = rows.first { it.id == activeId }
        val range = rangeOf(row)
        val selected = if (range == null) emptyList() else snap.items.mapNotNull(DateRules::numberOf).filter { it in range }.distinct().sorted()
        val (from, to) = when {
            range == null || selected.isEmpty() -> number to number
            selected.size == 1 && number == selected.single() -> null to null
            number == selected.first() -> selected[1] to range.last
            number in range -> range.first to selected.last { it < number }
            number > range.first -> range.first to number
            else -> number to range.last
        }
        edit(activeId) { it.copy(fromText = from?.toString().orEmpty(), toText = to?.toString().orEmpty()) }
    }

    /** Cambia quando il file viene rinominato o modificato. */
    private fun versionOf(item: MediaItem): Any = Triple(item.fileName, item.sizeBytes, item.modifiedAt)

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
        if (!editable || byPosition) return
        allMode = enabled
        changed()
    }

    fun setOverlapChoice(choice: OverlapChoice) {
        if (!editable) return
        overlapChoice = choice
        recompute()
    }

    private fun edit(id: Long, change: (DateRowInput) -> DateRowInput) {
        if (!editable || id != (if (allMode) rows.first().id else activeId)) return
        rows = rows.map { if (it.id == id) change(it) else it }
        changed()
    }

    private fun clearOutcome() {
        failures = emptyMap()
        _state.update { it.copy(summary = null) }
    }

    /** Una nuova modifica chiude l'esito precedente. */
    private fun changed() {
        clearOutcome()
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

    private val proposing: Boolean get() = _pending.value || !completed

    private fun recompute() {
        val snap = snapshot
        val pending = allMode || rows.size > 1 || rows.first().copy(id = initial.id) != initial
        if (!pending && !byPosition) overlapChoice = null
        _pending.value = pending
        val rules = parsedRules()
        val busy = coordinator.isBusy
        if (snap == null) {
            plan = null
            _state.update {
                it.copy(hasFolder = false, noMedia = false, rows = rowUi(emptyList()), allMode = allMode, preview = emptyList(),
                    byPosition = false, editable = false, canAddRange = false, pending = pending, selectedCount = 0, canApply = false, canRestore = false, notices = emptyList(), blockingText = null)
            }
            return
        }
        // Senza nomi numerici i file sono sempre tutti coinvolti, finché non sono stati aggiornati.
        val p = preview(snap, rules, allMode, overlapChoice).let { if (it.byPosition && !proposing) it.copy(assignments = emptyList()) else it }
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
            p.hasGap -> Res.string.dates_error_skipped_hour.text()
            p.needsOverlapChoice -> Res.string.dates_error_repeated_hour.text()
            else -> null
        }
        _state.update {
            it.copy(
                hasFolder = true,
                noMedia = snap.items.isEmpty(),
                rows = rowUi(p.issues),
                allMode = allMode,
                preview = previewRows,
                selectedCount = previewRows.count { r -> r.checked },
                byPosition = p.byPosition,
                editable = editable,
                canAddRange = editable && !allMode && !p.byPosition && !p.hasBlockingIssues,
                pending = pending,
                notices = notices,
                blockingText = blocking,
                needsOverlapChoice = p.assignments.any { a -> DateWarning.DST_OVERLAP in a.warnings },
                overlapChoice = overlapChoice,
                canApply = p.canApply && snap.writable && !busy && !it.running,
                canRestore = snap.writable && !busy && !it.running && history.canRestore(snap),
            )
        }
    }

    private fun rowUi(issues: List<RuleIssue>): List<DateRowUi> {
        return rows.mapIndexed { i, input ->
            val id = RuleId(input.id)
            val mine = issues.filter { it.ruleId == id }
            fun bad(field: RuleField) = mine.any { (it is RuleIssue.Invalid && it.field == field) }
            val conflict = mine.any { it is RuleIssue.Inverted || it is RuleIssue.Overlap }
            val first = i == 0
            val active = if (allMode) first else input.id == activeId
            DateRowUi(
                input = input,
                index = i + 1,
                dateError = bad(RuleField.DATE),
                timeError = bad(RuleField.TIME),
                fromError = !allMode && (bad(RuleField.FROM) || conflict),
                toError = !allMode && (bad(RuleField.TO) || conflict),
                dateTimeEnabled = editable && active,
                boundsEnabled = editable && active && !allMode,
                removable = editable && !allMode && !first,
                active = active,
                activatable = editable && !allMode && !active,
            )
        }
    }

    /** Tutti i file, nell'ordine con cui ricevono le date. */
    private fun buildPreview(snap: FolderSnapshot, p: DatePlan): List<DatePreviewRow> {
        val assigned = p.assignments.associateBy { it.item.id }
        val locked = lockedNumbers()
        val selected = rows.mapNotNull(::rangeOf)
        return DateRules.ordered(snap.items).map { item ->
            val number = DateRules.numberOf(item)
            val a = assigned[item.id]
            val meta = metadata[snap.pathOf(item)]
            DatePreviewRow(
                id = item.id,
                fileName = item.fileName.asShown(),
                path = snap.pathOf(item),
                kind = item.kind,
                thumbnailKey = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}",
                current = currentText(meta),
                currentSource = meta?.captureSource,
                fileModified = meta?.fileModifyDate,
                next = raw(a?.target?.let { Format.dateTime(it) } ?: "—"),
                warning = failures[versionOf(item)] ?: a?.let(::warningOf),
                blocking = versionOf(item) in failures || a?.blocking == true,
                // Conta solo l'intervallo: una data incompleta non toglie la selezione.
                checked = if (p.byPosition) proposing else allMode || selected.any { number!! in it },
                checkable = editable && !allMode && !p.byPosition && locked.none { number!! in it },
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
        _state.update { it.copy(confirm = DatesConfirmUi(p.assignments.size, snap.revision)) }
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
        run(Res.string.dates_updating, p.assignments.size, ::summary) { onProgress ->
            applyDates(p, snap, metadata, cancelFlag, onProgress).also {
                if (p.byPosition) completed = it.complete
                // Lavoro concluso, anche in parte: non resta nulla in sospeso. Se non è partito, i valori restano;
                // restano anche se manca qualche file senza numero, così si riprova con le stesse date.
                if (it.stale == null && (!p.byPosition || completed)) resetForm()
            }
        }
    }

    /** Riporta nei file le date che avevano prima degli aggiornamenti fatti in questa cartella. */
    private fun restore() {
        val snap = snapshot ?: return
        if (!_state.value.canRestore) return
        run(Res.string.dates_restoring, history.match(snap).count { it.second != null }, ::restoreSummary) { onProgress ->
            restoreDates(snap, cancelFlag, onProgress).also { if (it.stale == null) completed = false }
        }
    }

    private fun run(
        label: StringResource,
        total: Int,
        summaryOf: (DatesOutcome) -> SummaryUi,
        work: suspend (onProgress: (DatesProgress) -> Unit) -> DatesOutcome,
    ) {
        val sessionId = snapshot?.sessionId
        cancelFlag.set(false)
        clearOutcome()
        _state.update { it.copy(confirm = null, running = true, cancelling = false, progress = progress(label, DatesProgress(0, total, null))) }
        recompute() // tutti i controlli si disattivano subito
        runJob = scope.launch {
            val outcome = try {
                work { pr -> _state.update { it.copy(progress = progress(label, pr)) } }
            } catch (e: OperationBusyException) {
                DatesOutcome(emptyList(), false, Res.string.error_operation_in_progress.text())
            }
            // La cartella è già stata riletta: la tabella riparte con le date nuove insieme all'esito.
            session.currentSnapshot?.let { if (it.sessionId == sessionId && it.revision != snapshot?.revision) onSnapshot(it) }
            // Una nuova rilettura della cartella annulla la lettura in corso e ne avvia un'altra: si attende l'ultima.
            while (metadataJob?.isActive == true) metadataJob?.join()
            val reasons = outcome.results.associate { it.fileName to it.message }
            failures = buildMap { snapshot?.items?.forEach { item -> reasons[item.fileName]?.let { put(versionOf(item), it) } } }
            if (snapshot?.sessionId == sessionId) _state.update { it.copy(summary = summaryOf(outcome)) }
            _state.update { it.copy(running = false, cancelling = false, progress = null) }
            recompute()
        }
    }

    private fun progress(label: StringResource, p: DatesProgress): ProgressUi {
        val text = label.text((p.done + 1).coerceAtMost(p.total), p.total)
        val file = p.currentFile?.let { raw("  ·  " + it.asShown()) } ?: Localized.EMPTY
        return ProgressUi(text + file, if (p.total == 0) 0f else p.done.toFloat() / p.total)
    }

    /** Annullamento cooperativo: si conclude il file in corso, poi ci si ferma. */
    fun cancelRun() {
        if (!_state.value.running) return
        cancelFlag.set(true)
        _state.update { it.copy(cancelling = true) }
    }

    private fun summary(o: DatesOutcome): SummaryUi {
        o.stale?.let { return SummaryUi(it, MessageKind.WARNING) }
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
        val text = parts.joinLocalized(", ") + "." +
            if (o.cancelled) raw(" ") + Res.string.dates_result_cancelled.text() else Localized.EMPTY
        val kind = when {
            errors > 0 || partial > 0 -> MessageKind.ERROR
            o.cancelled || notDone > 0 -> MessageKind.WARNING
            else -> MessageKind.SUCCESS
        }
        return SummaryUi(text, kind)
    }

    private fun restoreSummary(o: DatesOutcome): SummaryUi {
        o.stale?.let { return SummaryUi(it, MessageKind.WARNING) }
        val errors = o.count(DateFileStatus.ERROR)
        var text = Res.string.dates_restored.text(Format.files(o.count(DateFileStatus.UPDATED)))
        if (errors > 0) text += raw(" ") + Res.string.dates_result_errors.text(errors) + raw(".")
        if (o.skipped > 0) text += raw(" ") + Res.string.dates_restore_skipped.text(o.skipped)
        if (o.cancelled) text += raw(" ") + Res.string.dates_restore_cancelled.text()
        val kind = when {
            errors > 0 -> MessageKind.ERROR
            o.cancelled || o.skipped > 0 -> MessageKind.WARNING
            else -> MessageKind.SUCCESS
        }
        return SummaryUi(text, kind)
    }

    fun close() = scope.cancel()
}
