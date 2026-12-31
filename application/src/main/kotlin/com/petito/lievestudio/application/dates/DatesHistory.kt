package com.petito.lievestudio.application.dates

import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.numbering.sameFile
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.operation.OperationKind
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.FileTimeWriter
import com.petito.lievestudio.application.port.MetadataReader
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.application.port.MetadataTag
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.domain.model.FileFingerprint
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.strings.*
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/** Date di un file prima del primo aggiornamento; [current] lo riconosce anche se nel frattempo è stato rinominato. */
data class OriginalDates(
    val sessionId: Any,
    val fileName: String,
    val current: FileFingerprint,
    val tags: List<MetadataTag>,
    val modifiedAt: Instant,
)

/** Storico in memoria della sessione di cartella. */
class DatesHistory {
    @Volatile
    private var entries: List<OriginalDates> = emptyList()

    /** Dopo più aggiornamenti restano le date di partenza, non quelle intermedie. */
    fun record(snapshot: FolderSnapshot, item: MediaItem, before: MetadataSnapshot, after: FileFingerprint) {
        val own = entries.filter { it.sessionId == snapshot.sessionId }
        val same = own.filter { sameFile(it.current, item.fingerprint) }
        val earlier = same.singleOrNull() ?: same.firstOrNull { it.fileName == item.fileName }
        val entry = earlier?.copy(fileName = item.fileName, current = after)
            ?: OriginalDates(snapshot.sessionId, item.fileName, after, before.tags.filter { it.name in DATE_TAGS }, item.modifiedAt)
        entries = own.filter { it !== earlier } + entry
    }

    /** Ogni voce della cartella con il suo file, null se il file è cambiato o non c'è più. */
    fun match(snapshot: FolderSnapshot): List<Pair<OriginalDates, MediaItem?>> {
        val bySize = snapshot.items.groupBy { it.sizeBytes }
        return entries.filter { it.sessionId == snapshot.sessionId }.map { entry ->
            val same = bySize[entry.current.sizeBytes].orEmpty().filter { sameFile(entry.current, it.fingerprint) }
            entry to (same.singleOrNull() ?: same.firstOrNull { it.fileName == entry.fileName })
        }
    }

    fun canRestore(snapshot: FolderSnapshot): Boolean = match(snapshot).any { it.second != null }

    fun forget(done: Collection<OriginalDates>) { entries = entries - done.toSet() }
}

/** Riporta campi e data di modifica com'erano prima di [ApplyDates]. I file non riusciti restano nello storico. */
class RestoreDates(
    private val session: FolderSession,
    private val files: FileOperations,
    private val reader: MetadataReader,
    private val writer: MetadataWriter,
    private val timeWriter: FileTimeWriter,
    private val history: DatesHistory,
    private val coordinator: OperationCoordinator,
) {
    suspend operator fun invoke(
        snapshot: FolderSnapshot,
        cancelRequested: AtomicBoolean,
        onProgress: (DatesProgress) -> Unit,
    ): DatesOutcome = coordinator.runExclusive(OperationKind.DATES) {
        val live = session.currentSnapshot
        if (live == null || live.folder != snapshot.folder || live.revision != snapshot.revision) {
            return@runExclusive DatesOutcome(emptyList(), false, Res.string.folder_changed_check_preview.text())
        }
        val (found, changed) = history.match(snapshot).partition { it.second != null }
        val outcome = processFiles(found, { it.second!!.fileName }, cancelRequested, onProgress) { (entry, item) ->
            restoreOne(snapshot, entry, item!!)
        }
        history.forget(changed.map { it.first })
        session.refresh()
        outcome.copy(skipped = changed.size)
    }

    private suspend fun restoreOne(snapshot: FolderSnapshot, entry: OriginalDates, item: MediaItem): DateFileResult {
        val path = snapshot.pathOf(item)
        val current = files.fingerprint(path)
        if (current == null || !sameFile(current, entry.current)) {
            return DateFileResult(item.fileName, DateFileStatus.ERROR, Res.string.dates_file_changed.text())
        }
        val write = writer.restoreDates(path, entry.tags)
        if (!write.succeeded) {
            return DateFileResult(item.fileName, DateFileStatus.ERROR, write.error ?: Res.string.dates_error_exiftool.text())
        }
        val after = reader.read(listOf(path))[path]
        val times = timeWriter.setTimes(path, entry.modifiedAt)
        val message = when {
            after == null || after.error != null || after.tags.filter { it.name in DATE_TAGS }.toSet() != entry.tags.toSet() ->
                Res.string.dates_file_not_restored.text()
            !times.ok -> times.message ?: Res.string.dates_filesystem_error.text()
            else -> null
        }
        if (message == null) {
            history.forget(listOf(entry))
            return DateFileResult(item.fileName, DateFileStatus.UPDATED)
        }
        // Resta nello storico, riconoscibile com'è ora: si può riprovare.
        files.fingerprint(path)?.let { history.record(snapshot, item, after ?: MetadataSnapshot(emptyList(), null, null, null, null), it) }
        return DateFileResult(item.fileName, DateFileStatus.ERROR, message)
    }
}
