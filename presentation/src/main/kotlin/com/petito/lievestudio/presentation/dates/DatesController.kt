package com.petito.lievestudio.presentation.dates

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.loc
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
import com.petito.lievestudio.application.port.ZoneProvider
import com.petito.lievestudio.domain.dates.DateExclusionReason
import com.petito.lievestudio.domain.dates.DatePlan
import com.petito.lievestudio.domain.dates.DateRuleInput
import com.petito.lievestudio.domain.dates.DateWarning
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.domain.dates.RuleField
import com.petito.lievestudio.domain.dates.RuleId
import com.petito.lievestudio.domain.dates.RuleIssue
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.presentation.common.FolderChangeGuard
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.Navigation
import com.petito.lievestudio.presentation.common.ParseResult
import com.petito.lievestudio.presentation.common.SafeCanceller
import com.petito.lievestudio.presentation.common.Tab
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
import java.time.ZoneId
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
    val matches: Int?,
    /** Con ALL: solo data e ora della prima riga restano attive. */
    val dateTimeEnabled: Boolean,
    val boundsEnabled: Boolean,
    val removable: Boolean,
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
    val excluded: Boolean,
)

data class DatesConfirmUi(
    val folderName: String,
    val count: Int,
    val ranges: List<Localized>,
    val excluded: Int,
    val zone: Localized,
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
    val rows: List<DateRowUi> = emptyList(),
    val allMode: Boolean = false,
    val preview: List<DatePreviewRow> = emptyList(),
    val selectedCount: Int = 0,
    val nonNumericCount: Int = 0,
    val allIncomplete: Boolean = false,
    val notices: List<Localized> = emptyList(),
    val blockingText: Localized? = null,
    val zoneLabel: Localized = Localized.EMPTY,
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
    val applyLabel: Localized get() = loc("Aggiorna ", "Update ") + Format.files(selectedCount)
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
    private val zoneProvider: ZoneProvider,
    private val coordinator: OperationCoordinator,
    private val clipboard: ClipboardPort,
    private val navigation: Navigation,
    private val messages: MessageCenter,
    dispatchers: AppDispatchers,
    private val today: () -> LocalDate = { LocalDate.now() },
) : FolderChangeGuard, SafeCanceller {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(DatesUiState())
    val state: StateFlow<DatesUiState> = _state.asStateFlow()

    private var nextId = 1L
    private var rows: List<DateRowInput> = listOf(initialRow())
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

    override fun folderChangeWarning(): Localized? {
        val r = rows
        val pristine = !allMode && r.size == 1 && r[0].fromText.isBlank() && r[0].toText.isBlank() && r[0].timeText == "12:00"
        return if (pristine) null else loc("Gli intervalli inseriti in Date e orari verranno azzerati.", "The ranges entered in Dates and times will be cleared.")
    }

    override fun cancelSafely() = cancelRun()

    private fun onSnapshot(snap: FolderSnapshot?) {
        val previous = snapshot
        snapshot = snap
        if (snap == null) {
            metadata = emptyMap(); recompute(); return
        }
        if (previous?.sessionId != snap.sessionId) {
            // Nuova cartella: una riga, ALL non selezionato.
            rows = listOf(initialRow()); allMode = false; overlapChoice = null
            _state.update { it.copy(result = null) }
        }
        val confirm = _state.value.confirm
        if (confirm != null && confirm.revision != snap.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(loc("La cartella è cambiata. Controlla la nuova anteprima.", "The folder has changed. Check the new preview."), MessageKind.WARNING)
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

    /** Nuovo gruppo indipendente: Da = A precedente + 1, A da completare. */
    fun addRow() {
        if (allMode || _state.value.running) return
        val last = rows.last()
        val from = Format.parseBound(last.toText).valueOrNull()?.plus(1)?.toString() ?: ""
        rows = rows + DateRowInput(nextId++, last.dateText, last.timeText, from, "")
        recompute()
    }

    /** Rimuove solo la riga indicata; l'unica riga iniziale non si rimuove. */
    fun removeRow(id: Long) {
        if (allMode || rows.size <= 1 || rows.first().id == id) return
        rows = rows.filter { it.id != id }
        recompute()
    }

    /** ALL conserva in memoria i valori: togliendolo il modulo torna com'era e si rivalida. */
    fun setAll(enabled: Boolean) {
        if (_state.value.running) return
        allMode = enabled
        recompute()
    }

    fun setOverlapChoice(choice: OverlapChoice) {
        overlapChoice = choice
        recompute()
    }

    fun useRanges() = setAll(false)

    fun goToNumbering() = navigation.select(Tab.NUMBERING)

    private fun edit(id: Long, change: (DateRowInput) -> DateRowInput) {
        if (_state.value.running) return
        rows = rows.map { if (it.id == id) change(it) else it }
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
        val zone: ZoneId = zoneProvider.zone()
        val rules = parsedRules()
        val busy = coordinator.isBusy
        if (snap == null) {
            plan = null
            _state.update {
                it.copy(hasFolder = false, rows = rowUi(rules, emptyList(), emptyMap()), allMode = allMode, preview = emptyList(),
                    selectedCount = 0, canApply = false, notices = emptyList(), blockingText = null, zoneLabel = zoneLabel(zone))
            }
            return
        }
        val p = preview(snap, rules, allMode, overlapChoice)
        plan = p
        val indexOf = rows.mapIndexed { i, r -> RuleId(r.id) to i + 1 }.toMap()
        val previewRows = buildPreview(snap, p)
        val notices = mutableListOf<Localized>()
        if (p.nonNumericCount > 0) {
            notices += if (p.nonNumericCount == 1) loc("1 file non ha un nome numerico. Controlla l'elenco.", "1 file does not have a numeric name. Check the list.")
            else loc("${p.nonNumericCount} file non hanno un nome numerico. Controlla l'elenco.", "${p.nonNumericCount} files do not have a numeric name. Check the list.")
        }
        if (p.assignments.any { DateWarning.DUPLICATE_NUMBER in it.warnings }) {
            notices += loc(
                "Alcuni numeri sono duplicati (es. 3.JPG e 3.MOV, oppure 3 e 003): riceveranno lo stesso istante.",
                "Some numbers are duplicated (e.g. 3.JPG and 3.MOV, or 3 and 003): they will get the same date and time.",
            )
        }
        p.issues.filterIsInstance<RuleIssue.NoMatches>().forEach {
            notices += loc("L'intervallo ${indexOf[it.ruleId]} non corrisponde a nessun file.", "Range ${indexOf[it.ruleId]} does not match any file.")
        }
        val blocking = when {
            p.allModeIncomplete -> loc(
                "ALL non può coprire tutti i file compatibili: ${p.nonNumericCount} senza nome numerico. " +
                    "Vai a Rinomina per numerarli oppure usa gli intervalli.",
                "ALL cannot cover every compatible file: ${p.nonNumericCount} without a numeric name. " +
                    "Go to Rename to number them, or use ranges.",
            )
            p.hasGap -> loc(
                "Un orario cade nell'ora che non esiste per il passaggio all'ora legale. Scegli un altro orario.",
                "A time falls in the hour skipped when daylight saving time starts. Choose another time.",
            )
            p.needsOverlapChoice -> loc(
                "Un orario cade nell'ora ripetuta per il ritorno all'ora solare: scegli quale offset usare.",
                "A time falls in the hour repeated when daylight saving time ends: choose which offset to use.",
            )
            else -> null
        }
        _state.update {
            it.copy(
                hasFolder = true,
                rows = rowUi(rules, p.issues, p.matchCounts),
                allMode = allMode,
                preview = previewRows,
                selectedCount = p.assignments.size,
                nonNumericCount = p.nonNumericCount,
                allIncomplete = p.allModeIncomplete,
                notices = notices,
                blockingText = blocking,
                zoneLabel = zoneLabel(zone),
                needsOverlapChoice = p.assignments.any { a -> DateWarning.DST_OVERLAP in a.warnings },
                overlapChoice = overlapChoice,
                canApply = p.canApply && snap.writable && !busy,
            )
        }
    }

    private fun zoneLabel(zone: ZoneId): Localized {
        val offset = zone.rules.getOffset(java.time.Instant.now())
        return loc("Fuso orario: ", "Time zone: ") + "${zone.id} (UTC${offset.id.replace("Z", "+00:00")})"
    }

    private fun rowUi(rules: List<DateRuleInput>, issues: List<RuleIssue>, matches: Map<RuleId, Int>): List<DateRowUi> {
        val indexOf = rules.mapIndexed { i, r -> r.id to i + 1 }.toMap()
        return rows.mapIndexed { i, input ->
            val id = RuleId(input.id)
            val mine = issues.filter { it.ruleId == id }
            fun bad(field: RuleField) = mine.any { (it is RuleIssue.Invalid && it.field == field) }
            val overlaps = mine.filterIsInstance<RuleIssue.Overlap>()
            val inverted = mine.any { it is RuleIssue.Inverted }
            val messages = buildList {
                if (bad(RuleField.DATE)) add(loc("Data non valida: usa GG/MM/AAAA.", "Invalid date: use DD/MM/YYYY."))
                if (bad(RuleField.TIME)) add(loc("Ora non valida: usa HH:mm (24 ore).", "Invalid time: use HH:mm (24-hour)."))
                if (bad(RuleField.FROM) || bad(RuleField.TO)) add(loc("Gli estremi devono essere numeri interi non negativi.", "Range limits must be non-negative whole numbers."))
                if (inverted) add(loc("Da deve essere minore o uguale ad A.", "From must be less than or equal to To."))
                overlaps.forEach { add(loc(
                    "Il numero ${it.number} appare negli intervalli ${indexOf[it.ruleId]} e ${indexOf[it.otherRuleId]}.",
                    "Number ${it.number} appears in ranges ${indexOf[it.ruleId]} and ${indexOf[it.otherRuleId]}.",
                )) }
            }
            val first = i == 0
            DateRowUi(
                input = input,
                index = i + 1,
                dateError = bad(RuleField.DATE),
                timeError = bad(RuleField.TIME),
                fromError = !allMode && (bad(RuleField.FROM) || inverted || overlaps.isNotEmpty()),
                toError = !allMode && (bad(RuleField.TO) || inverted || overlaps.isNotEmpty()),
                messages = if (allMode && !first) emptyList() else messages,
                matches = if (allMode) null else matches[id],
                dateTimeEnabled = !allMode || first,
                boundsEnabled = !allMode,
                removable = !allMode && !first,
            )
        }
    }

    private fun buildPreview(snap: FolderSnapshot, p: DatePlan): List<DatePreviewRow> {
        val out = ArrayList<DatePreviewRow>(p.assignments.size + p.exclusions.size)
        p.assignments.forEach { a ->
            val meta = metadata[snap.pathOf(a.item)]
            val warning = when {
                DateWarning.OUT_OF_RANGE in a.warnings -> loc("Data fuori dal dominio supportato", "Date outside the supported range")
                DateWarning.DST_GAP in a.warnings -> loc("Ora inesistente (ora legale)", "Non-existent time (daylight saving)")
                DateWarning.DST_OVERLAP in a.warnings -> loc("Ora ripetuta: offset ", "Repeated hour: offset ") + (a.offset?.id?.let(::raw) ?: loc("da scegliere", "to be chosen"))
                DateWarning.DUPLICATE_NUMBER in a.warnings -> loc("Numero duplicato", "Duplicate number")
                else -> null
            }
            out += DatePreviewRow(
                id = a.item.id,
                fileName = a.item.fileName,
                path = snap.pathOf(a.item),
                kind = a.item.kind,
                thumbnailKey = "${snap.sessionId}:${a.item.id}:${a.item.sizeBytes}:${a.item.modifiedAt}",
                current = currentText(meta),
                currentSource = meta?.captureSource,
                fileModified = meta?.fileModifyDate,
                next = raw(a.target?.let { Format.dateTime(it) } ?: "—"),
                warning = warning,
                blocking = a.blocking,
                excluded = false,
            )
        }
        // In modalità ALL i nomi non numerici sono mostrati ed evidenziati; con gli intervalli sono elencati come esclusi.
        p.exclusions.filter { it.reason != DateExclusionReason.NO_RULE }.forEach { e ->
            val meta = metadata[snap.pathOf(e.item)]
            out += DatePreviewRow(
                id = e.item.id,
                fileName = e.item.fileName,
                path = snap.pathOf(e.item),
                kind = e.item.kind,
                thumbnailKey = "${snap.sessionId}:${e.item.id}:${e.item.sizeBytes}:${e.item.modifiedAt}",
                current = currentText(meta),
                currentSource = meta?.captureSource,
                fileModified = meta?.fileModifyDate,
                next = loc("Escluso", "Excluded"),
                warning = if (e.reason == DateExclusionReason.NOT_NUMERIC) loc("Nome non numerico", "Non-numeric name") else loc("Numero fuori dominio", "Number out of range"),
                blocking = p.allMode,
                excluded = true,
            )
        }
        return out
    }

    private fun currentText(meta: MetadataSnapshot?): Localized = when {
        meta == null -> if (_state.value.metadataLoading) loc("Lettura…", "Reading…") else loc("Non disponibile", "Not available")
        meta.captureDate != null -> raw(Format.dateTime(meta.captureDate!!))
        meta.error != null -> loc("Non disponibile", "Not available")
        else -> loc("Non disponibile", "Not available")
    }

    // ------------------------------------------------------------ Esecuzione

    fun requestApply() {
        val p = plan ?: return
        val snap = snapshot ?: return
        if (!p.canApply) return
        val ranges = if (allMode) {
            val r = rows.first()
            listOf(raw("ALL · ${r.dateText} ${r.timeText}"))
        } else {
            rows.mapIndexed { i, r -> loc("Intervallo", "Range") + " ${i + 1}: ${r.fromText}–${r.toText} · ${r.dateText} ${r.timeText}" }
        }
        _state.update {
            it.copy(
                confirm = DatesConfirmUi(snap.folderName, p.assignments.size, ranges, p.exclusions.size,
                    zoneLabel(p.zone), snap.revision),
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
            messages.show(loc("La cartella è cambiata. Controlla la nuova anteprima.", "The folder has changed. Check the new preview."), MessageKind.WARNING)
            return
        }
        cancelFlag.set(false)
        _state.update { it.copy(confirm = null, running = true, cancelling = false, result = null, progress = DatesProgressUi(0, p.assignments.size, null)) }
        runJob = scope.launch {
            val outcome = try {
                applyDates(p, snap, metadata, cancelFlag) { pr ->
                    _state.update { it.copy(progress = DatesProgressUi(pr.done, pr.total, pr.currentFile)) }
                }
            } catch (e: OperationBusyException) {
                DatesOutcome(emptyList(), false, loc("Un'altra operazione è in corso.", "Another operation is in progress."), Localized.EMPTY)
            }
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
        messages.show(loc("Registro copiato. Può contenere nomi di file e percorsi personali.", "Log copied. It may contain personal file names and paths."), MessageKind.INFO)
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
            add(loc("$updated ${if (updated == 1) "aggiornato" else "aggiornati"}", "$updated updated"))
            if (already > 0) add(loc("$already già ${if (already == 1) "corretto" else "corretti"}", "$already already correct"))
            if (partial > 0) add(loc("$partial ${if (partial == 1) "parziale" else "parziali"}", "$partial partial"))
            if (errors > 0) add(loc("$errors con errore", "$errors failed"))
            if (notDone > 0) add(loc("$notDone non ${if (notDone == 1) "elaborato" else "elaborati"}", "$notDone not processed"))
        }
        val summary = parts.joinLocalized(", ") + "." +
            if (o.cancelled) loc(" Operazione annullata: le date già scritte restano.", " Operation cancelled: dates already written are kept.") else Localized.EMPTY
        val details = o.results.filter { it.status != DateFileStatus.UPDATED && it.status != DateFileStatus.EXCLUDED || it.message != null }
            .map { r ->
                val label = when (r.status) {
                    DateFileStatus.UPDATED -> loc("aggiornato", "updated")
                    DateFileStatus.ALREADY_CORRECT -> loc("già corretto", "already correct")
                    DateFileStatus.EXCLUDED -> loc("escluso", "excluded")
                    DateFileStatus.ERROR -> loc("errore", "error")
                    DateFileStatus.PARTIAL -> loc("parziale", "partial")
                    DateFileStatus.NOT_PROCESSED -> loc("non elaborato", "not processed")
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
