package com.petito.lievestudio.application.numbering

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path
import java.util.UUID

sealed interface RenameOutcome {
    data class Success(val renamedCount: Int, val unchangedCount: Int) : RenameOutcome
    /** La cartella è cambiata dopo l'anteprima: nessuna mossa eseguita. */
    data class Stale(val reason: String) : RenameOutcome
    data class Blocked(val reason: String) : RenameOutcome
    data class RolledBack(val cause: String) : RenameOutcome
    data class PartiallyRestored(val cause: String, val residual: List<ResidualFile>) : RenameOutcome
}

/** Ultima rinomina completa della sessione: un solo livello di annullamento. */
data class CompletedRename(
    val folder: Path,
    val sessionId: Long,
    /** Coppie (nome originale, nome finale) delle sole voci spostate. */
    val moves: List<Pair<String, String>>,
    /** Impronte dei file dopo la rinomina, indicizzate per nome finale. */
    val fingerprints: Map<String, FileFingerprint?>,
)

/** Storico in memoria della sessione di cartella. */
class RenameHistory {
    private val _last = MutableStateFlow<CompletedRename?>(null)
    val last: StateFlow<CompletedRename?> = _last.asStateFlow()

    fun record(value: CompletedRename) { _last.value = value }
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
    suspend operator fun invoke(plan: RenamePlan): RenameOutcome =
        coordinator.runExclusive(OperationKind.RENAME) {
            val snapshot = session.currentSnapshot
                ?: return@runExclusive RenameOutcome.Stale("Nessuna cartella attiva.")
            if (snapshot.folder != plan.folder || snapshot.revision != plan.revision) {
                return@runExclusive RenameOutcome.Stale("La cartella è cambiata. Controlla la nuova anteprima.")
            }
            if (!plan.canApply) return@runExclusive RenameOutcome.Blocked("Il piano contiene conflitti.")
            if (!snapshot.writable) return@runExclusive RenameOutcome.Blocked("Non posso scrivere in questa cartella.")

            // Se cambia la revisione reale (file toccati dopo la conferma) si interrompe prima della prima mossa.
            val moves = plan.moves
            for (entry in moves) {
                val item = snapshot.byId(entry.id)
                    ?: return@runExclusive RenameOutcome.Stale("La cartella è cambiata. Controlla la nuova anteprima.")
                val current = files.fingerprint(snapshot.pathOf(item))
                if (current == null || !sameFile(current, item.fingerprint)) {
                    return@runExclusive RenameOutcome.Stale("${item.fileName} è cambiato. Controlla la nuova anteprima.")
                }
                if (files.exists(plan.folder.resolve(entry.tempName!!))) {
                    return@runExclusive RenameOutcome.Blocked("Il nome temporaneo ${entry.tempName} è già presente.")
                }
            }
            val movingKeys = moves.map { nameKey(it.originalName, snapshot.caseInsensitive) }.toSet()
            for (entry in moves) {
                val targetKey = nameKey(entry.targetName, snapshot.caseInsensitive)
                if (targetKey !in movingKeys && files.exists(plan.folder.resolve(entry.targetName))) {
                    return@runExclusive RenameOutcome.Blocked("${entry.targetName} è già occupato da un altro file.")
                }
            }

            val journalEntries = moves.map { JournalEntry(it.originalName, it.tempName!!, it.targetName) }
            when (val result = renamer.execute(plan.folder, plan.token, journalEntries)) {
                is RenameExecution.Completed -> {
                    val fingerprints = moves.associate { it.targetName to files.fingerprint(plan.folder.resolve(it.targetName)) }
                    history.record(
                        CompletedRename(plan.folder, snapshot.sessionId, moves.map { it.originalName to it.targetName }, fingerprints),
                    )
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

class UndoLastRename(
    private val session: FolderSession,
    private val files: FileOperations,
    private val renamer: TwoPhaseRenamer,
    private val coordinator: OperationCoordinator,
    private val history: RenameHistory,
    private val tokenFactory: () -> String = { UUID.randomUUID().toString().take(8) },
) {
    suspend operator fun invoke(): RenameOutcome = coordinator.runExclusive(OperationKind.UNDO_RENAME) {
        val last = history.last.value ?: return@runExclusive RenameOutcome.Blocked("Nessuna rinomina da annullare.")
        val snapshot = session.currentSnapshot
        if (snapshot == null || snapshot.folder != last.folder || snapshot.sessionId != last.sessionId) {
            return@runExclusive RenameOutcome.Blocked("L'annullamento vale solo per la cartella in cui è stata eseguita la rinomina.")
        }
        // Ogni file rinominato deve essere ancora lì e invariato.
        for ((_, target) in last.moves) {
            val now = files.fingerprint(last.folder.resolve(target))
            val then = last.fingerprints[target]
            if (now == null) return@runExclusive RenameOutcome.Blocked("$target non è più presente. Annullamento bloccato.")
            if (then != null && !sameFile(now, then)) {
                return@runExclusive RenameOutcome.Blocked("$target è stato modificato o sostituito. Annullamento bloccato.")
            }
        }
        // I vecchi nomi devono essere liberi, salvo che li occupi un altro file del piano.
        val targetKeys = last.moves.map { nameKey(it.second, snapshot.caseInsensitive) }.toSet()
        for ((original, _) in last.moves) {
            if (nameKey(original, snapshot.caseInsensitive) !in targetKeys && files.exists(last.folder.resolve(original))) {
                return@runExclusive RenameOutcome.Blocked("Il nome $original è ora occupato. Annullamento bloccato.")
            }
        }
        val token = tokenFactory()
        val entries = last.moves.mapIndexed { i, (original, target) ->
            JournalEntry(target, RenamePlanner.tempName(token, i + 1, target), original)
        }
        when (val result = renamer.execute(last.folder, token, entries)) {
            is RenameExecution.Completed -> {
                history.clear()
                session.refresh(result.renamed)
                RenameOutcome.Success(entries.size, 0)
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
