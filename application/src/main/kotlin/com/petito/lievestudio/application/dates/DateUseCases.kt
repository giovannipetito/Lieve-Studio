package com.petito.lievestudio.application.dates

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.numbering.sameFile
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.operation.OperationKind
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.FileTimeWriter
import com.petito.lievestudio.application.port.MetadataReader
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.application.port.ZoneProvider
import com.petito.lievestudio.domain.dates.DateAssignment
import com.petito.lievestudio.domain.dates.DatePlan
import com.petito.lievestudio.domain.dates.DateRuleInput
import com.petito.lievestudio.domain.dates.DateRules
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/** I tre campi dello script. */
val DATE_TAGS: List<String> = listOf("DateTimeOriginal", "CreateDate", "ModifyDate")

class PreviewDates(private val zoneProvider: ZoneProvider) {
    operator fun invoke(
        snapshot: FolderSnapshot,
        rules: List<DateRuleInput>,
        allMode: Boolean,
        overlapChoice: OverlapChoice?,
    ): DatePlan = DateRules.plan(snapshot.items, rules, allMode, zoneProvider.zone(), overlapChoice)
}

/** Lettura dei metadati per l'anteprima e per l'ordine per data di acquisizione. */
class ReadMediaDetails(private val reader: MetadataReader) {
    suspend operator fun invoke(snapshot: FolderSnapshot): Map<Path, MetadataSnapshot> =
        if (snapshot.items.isEmpty()) emptyMap() else reader.read(snapshot.items.map { snapshot.pathOf(it) })
}

enum class DateFileStatus { UPDATED, ALREADY_CORRECT, ERROR, PARTIAL, NOT_PROCESSED }

/** [message]: motivo di un file non riuscito o riuscito solo in parte. */
data class DateFileResult(val fileName: String, val status: DateFileStatus, val message: Localized? = null)

data class DatesProgress(val done: Int, val total: Int, val currentFile: String?)

data class DatesOutcome(
    val results: List<DateFileResult>,
    val cancelled: Boolean,
    val stale: Localized? = null,
) {
    fun count(status: DateFileStatus) = results.count { it.status == status }
}

/**
 * Scrittura diretta sugli originali dopo conferma esplicita, senza copie di sicurezza (P07).
 * Per ogni file: identità → scrittura tag → rilettura → attributi filesystem. Dopo un errore
 * dei metadati non si aggiornano le date del filesystem (anomalia dello script non replicata).
 */
class ApplyDates(
    private val session: FolderSession,
    private val files: FileOperations,
    private val reader: MetadataReader,
    private val writer: MetadataWriter,
    private val timeWriter: FileTimeWriter,
    private val coordinator: OperationCoordinator,
) {
    suspend operator fun invoke(
        plan: DatePlan,
        snapshot: FolderSnapshot,
        currentMetadata: Map<Path, MetadataSnapshot>,
        cancelRequested: AtomicBoolean,
        onProgress: (DatesProgress) -> Unit,
    ): DatesOutcome = coordinator.runExclusive(OperationKind.DATES) {
        val live = session.currentSnapshot
        if (live == null || live.folder != snapshot.folder || live.revision != snapshot.revision) {
            return@runExclusive DatesOutcome(emptyList(), false, Res.string.folder_changed_check_preview.text())
        }
        if (!plan.canApply) {
            return@runExclusive DatesOutcome(emptyList(), false, Res.string.dates_error_invalid_plan.text())
        }
        val results = mutableListOf<DateFileResult>()
        val todo = plan.assignments
        var cancelled = false
        todo.forEachIndexed { index, assignment ->
            if (cancelRequested.get()) {
                cancelled = true
                results += DateFileResult(assignment.item.fileName, DateFileStatus.NOT_PROCESSED)
                return@forEachIndexed
            }
            onProgress(DatesProgress(index, todo.size, assignment.item.fileName))
            // Il file corrente si conclude anche se arriva un annullamento.
            val result = withContext(NonCancellable) {
                processOne(snapshot, assignment, currentMetadata[snapshot.pathOf(assignment.item)])
            }
            results += result
        }
        onProgress(DatesProgress(todo.size, todo.size, null))
        session.refresh()
        DatesOutcome(results, cancelled)
    }

    private suspend fun processOne(
        snapshot: FolderSnapshot,
        assignment: DateAssignment,
        before: MetadataSnapshot?,
    ): DateFileResult {
        val item = assignment.item
        val path = snapshot.pathOf(item)
        val target = assignment.target!!
        val offset = assignment.offset!!
        val expected = target.format(DateRules.EXIF_FORMAT)
        val instant = target.toInstant(offset)

        val current = files.fingerprint(path)
        if (current == null || !sameFile(current, item.fingerprint)) {
            return DateFileResult(item.fileName, DateFileStatus.ERROR, Res.string.dates_file_changed.text())
        }
        if (before != null && tagsMatch(before, expected).size == DATE_TAGS.size && item.modifiedAt == instant) {
            return DateFileResult(item.fileName, DateFileStatus.ALREADY_CORRECT)
        }

        val write = writer.writeDates(path, target)
        if (!write.succeeded) {
            return DateFileResult(item.fileName, DateFileStatus.ERROR, write.error ?: Res.string.dates_error_exiftool.text())
        }

        val after = reader.read(listOf(path))[path]
        val matched = after?.let { tagsMatch(it, expected) } ?: emptyList()
        val present = after?.let { presentTags(it) } ?: emptySet()
        if (matched.isEmpty()) {
            return DateFileResult(
                item.fileName, DateFileStatus.PARTIAL,
                Res.string.dates_file_not_verified.text(),
            )
        }
        val fs = timeWriter.setTimes(path, instant)
        if (!fs.ok) {
            return DateFileResult(
                item.fileName, DateFileStatus.PARTIAL,
                Res.string.dates_filesystem_not_set.text(fs.message ?: Localized.EMPTY),
            )
        }
        val mismatched = present.filter { it !in matched }
        return if (mismatched.isEmpty()) {
            DateFileResult(item.fileName, DateFileStatus.UPDATED)
        } else {
            DateFileResult(item.fileName, DateFileStatus.PARTIAL, Res.string.dates_file_fields_not_updated.text(mismatched.joinToString()))
        }
    }

    private fun presentTags(meta: MetadataSnapshot): Set<String> =
        DATE_TAGS.filter { name -> meta.valuesOf(name).isNotEmpty() }.toSet()

    /** Nomi dei campi per cui ogni occorrenza (per gruppo) coincide con il valore atteso. */
    private fun tagsMatch(meta: MetadataSnapshot, expected: String): List<String> =
        DATE_TAGS.filter { name ->
            val values = meta.valuesOf(name)
            values.isNotEmpty() && values.all { it.value.take(19) == expected }
        }
}

fun LocalDateTime.exifString(): String = format(DateRules.EXIF_FORMAT)
