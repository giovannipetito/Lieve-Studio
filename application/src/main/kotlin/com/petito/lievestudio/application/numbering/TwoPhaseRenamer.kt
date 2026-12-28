package com.petito.lievestudio.application.numbering

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.localizedText
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.application.port.EntryLocation
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.JournalEntry
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.application.port.RenameJournalRecord
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.time.Instant

sealed interface RenameExecution {
    /** Tutte le voci hanno raggiunto la destinazione. Mappa vecchio → nuovo nome. */
    data class Completed(val renamed: Map<String, String>) : RenameExecution

    /** Errore durante una fase, ma tutti i nomi di partenza sono stati ripristinati. */
    data class RolledBack(val cause: Localized) : RenameExecution

    /** Ripristino incompleto: il registro resta per il recupero guidato. */
    data class PartiallyRestored(val cause: Localized, val residual: List<ResidualFile>) : RenameExecution
}

/** [step] spostamenti già fatti su 2 per file; [name] file in corso, con il nome di partenza. */
fun interface RenameProgress {
    fun onMove(step: Int, name: String)
}

data class ResidualFile(val currentName: String, val originalName: String)

data class RestoreResult(val residual: List<ResidualFile>) {
    val complete: Boolean get() = residual.isEmpty()
}

/**
 * Rinomina in due fasi (§4.2): A sposta gli originali verso nomi temporanei univoci, B solo
 * dopo A completa li porta alle destinazioni. Nessuna sovrascrittura. Un batch di filesystem
 * non è una transazione atomica: ogni mossa riuscita è registrata per il recupero.
 */
class TwoPhaseRenamer(
    private val files: FileOperations,
    private val journal: RenameJournal,
    private val clock: () -> Instant = Instant::now,
) {
    suspend fun execute(
        folder: Path, token: String, entries: List<JournalEntry>, progress: RenameProgress = RenameProgress { _, _ -> },
    ): RenameExecution =
        withContext(NonCancellable) {
            val locations = Array(entries.size) { EntryLocation.ORIGINAL }
            journal.begin(RenameJournalRecord(token, folder.toString(), clock(), entries))
            try {
                entries.forEachIndexed { i, e ->
                    progress.onMove(i, e.originalName)
                    files.moveNoReplace(folder.resolve(e.originalName), folder.resolve(e.tempName))
                    locations[i] = EntryLocation.TEMP
                    journal.markMoved(token, i, EntryLocation.TEMP)
                }
                entries.forEachIndexed { i, e ->
                    progress.onMove(entries.size + i, e.originalName)
                    files.moveNoReplace(folder.resolve(e.tempName), folder.resolve(e.targetName))
                    locations[i] = EntryLocation.TARGET
                    journal.markMoved(token, i, EntryLocation.TARGET)
                }
            } catch (e: Exception) {
                val cause = e.localizedText() ?: raw(e::class.simpleName.orEmpty())
                val restore = restore(folder, token, entries, locations)
                return@withContext if (restore.complete) {
                    journal.delete(token)
                    RenameExecution.RolledBack(cause)
                } else {
                    RenameExecution.PartiallyRestored(cause, restore.residual)
                }
            }
            val missing = entries.filter { !files.exists(folder.resolve(it.targetName)) }
            if (missing.isNotEmpty()) {
                return@withContext RenameExecution.PartiallyRestored(
                    Res.string.rename_error_final_check.text(),
                    missing.map { ResidualFile(it.targetName, it.originalName) },
                )
            }
            journal.delete(token)
            RenameExecution.Completed(entries.associate { it.originalName to it.targetName })
        }

    /**
     * Riporta prima le destinazioni già assegnate ai temporanei, poi i temporanei ai nomi
     * di partenza. Non tocca file estranei e non elimina temporanei che contengono media.
     */
    suspend fun restore(
        folder: Path,
        token: String,
        entries: List<JournalEntry>,
        locations: Array<EntryLocation>,
    ): RestoreResult = withContext(NonCancellable) {
        reconcileWithDisk(folder, entries, locations)
        entries.forEachIndexed { i, e ->
            if (locations[i] == EntryLocation.TARGET) {
                runCatching {
                    files.moveNoReplace(folder.resolve(e.targetName), folder.resolve(e.tempName))
                    locations[i] = EntryLocation.TEMP
                    journal.markMoved(token, i, EntryLocation.TEMP)
                }
            }
        }
        entries.forEachIndexed { i, e ->
            if (locations[i] == EntryLocation.TEMP) {
                runCatching {
                    files.moveNoReplace(folder.resolve(e.tempName), folder.resolve(e.originalName))
                    locations[i] = EntryLocation.ORIGINAL
                    journal.markMoved(token, i, EntryLocation.ORIGINAL)
                }
            }
        }
        RestoreResult(
            entries.indices.filter { locations[it] != EntryLocation.ORIGINAL }.map { i ->
                val e = entries[i]
                val current = if (locations[i] == EntryLocation.TEMP) e.tempName else e.targetName
                ResidualFile(current, e.originalName)
            },
        )
    }

    /**
     * Un'interruzione può avvenire tra la mossa e la sua registrazione: se il file non è dove
     * il registro dice ma è nella posizione successiva, si aggiorna la posizione.
     */
    private suspend fun reconcileWithDisk(folder: Path, entries: List<JournalEntry>, locations: Array<EntryLocation>) {
        entries.forEachIndexed { i, e ->
            when (locations[i]) {
                EntryLocation.ORIGINAL ->
                    if (files.exists(folder.resolve(e.tempName))) locations[i] = EntryLocation.TEMP
                EntryLocation.TEMP ->
                    if (!files.exists(folder.resolve(e.tempName)) && files.exists(folder.resolve(e.targetName))) {
                        locations[i] = EntryLocation.TARGET
                    }
                EntryLocation.TARGET -> Unit
            }
        }
    }
}
