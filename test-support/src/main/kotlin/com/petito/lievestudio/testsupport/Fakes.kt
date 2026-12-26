package com.petito.lievestudio.testsupport

import com.petito.lievestudio.application.port.EntryLocation
import com.petito.lievestudio.application.port.FileOperationException
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.JournalState
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.application.port.RenameJournalRecord
import com.petito.lievestudio.domain.model.FileFingerprint
import java.nio.file.Path
import java.time.Instant

/**
 * File system in memoria: nome → contenuto. Permette di iniettare un errore alla N-esima mossa
 * per simulare arresti, dischi pieni o file bloccati in qualunque fase.
 */
class InMemoryFileOperations(initial: Map<Path, String> = emptyMap()) : FileOperations {
    val files = LinkedHashMap(initial)
    var moves = 0
        private set
    /** Mosse (1-based) che falliscono. */
    val failingMoves = mutableSetOf<Int>()

    override suspend fun exists(path: Path) = path in files
    override suspend fun fingerprint(path: Path) = files[path]?.let { FileFingerprint(path.toString(), it.length.toLong(), Instant.EPOCH) }

    override suspend fun moveNoReplace(from: Path, to: Path) {
        moves++
        if (moves in failingMoves) throw FileOperationException("errore simulato alla mossa $moves", FileOperationException.Kind.IN_USE)
        val content = files[from] ?: throw FileOperationException("manca $from", FileOperationException.Kind.NOT_FOUND)
        if (to in files) throw FileOperationException("esiste $to", FileOperationException.Kind.ALREADY_EXISTS)
        files.remove(from)
        files[to] = content
    }

    override suspend fun size(path: Path) = files[path]?.length?.toLong()
    override suspend fun createPrivateDirectory(parent: Path, prefix: String): Path = parent.resolve("${prefix}test")
    override suspend fun deleteIfExists(path: Path) { files.remove(path) }
    override suspend fun prepareReplacement(original: Path, replacement: Path) = Unit
    override suspend fun deletePrivateDirectory(dir: Path) { files.keys.removeIf { it.parent == dir } }
    override suspend fun usableSpace(path: Path): Long? = Long.MAX_VALUE
    override suspend fun isWritableDirectory(path: Path) = true

    fun names(folder: Path): Map<String, String> =
        files.filterKeys { it.parent == folder }.mapKeys { it.key.fileName.toString() }
}

class InMemoryRenameJournal : RenameJournal {
    val records = LinkedHashMap<String, RenameJournalRecord>()
    val locations = LinkedHashMap<String, MutableMap<Int, EntryLocation>>()

    override suspend fun begin(record: RenameJournalRecord) {
        records[record.token] = record
        locations[record.token] = mutableMapOf()
    }

    override suspend fun markMoved(token: String, index: Int, location: EntryLocation) {
        locations.getValue(token)[index] = location
    }

    override suspend fun readAll() = records.values.map { JournalState(it, locations[it.token].orEmpty().toMap()) }
    override suspend fun delete(token: String) { records.remove(token); locations.remove(token) }
}
