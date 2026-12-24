package com.petito.lievestudio.presentation.numbering

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.numbering.ApplyRenamePlan
import com.petito.lievestudio.application.numbering.BuildRenamePlan
import com.petito.lievestudio.application.numbering.RenameHistory
import com.petito.lievestudio.application.numbering.RenameOutcome
import com.petito.lievestudio.application.numbering.UndoRenames
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.domain.model.ExclusionReason
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.numbering.MediaOrdering
import com.petito.lievestudio.domain.numbering.RenameConflict
import com.petito.lievestudio.domain.numbering.RenamePlan
import com.petito.lievestudio.domain.numbering.StartOrder
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MediaDetailsCache
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.PendingChanges
import com.petito.lievestudio.strings.Strings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.time.LocalDateTime

val StartOrder.label: Localized
    get() = when (this) {
        StartOrder.NAME -> Strings.order_name
        StartOrder.CREATION_DATE -> Strings.order_creation_date
        StartOrder.MODIFICATION_DATE -> Strings.order_modification_date
        StartOrder.CAPTURE_DATE -> Strings.order_capture_date
    }

data class NumberingRowUi(
    val id: MediaId,
    val position: Int,
    val currentName: String,
    val newName: String,
    val kind: MediaKind,
    val path: Path,
    val thumbnailKey: String,
    val changes: Boolean,
    val conflict: Boolean,
    val compressedCopy: Boolean,
    val missingSortKey: Boolean,
)

data class RenameConfirmUi(
    val folderName: String,
    val orderLabel: Localized,
    val changed: Int,
    val unchanged: Int,
    val revision: Long,
)

enum class StatusKind { OK, WARNING, ERROR, INFO }

data class NumberingUiState(
    val hasFolder: Boolean = false,
    val order: StartOrder = StartOrder.NAME,
    val loadingOrder: Boolean = false,
    val manualEdits: Boolean = false,
    val rows: List<NumberingRowUi> = emptyList(),
    val changedCount: Int = 0,
    val unchangedCount: Int = 0,
    val status: Localized = Localized.EMPTY,
    val statusKind: StatusKind = StatusKind.INFO,
    val warnings: List<Localized> = emptyList(),
    val canRename: Boolean = false,
    /** Ripristino di nomi e ordine: disponibile con una cartella caricata, tranne durante un'altra operazione. */
    val canUndo: Boolean = false,
    val running: Boolean = false,
    val confirm: RenameConfirmUi? = null,
    val undoConfirm: Int? = null,
    val pendingOrder: StartOrder? = null,
) {
    val renameLabel: Localized get() = Strings.rename_apply(Format.files(changedCount))
}

/**
 * Rinomina: sequenza unica 1..N di foto e video. Nessuna scrittura durante l'anteprima; il piano
 * si ricalcola a ogni modifica e viene congelato solo alla conferma.
 */
class NumberingController(
    private val session: FolderSession,
    private val buildPlan: BuildRenamePlan,
    private val applyPlan: ApplyRenamePlan,
    private val undoRenames: UndoRenames,
    private val history: RenameHistory,
    private val details: MediaDetailsCache,
    private val coordinator: OperationCoordinator,
    private val messages: MessageCenter,
    dispatchers: AppDispatchers,
) : PendingChanges {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(NumberingUiState())
    val state: StateFlow<NumberingUiState> = _state.asStateFlow()
    private val _pending = MutableStateFlow(false)
    override val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private var snapshot: FolderSnapshot? = null
    private var ordered: List<MediaId> = emptyList()
    private var captureDates: Map<MediaId, LocalDateTime?> = emptyMap()
    private var plan: RenamePlan? = null
    private var resortAfterRename = false
    private var orderJob: Job? = null
    private var lastResult: Pair<Localized, StatusKind>? = null

    init {
        scope.launch {
            session.state.collect { s ->
                val snap = s.snapshot
                if (snap?.sessionId != snapshot?.sessionId || snap?.revision != snapshot?.revision) onSnapshot(snap)
            }
        }
        scope.launch {
            combine(history.last, coordinator.active) { h, op -> h to op }.collect { if (snapshot != null) rebuild() }
        }
    }

    private fun onSnapshot(snap: FolderSnapshot?) {
        val previous = snapshot
        snapshot = snap
        if (snap == null) {
            ordered = emptyList(); plan = null
            _state.value = NumberingUiState()
            _pending.value = false
            return
        }
        val sameSession = previous?.sessionId == snap.sessionId
        if (!sameSession) {
            captureDates = emptyMap()
            lastResult = null
            _state.update { it.copy(order = StartOrder.NAME, manualEdits = false, confirm = null, undoConfirm = null, pendingOrder = null) }
            ordered = MediaOrdering.sort(snap.items, StartOrder.NAME).map { it.id }
        } else if (resortAfterRename || !_state.value.manualEdits) {
            resortAfterRename = false
            if (_state.value.order == StartOrder.CAPTURE_DATE) loadCaptureDates(snap)
            ordered = MediaOrdering.sort(snap.items, _state.value.order, captureDates).map { it.id }
            if (_state.value.manualEdits) _state.update { it.copy(manualEdits = false) }
        } else {
            // Modifica esterna con correzioni manuali: si conserva l'ordine noto, i nuovi elementi in coda.
            val present = snap.items.map { it.id }.toSet()
            val kept = ordered.filter { it in present }
            val added = MediaOrdering.sort(snap.items.filter { it.id !in kept.toSet() }, _state.value.order, captureDates).map { it.id }
            ordered = kept + added
        }
        // Un'anteprima confermata su una revisione superata non è più valida.
        val confirm = _state.value.confirm
        if (confirm != null && confirm.revision != snap.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(Strings.folder_changed_check_preview, MessageKind.WARNING)
        }
        rebuild()
    }

    /** Contano solo le modifiche dell'utente alla sequenza, non i nuovi nomi proposti all'apertura. */
    private fun updatePending(snap: FolderSnapshot) {
        _pending.value = _state.value.order != StartOrder.NAME ||
            ordered != MediaOrdering.sort(snap.items, StartOrder.NAME).map { it.id }
    }

    override fun discardChanges() {
        lastResult = null
        resetOrder()
        _state.update { it.copy(confirm = null, undoConfirm = null, pendingOrder = null) }
        rebuild()
    }

    private fun rebuild() {
        val snap = snapshot ?: return
        updatePending(snap)
        val items = ordered.mapNotNull { snap.byId(it) }
        val p = buildPlan(snap, items)
        plan = p
        val conflictIds = p.conflictingIds()
        val missing = MediaOrdering.missingKeys(items, _state.value.order, captureDates)
        val rows = p.entries.map { e ->
            val item = snap.byId(e.id)!!
            NumberingRowUi(
                id = e.id,
                position = e.position,
                currentName = e.originalName,
                newName = e.targetName,
                kind = item.kind,
                path = snap.pathOf(item),
                thumbnailKey = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}",
                changes = e.changes,
                conflict = e.id in conflictIds,
                compressedCopy = item.isCompressedCopy,
                missingSortKey = e.id in missing,
            )
        }
        val busy = coordinator.isBusy
        val (status, kind) = statusFor(p, snap)
        _state.update {
            it.copy(
                hasFolder = true,
                rows = rows,
                changedCount = p.changedCount,
                unchangedCount = p.unchangedCount,
                status = status,
                statusKind = kind,
                warnings = warningsFor(snap, missing.size),
                canRename = p.canApply && snap.writable && !busy,
                canUndo = !busy,
                running = busy && it.running,
            )
        }
    }

    private fun statusFor(p: RenamePlan, snap: FolderSnapshot): Pair<Localized, StatusKind> {
        return when {
            snap.items.isEmpty() -> Strings.rename_no_files to StatusKind.INFO
            !snap.writable -> Strings.error_folder_not_writable to StatusKind.ERROR
            p.conflicts.isNotEmpty() -> {
                val n = p.conflicts.size
                val text = if (p.conflicts.all { it is RenameConflict.OccupiedByForeign }) {
                    if (n == 1) Strings.rename_names_taken_one
                    else Strings.rename_names_taken_other(n)
                } else {
                    p.conflicts.joinToString { it.targetName }.let { names -> Strings.rename_conflicts(names) }
                }
                text to StatusKind.ERROR
            }
            lastResult != null -> lastResult!!
            p.changedCount == 0 -> Strings.rename_all_correct to StatusKind.OK
            else -> Strings.rename_no_conflicts to StatusKind.OK
        }
    }

    private fun warningsFor(snap: FolderSnapshot, missingKeys: Int): List<Localized> {
        val out = mutableListOf<Localized>()
        val byBase = snap.items.groupBy { it.baseName.lowercase() }
        val livePairs = byBase.values.count { g -> g.any { it.kind == MediaKind.PHOTO } && g.any { it.kind == MediaKind.VIDEO } }
        if (livePairs > 0) {
            out += if (livePairs == 1) {
                Strings.rename_live_photos_one
            } else {
                Strings.rename_live_photos_other(livePairs)
            }
        }
        val sidecars = snap.excluded.count { it.reason == ExclusionReason.SIDECAR }
        if (sidecars > 0) out += if (sidecars == 1) {
            Strings.rename_sidecars_one
        } else {
            Strings.rename_sidecars_other(sidecars)
        }
        val compressed = snap.items.count { it.isCompressedCopy }
        if (compressed > 0) {
            out += if (compressed == 1) {
                Strings.rename_compressed_copies_one
            } else {
                Strings.rename_compressed_copies_other(compressed)
            }
        }
        if (missingKeys > 0) out += Strings.rename_missing_dates(Format.files(missingKeys))
        return out
    }

    // ------------------------------------------------------------ Ordine

    fun selectOrder(order: StartOrder) {
        if (order == _state.value.order && !_state.value.manualEdits) return
        if (_state.value.manualEdits) {
            _state.update { it.copy(pendingOrder = order) }
            return
        }
        applyOrder(order)
    }

    fun confirmOrderChange() {
        val order = _state.value.pendingOrder ?: return
        _state.update { it.copy(pendingOrder = null) }
        applyOrder(order)
    }

    fun cancelOrderChange() = _state.update { it.copy(pendingOrder = null) }

    private fun applyOrder(order: StartOrder) {
        val snap = snapshot ?: return
        lastResult = null
        _state.update { it.copy(order = order, manualEdits = false) }
        if (order == StartOrder.CAPTURE_DATE) {
            loadCaptureDates(snap)
        } else {
            ordered = MediaOrdering.sort(snap.items, order, captureDates).map { it.id }
            rebuild()
        }
    }

    private fun loadCaptureDates(snap: FolderSnapshot) {
        orderJob?.cancel()
        _state.update { it.copy(loadingOrder = true) }
        updatePending(snap)
        orderJob = scope.launch {
            val meta = details.get(snap)
            if (snapshot?.revision != snap.revision) return@launch // risposta obsoleta
            captureDates = snap.items.associate { it.id to meta[snap.pathOf(it)]?.captureDate }
            if (_state.value.order == StartOrder.CAPTURE_DATE && !_state.value.manualEdits) {
                ordered = MediaOrdering.sort(snap.items, StartOrder.CAPTURE_DATE, captureDates).map { it.id }
            }
            _state.update { it.copy(loadingOrder = false) }
            rebuild()
        }
    }

    /** Inverte una volta la sequenza visibile, incluse le correzioni manuali. */
    fun invert() {
        ordered = ordered.reversed()
        orderEdited()
    }

    fun move(id: MediaId, toIndex: Int) {
        val from = ordered.indexOf(id)
        if (from < 0) return
        val target = toIndex.coerceIn(0, ordered.lastIndex)
        if (target == from) return
        ordered = ordered.toMutableList().apply { add(target, removeAt(from)) }
        orderEdited()
    }

    /** Riportare a mano la sequenza com'era equivale ad annullare la correzione. */
    private fun orderEdited() {
        val snap = snapshot ?: return
        lastResult = null
        val manual = ordered != MediaOrdering.sort(snap.items, _state.value.order, captureDates).map { it.id }
        _state.update { it.copy(manualEdits = manual) }
        rebuild()
    }

    fun moveUp(id: MediaId) = move(id, ordered.indexOf(id) - 1)
    fun moveDown(id: MediaId) = move(id, ordered.indexOf(id) + 1)

    // ------------------------------------------------------------ Rinomina

    fun requestRename() {
        val p = plan ?: return
        val snap = snapshot ?: return
        if (!p.canApply) return
        _state.update {
            it.copy(confirm = RenameConfirmUi(snap.folderName, if (it.manualEdits) Strings.order_manual else it.order.label, p.changedCount, p.unchangedCount, snap.revision))
        }
    }

    fun cancelDialogs() = _state.update { it.copy(confirm = null, undoConfirm = null, pendingOrder = null) }

    fun confirmRename() {
        val p = plan ?: return
        val confirm = _state.value.confirm ?: return
        if (confirm.revision != p.revision) {
            _state.update { it.copy(confirm = null) }
            messages.show(Strings.folder_changed_check_preview, MessageKind.WARNING)
            return
        }
        _state.update { it.copy(confirm = null, running = true, canRename = false, canUndo = false) }
        scope.launch {
            val outcome = try {
                resortAfterRename = true
                applyPlan(p)
            } catch (e: OperationBusyException) {
                resortAfterRename = false
                RenameOutcome.Blocked(Strings.error_operation_in_progress)
            }
            report(outcome, undo = false)
        }
    }

    /** Con file già rinominati chiede conferma; altrimenti ripristina subito l'ordine iniziale. */
    fun requestUndo() {
        if (snapshot == null) return
        val last = history.last.value
        when {
            last != null -> _state.update { it.copy(undoConfirm = last.moves.size) }
            else -> {
                val before = ordered
                val wasDefault = _state.value.order == StartOrder.NAME
                resetOrder()
                lastResult = if (wasDefault && before == ordered) {
                    Strings.rename_reset_nothing to StatusKind.INFO
                } else {
                    Strings.rename_reset_done to StatusKind.OK
                }
                rebuild()
            }
        }
    }

    /** Ordine all'apertura della cartella: per nome, senza inversioni né correzioni manuali. */
    private fun resetOrder() {
        val snap = snapshot ?: return
        orderJob?.cancel()
        _state.update { it.copy(order = StartOrder.NAME, manualEdits = false, loadingOrder = false, pendingOrder = null) }
        ordered = MediaOrdering.sort(snap.items, StartOrder.NAME).map { it.id }
    }

    fun confirmUndo() {
        _state.update { it.copy(undoConfirm = null, running = true, canRename = false, canUndo = false) }
        scope.launch {
            val outcome = try {
                resortAfterRename = true
                undoRenames()
            } catch (e: OperationBusyException) {
                resortAfterRename = false
                RenameOutcome.Blocked(Strings.error_operation_in_progress)
            }
            report(outcome, undo = true)
        }
    }

    private fun report(outcome: RenameOutcome, undo: Boolean) {
        lastResult = when (outcome) {
            is RenameOutcome.Success -> {
                // Dopo la rinomina i nomi 1..N seguono già la sequenza salvata: l'ordine per nome è lo stesso.
                resetOrder()
                val text = if (undo) {
                    Strings.rename_undo_done(Format.files(outcome.renamedCount)) +
                        if (outcome.missingCount > 0) {
                            raw(" ") + Strings.rename_undo_missing(outcome.missingCount)
                        } else {
                            Localized.EMPTY
                        }
                } else {
                    Strings.rename_done(Format.files(outcome.renamedCount)) +
                        if (outcome.unchangedCount > 0) {
                            raw(" ") + if (outcome.unchangedCount == 1) {
                                Strings.rename_done_unchanged_one
                            } else {
                                Strings.rename_done_unchanged_other(outcome.unchangedCount)
                            }
                        } else {
                            Localized.EMPTY
                        }
                }
                text to if (outcome.missingCount > 0) StatusKind.WARNING else StatusKind.OK
            }
            is RenameOutcome.Stale -> { resortAfterRename = false; outcome.reason to StatusKind.WARNING }
            is RenameOutcome.Blocked -> { resortAfterRename = false; outcome.reason to StatusKind.ERROR }
            is RenameOutcome.RolledBack ->
                Strings.rename_failed_restored(outcome.cause) to StatusKind.ERROR
            is RenameOutcome.PartiallyRestored ->
                outcome.residual.joinToString { "${it.currentName} → ${it.originalName}" }.let { files ->
                    Strings.recovery_incomplete_files(files)
                } to StatusKind.ERROR
        }
        _state.update { it.copy(running = false) }
        rebuild()
    }

    fun close() = scope.cancel()
}
