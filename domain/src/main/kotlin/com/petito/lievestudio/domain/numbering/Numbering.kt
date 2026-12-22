package com.petito.lievestudio.domain.numbering

import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.naming.FileNameParts
import com.petito.lievestudio.domain.naming.NaturalOrderComparator
import com.petito.lievestudio.domain.naming.nameKey
import java.nio.file.Path
import java.time.LocalDateTime

/** Ordine di partenza proposto all'utente (§4.1). */
enum class StartOrder { NAME, CREATION_DATE, MODIFICATION_DATE, CAPTURE_DATE }

object MediaOrdering {
    private val byName = Comparator<MediaItem> { a, b -> NaturalOrderComparator.compare(a.fileName, b.fileName) }

    /**
     * Ordina in modo deterministico. A parità di data usa il nome naturale, le date
     * mancanti vanno in coda (anch'esse per nome).
     */
    fun sort(
        items: List<MediaItem>,
        order: StartOrder,
        captureDates: Map<MediaId, LocalDateTime?> = emptyMap(),
    ): List<MediaItem> = when (order) {
        StartOrder.NAME -> items.sortedWith(byName)
        StartOrder.CREATION_DATE -> sortByKey(items) { it.createdAt }
        StartOrder.MODIFICATION_DATE -> sortByKey(items) { it.modifiedAt }
        StartOrder.CAPTURE_DATE -> sortByKey(items) { captureDates[it.id] }
    }

    /** Elementi la cui chiave di ordinamento manca: vanno evidenziati. */
    fun missingKeys(
        items: List<MediaItem>,
        order: StartOrder,
        captureDates: Map<MediaId, LocalDateTime?>,
    ): Set<MediaId> = when (order) {
        StartOrder.NAME, StartOrder.MODIFICATION_DATE -> emptySet()
        StartOrder.CREATION_DATE -> items.filter { it.createdAt == null }.map { it.id }.toSet()
        StartOrder.CAPTURE_DATE -> items.filter { captureDates[it.id] == null }.map { it.id }.toSet()
    }

    private fun <K : Comparable<K>> sortByKey(items: List<MediaItem>, key: (MediaItem) -> K?): List<MediaItem> {
        val (withKey, without) = items.partition { key(it) != null }
        val sorted = withKey.sortedWith(compareBy<MediaItem> { key(it)!! }.then(byName))
        return sorted + without.sortedWith(byName)
    }
}

data class RenameEntry(
    val id: MediaId,
    /** Posizione 1..N nella sequenza confermata. */
    val position: Int,
    val originalName: String,
    val targetName: String,
    /** Nome temporaneo univoco nella stessa cartella; null se il nome è invariato. */
    val tempName: String?,
) {
    val changes: Boolean get() = originalName != targetName
}

sealed interface RenameConflict {
    val targetName: String

    /** La destinazione è occupata da un file che non fa parte del piano. */
    data class OccupiedByForeign(override val targetName: String, val occupant: String) : RenameConflict

    /** Due elementi del piano producono la stessa destinazione sul volume. */
    data class DuplicateTarget(override val targetName: String, val names: List<String>) : RenameConflict

    /** Un nome temporaneo calcolato esiste già. */
    data class TemporaryNameTaken(override val targetName: String) : RenameConflict
}

/**
 * Piano immutabile di rinomina. Le destinazioni occupate da altri elementi che verranno
 * spostati non sono conflitti: il passaggio in due fasi risolve i cicli.
 */
data class RenamePlan(
    val token: String,
    val folder: Path,
    val revision: Long,
    val entries: List<RenameEntry>,
    val conflicts: List<RenameConflict>,
) {
    val moves: List<RenameEntry> get() = entries.filter { it.changes }
    val changedCount: Int get() = entries.count { it.changes }
    val unchangedCount: Int get() = entries.size - changedCount
    val canApply: Boolean get() = changedCount > 0 && conflicts.isEmpty()
    fun conflictingIds(): Set<MediaId> {
        val names = conflicts.map { it.targetName }.toSet()
        return entries.filter { it.targetName in names }.map { it.id }.toSet()
    }
}

object RenamePlanner {
    /** Nessun padding con zeri; l'estensione (ultima) conserva la grafia originale. */
    fun targetName(position: Int, originalName: String): String =
        FileNameParts.of(originalName).withBase(position.toString())

    fun tempName(token: String, index: Int, originalName: String): String {
        val ext = FileNameParts.of(originalName).extension
        return ".lieve-$token-$index" + if (ext != null) ".$ext" else ""
    }

    /**
     * @param ordered sequenza confermata dall'utente (posizione = indice + 1).
     * @param folderNames tutti i nomi presenti al primo livello della cartella.
     */
    fun build(
        token: String,
        folder: Path,
        revision: Long,
        ordered: List<MediaItem>,
        folderNames: Set<String>,
        caseInsensitive: Boolean,
    ): RenamePlan {
        val entries = ordered.mapIndexed { index, item ->
            val target = targetName(index + 1, item.fileName)
            RenameEntry(
                id = item.id,
                position = index + 1,
                originalName = item.fileName,
                targetName = target,
                tempName = if (target != item.fileName) tempName(token, index + 1, item.fileName) else null,
            )
        }
        val key = { n: String -> nameKey(n, caseInsensitive) }
        val conflicts = mutableListOf<RenameConflict>()

        // Nomi che resteranno occupati dopo la fase A: tutti quelli presenti meno gli originali spostati.
        val movingOriginals = entries.filter { it.changes }.map { key(it.originalName) }.toSet()
        val occupiedAfterPhaseA = HashMap<String, String>()
        folderNames.forEach { n -> if (key(n) !in movingOriginals) occupiedAfterPhaseA[key(n)] = n }

        // Un elemento invariato che condivide la chiave con un'altra destinazione genera conflitto.
        val byTarget = entries.groupBy { key(it.targetName) }
        byTarget.values.filter { it.size > 1 }.forEach { group ->
            conflicts += RenameConflict.DuplicateTarget(group.first().targetName, group.map { it.originalName })
        }

        for (entry in entries.filter { it.changes }) {
            val occupant = occupiedAfterPhaseA[key(entry.targetName)]
            if (occupant != null && byTarget[key(entry.targetName)]?.size == 1) {
                // Occupato da un nome che non si sposterà e non è la stessa voce: estraneo.
                conflicts += RenameConflict.OccupiedByForeign(entry.targetName, occupant)
            }
            val temp = entry.tempName!!
            if (folderNames.any { key(it) == key(temp) }) {
                conflicts += RenameConflict.TemporaryNameTaken(temp)
            }
        }
        return RenamePlan(token, folder, revision, entries, conflicts.distinct())
    }
}
