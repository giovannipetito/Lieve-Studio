package com.petito.lievestudio.application.numbering

import com.petito.lievestudio.domain.conversion.ConversionRules
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.operation.OperationKind
import com.petito.lievestudio.application.port.EntryLocation
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.JournalEntry
import com.petito.lievestudio.application.port.JournalState
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.domain.model.FileFingerprint
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.naming.nameKey
import com.petito.lievestudio.domain.numbering.RenamePlan
import com.petito.lievestudio.domain.numbering.RenamePlanner
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path
import java.util.UUID

sealed interface RenameOutcome {
    data class Success(
        val renamedCount: Int,
        val unchangedCount: Int,
        /** Solo per l'annullamento: file rinominati che non sono più nella cartella. */
        val missingCount: Int = 0,
    ) : RenameOutcome
    /** La cartella è cambiata dopo l'anteprima: nessuna mossa eseguita. */
    data class Stale(val reason: Localized) : RenameOutcome
    data class Blocked(val reason: Localized) : RenameOutcome
    data class RolledBack(val cause: Localized) : RenameOutcome
    data class PartiallyRestored(val cause: Localized, val residual: List<ResidualFile>) : RenameOutcome
}

/** Tutte le rinomine fatte da quando la cartella è stata aperta, ridotte a un solo passaggio. */
data class CompletedRename(
    val folder: Path,
    val sessionId: Long,
    /** Coppie (nome all'apertura della cartella, nome attuale) dei soli file con nome diverso. */
    val moves: List<Pair<String, String>>,
)

/** Storico in memoria della sessione di cartella. */
class RenameHistory {
    private val _last = MutableStateFlow<CompletedRename?>(null)
    val last: StateFlow<CompletedRename?> = _last.asStateFlow()

    /**
     * Aggiunge una rinomina conservando i nomi di partenza: a → 1 seguito da 1 → 2 diventa a → 2.
     * [snapshot] è la cartella prima della rinomina: le voci di file spariti si scartano.
     */
    fun record(snapshot: FolderSnapshot, moves: List<Pair<String, String>>) {
        val key = { name: String -> nameKey(name, snapshot.caseInsensitive) }
        val present = snapshot.allNames.map(key).toSet()
        val earlier = _last.value?.takeIf { it.folder == snapshot.folder && it.sessionId == snapshot.sessionId }?.moves.orEmpty()
            .filter { key(it.second) in present }
        val originalOf = earlier.associate { (original, current) -> key(current) to original }
        val moved = moves.map { key(it.first) }.toSet()
        val merged = earlier.filter { key(it.second) !in moved } +
            moves.map { (from, to) -> (originalOf[key(from)] ?: from) to to }
        val changed = merged.filter { it.first != it.second }
        _last.value = if (changed.isEmpty()) null else CompletedRename(snapshot.folder, snapshot.sessionId, changed)
    }

    /** [from] è diventato [to]: l'annullamento gli darà il nome di partenza, ma con la nuova estensione e senza doppioni. */
    fun recordConversion(snapshot: FolderSnapshot, from: String, to: String) {
        val key = { name: String -> nameKey(name, snapshot.caseInsensitive) }
        val moves = _last.value?.takeIf { it.folder == snapshot.folder && it.sessionId == snapshot.sessionId }?.moves.orEmpty()
        val (own, others) = moves.partition { key(it.second) == key(from) }
        val taken = snapshot.allNames.map(key).toSet() - others.map { key(it.second) }.toSet() - key(from) + others.map { key(it.first) }
        val extension = to.substringAfterLast('.')
        val wanted = ConversionRules.targetName(own.firstOrNull()?.first ?: from, extension)
        val original = generateSequence(1) { it + 1 }
            .map { n -> if (n == 1) wanted else wanted.removeSuffix(".$extension") + "_$n.$extension" }
            .first { key(it) !in taken }
        val changed = (others + (original to to)).filter { it.first != it.second }
        _last.value = if (changed.isEmpty()) null else CompletedRename(snapshot.folder, snapshot.sessionId, changed)
    }

    fun clear() { _last.value = null }
}

class BuildRenamePlan(private val tokenFactory: () -> String = { UUID.randomUUID().toString().take(8) }) {
    operator fun invoke(snapshot: FolderSnapshot, ordered: List<MediaItem>): RenamePlan =
        RenamePlanner.build(
            token = tokenFactory(),
            folder = snapshot.folder,
            revision = snapshot.revision,
            ordered = ordered,
            folderNames = snapshot.allNames,
            caseInsensitive = snapshot.caseInsensitive,
        )
}

class ApplyRenamePlan(
    private val session: FolderSession,
    private val files: FileOperations,
    private val renamer: TwoPhaseRenamer,
    private val coordinator: OperationCoordinator,
    private val history: RenameHistory,
) {
    suspend operator fun invoke(plan: RenamePlan, onProgress: RenameProgress = RenameProgress { _, _ -> }): RenameOutcome =
        coordinator.runExclusive(OperationKind.RENAME) {
            val snapshot = session.currentSnapshot
                ?: return@runExclusive RenameOutcome.Stale(Res.string.error_no_active_folder.text())
            if (snapshot.folder != plan.folder || snapshot.revision != plan.revision) {
                return@runExclusive RenameOutcome.Stale(Res.string.folder_changed_check_preview.text())
            }
            if (!plan.canApply) return@runExclusive RenameOutcome.Blocked(Res.string.rename_error_plan_conflicts.text())
            if (!snapshot.writable) return@runExclusive RenameOutcome.Blocked(Res.string.error_folder_not_writable.text())

            // Se cambia la revisione reale (file toccati dopo la conferma) si interrompe prima della prima mossa.
            val moves = plan.moves
            for (entry in moves) {
                val item = snapshot.byId(entry.id)
                    ?: return@runExclusive RenameOutcome.Stale(Res.string.folder_changed_check_preview.text())
                val current = files.fingerprint(snapshot.pathOf(item))
                if (current == null || !sameFile(current, item.fingerprint)) {
                    return@runExclusive RenameOutcome.Stale(Res.string.rename_error_file_changed.text(item.fileName))
                }
                if (files.exists(plan.folder.resolve(entry.tempName!!))) {
                    return@runExclusive RenameOutcome.Blocked(Res.string.rename_error_temp_name_exists.text(entry.tempName))
                }
            }
            val movingKeys = moves.map { nameKey(it.originalName, snapshot.caseInsensitive) }.toSet()
            for (entry in moves) {
                val targetKey = nameKey(entry.targetName, snapshot.caseInsensitive)
                if (targetKey !in movingKeys && files.exists(plan.folder.resolve(entry.targetName))) {
                    return@runExclusive RenameOutcome.Blocked(Res.string.rename_error_target_taken.text(entry.targetName))
                }
            }

            val journalEntries = moves.map { JournalEntry(it.originalName, it.tempName!!, it.targetName) }
            when (val result = renamer.execute(plan.folder, plan.token, journalEntries, onProgress)) {
                is RenameExecution.Completed -> {
                    history.record(snapshot, moves.map { it.originalName to it.targetName })
                    session.refresh(result.renamed)
                    RenameOutcome.Success(moves.size, plan.unchangedCount)
                }
                is RenameExecution.RolledBack -> {
                    session.refresh()
                    RenameOutcome.RolledBack(result.cause)
                }
                is RenameExecution.PartiallyRestored -> {
                    session.refresh()
                    RenameOutcome.PartiallyRestored(result.cause, result.residual)
                }
            }
        }
}

/** Riporta i file ai nomi che avevano all'apertura della cartella, anche dopo più rinomine. */
class UndoRenames(
    private val session: FolderSession,
    private val files: FileOperations,
    private val renamer: TwoPhaseRenamer,
    private val coordinator: OperationCoordinator,
    private val history: RenameHistory,
    private val tokenFactory: () -> String = { UUID.randomUUID().toString().take(8) },
) {
    suspend operator fun invoke(onProgress: RenameProgress = RenameProgress { _, _ -> }): RenameOutcome = coordinator.runExclusive(OperationKind.UNDO_RENAME) {
        val last = history.last.value ?: return@runExclusive RenameOutcome.Blocked(Res.string.rename_undo_nothing.text())
        val snapshot = session.currentSnapshot
        if (snapshot == null || snapshot.folder != last.folder || snapshot.sessionId != last.sessionId) {
            return@runExclusive RenameOutcome.Blocked(Res.string.rename_undo_other_folder.text())
        }
        // I file spariti si saltano. Quelli modificati (per esempio le date) si rinominano: il contenuto non cambia.
        val moves = last.moves.filter { (_, target) -> files.exists(last.folder.resolve(target)) }
        val missing = last.moves.size - moves.size
        if (moves.isEmpty()) {
            history.clear()
            session.refresh()
            return@runExclusive RenameOutcome.Success(0, 0, missing)
        }
        // I nomi originali devono essere liberi, salvo che li occupi un altro file del piano.
        val key = { name: String -> nameKey(name, snapshot.caseInsensitive) }
        val targetKeys = moves.map { key(it.second) }.toSet()
        val originals = mutableSetOf<String>()
        for ((original, _) in moves) {
            val free = originals.add(key(original)) && (key(original) in targetKeys || !files.exists(last.folder.resolve(original)))
            if (!free) return@runExclusive RenameOutcome.Blocked(Res.string.rename_undo_name_taken.text(original))
        }
        val token = tokenFactory()
        val entries = moves.mapIndexed { i, (original, target) ->
            JournalEntry(target, RenamePlanner.tempName(token, i + 1, target), original)
        }
        when (val result = renamer.execute(last.folder, token, entries, onProgress)) {
            is RenameExecution.Completed -> {
                history.clear()
                session.refresh(result.renamed)
                RenameOutcome.Success(entries.size, 0, missing)
            }
            is RenameExecution.RolledBack -> { session.refresh(); RenameOutcome.RolledBack(result.cause) }
            is RenameExecution.PartiallyRestored -> {
                session.refresh(); RenameOutcome.PartiallyRestored(result.cause, result.residual)
            }
        }
    }
}

/** Recupero guidato di rinomine interrotte, anche dopo un riavvio. */
class RecoverInterruptedRename(
    private val journal: RenameJournal,
    private val renamer: TwoPhaseRenamer,
    private val coordinator: OperationCoordinator,
) {
    suspend fun pending(): List<JournalState> = journal.readAll()

    suspend fun recover(state: JournalState): RestoreResult = coordinator.runExclusive(OperationKind.RECOVERY) {
        val record = state.record
        val locations = Array(record.entries.size) { state.locations[it] ?: EntryLocation.ORIGINAL }
        val result = renamer.restore(Path.of(record.folder), record.token, record.entries, locations)
        if (result.complete) journal.delete(record.token)
        result
    }

    suspend fun dismiss(state: JournalState) = journal.delete(state.record.token)
}

internal fun sameFile(a: FileFingerprint, b: FileFingerprint): Boolean {
    if (a.sizeBytes != b.sizeBytes || a.modifiedAt != b.modifiedAt) return false
    return a.fileKey == null || b.fileKey == null || a.fileKey == b.fileKey
}
