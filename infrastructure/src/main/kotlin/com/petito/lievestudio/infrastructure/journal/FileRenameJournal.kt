package com.petito.lievestudio.infrastructure.journal

import com.petito.lievestudio.application.port.EntryLocation
import com.petito.lievestudio.application.port.JournalEntry
import com.petito.lievestudio.application.port.JournalState
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.application.port.RenameJournalRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant

/**
 * Registro di recupero locale per utente, fuori dalla cartella dei media. Contiene solo
 * identificativi e percorsi. Formato: una riga JSON di testata con il piano, poi una riga
 * `indice:POSIZIONE` per ogni spostamento riuscito, forzata su disco.
 */
class FileRenameJournal(
    private val directory: Path,
    private val io: CoroutineDispatcher,
) : RenameJournal {
    private val json = Json { prettyPrint = false }

    private fun fileFor(token: String): Path = directory.resolve("rename-$token.journal")

    override suspend fun begin(record: RenameJournalRecord) = withContext(io) {
        Files.createDirectories(directory)
        val header = buildJsonObject {
            put("version", 1)
            put("token", record.token)
            put("folder", record.folder)
            put("createdAt", record.createdAt.toString())
            put("entries", buildJsonArray {
                record.entries.forEach { e ->
                    add(buildJsonObject {
                        put("original", e.originalName)
                        put("temp", e.tempName)
                        put("target", e.targetName)
                    })
                }
            })
        }
        write(fileFor(record.token), json.encodeToString(JsonObject.serializer(), header) + "\n", truncate = true)
    }

    override suspend fun markMoved(token: String, index: Int, location: EntryLocation) = withContext(io) {
        write(fileFor(token), "$index:${location.name}\n", truncate = false)
    }

    override suspend fun readAll(): List<JournalState> = withContext(io) {
        if (!Files.isDirectory(directory)) return@withContext emptyList()
        Files.newDirectoryStream(directory, "rename-*.journal").use { stream ->
            stream.mapNotNull { file -> runCatching { parse(file) }.getOrNull() }
        }
    }

    override suspend fun delete(token: String) = withContext(io) {
        Files.deleteIfExists(fileFor(token))
        Unit
    }

    private fun parse(file: Path): JournalState {
        val lines = Files.readAllLines(file, Charsets.UTF_8).filter { it.isNotBlank() }
        val header = json.parseToJsonElement(lines.first()).jsonObject
        val entries = (header["entries"] as JsonArray).map { el ->
            val o = el.jsonObject
            JournalEntry(o.str("original"), o.str("temp"), o.str("target"))
        }
        val record = RenameJournalRecord(
            token = header.str("token"),
            folder = header.str("folder"),
            createdAt = Instant.parse(header.str("createdAt")),
            entries = entries,
        )
        val locations = HashMap<Int, EntryLocation>()
        lines.drop(1).forEach { line ->
            val idx = line.substringBefore(':').toIntOrNull()
            val loc = runCatching { EntryLocation.valueOf(line.substringAfter(':').trim()) }.getOrNull()
            if (idx != null && loc != null) locations[idx] = loc
        }
        return JournalState(record, locations)
    }

    private fun JsonObject.str(key: String): String = (this[key] as JsonPrimitive).content

    private fun write(file: Path, text: String, truncate: Boolean) {
        val options = buildList {
            add(StandardOpenOption.CREATE); add(StandardOpenOption.WRITE)
            add(if (truncate) StandardOpenOption.TRUNCATE_EXISTING else StandardOpenOption.APPEND)
        }
        FileChannel.open(file, *options.toTypedArray()).use { ch ->
            ch.write(ByteBuffer.wrap(text.toByteArray(Charsets.UTF_8)))
            ch.force(true)
        }
    }
}
