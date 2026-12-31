package com.petito.lievestudio.infrastructure.metadata

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.localizedText
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.MetadataReader
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.application.port.MetadataTag
import com.petito.lievestudio.application.port.MetadataWriteResult
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.domain.dates.DateRules
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.strings.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CancellationException
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

/**
 * Argomenti comuni. Gli argomenti passano da un file UTF-8 (`-@`) con `-charset filename=utf8`:
 * su Windows la riga di comando non conserverebbe accenti ed emoji. Si usano sempre percorsi
 * assoluti, così un nome che inizia con `-` o `#` non viene mai interpretato come opzione.
 */
internal object ExifToolArgs {
    val common = listOf("-charset", "filename=utf8", "-api", "LargeFileSupport=1")

    /** Lettura JSON con gruppi di famiglia 1 (ExifIFD, IFD0, QuickTime, Keys, UserData...). */
    fun read(files: List<Path>): List<String> =
        listOf("-json", "-G1", "-a", "-s") + common +
            listOf("-DateTimeOriginal", "-CreateDate", "-ModifyDate", "-FileModifyDate") +
            files.map { it.toAbsolutePath().toString() }

    /**
     * Scrittura dei tre campi dello script. `-overwrite_original`: nessun file `_original`.
     * Nessun `-F`/`-m` e nessuna assegnazione MakerNotes (anomalia dello script non replicata).
     * Politica QuickTime "letterale": il valore digitato è scritto senza conversioni UTC, ed è
     * riletto allo stesso modo (simmetria lettura/scrittura, da validare sui campioni reali).
     */
    fun writeDates(file: Path, exifValue: String): List<String> =
        listOf("-overwrite_original") + common + listOf(
            "-DateTimeOriginal=$exifValue",
            "-CreateDate=$exifValue",
            "-ModifyDate=$exifValue",
            file.toAbsolutePath().toString(),
        )

    /** Prima si tolgono i tre campi da ogni gruppo, poi si riscrivono solo quelli che c'erano, con il valore letto. */
    fun restoreDates(file: Path, tags: List<MetadataTag>): List<String> =
        listOf("-overwrite_original") + common + listOf("-DateTimeOriginal=", "-CreateDate=", "-ModifyDate=") +
            tags.map { "-${it.group}:${it.name}=${it.value}" } + file.toAbsolutePath().toString()

    /** `-unsafe` e `-icc_profile`: orientamento e profilo colore non sono inclusi in `-all:all`. */
    fun copyAll(source: Path, target: Path, upright: Boolean): List<String> =
        listOf("-overwrite_original") + common + listOf(
            "-tagsFromFile", source.toAbsolutePath().toString(),
            "-all:all", "-unsafe", "-icc_profile", "-FileModifyDate",
        ) + (if (upright) listOf("-Orientation#=1") else emptyList()) + target.toAbsolutePath().toString()
}

private suspend fun runExifTool(
    locator: ToolLocator,
    runner: ProcessRunner,
    args: List<String>,
    timeoutMillis: Long?,
): Pair<Int, Pair<String, String>>? {
    val cmd = locator.command(ExternalTool.EXIFTOOL) ?: return null
    val argFile = Files.createTempFile("lieve-exiftool-", ".args")
    try {
        Files.write(argFile, args.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8))
        val result = runner.run(cmd + listOf("-@", argFile.toString()), timeoutMillis = timeoutMillis)
        return result.exitCode to (result.stdoutText to result.stderr)
    } finally {
        Files.deleteIfExists(argFile)
    }
}

class ExifToolMetadataReader(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
) : MetadataReader {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun read(files: List<Path>): Map<Path, MetadataSnapshot> {
        if (files.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Path, MetadataSnapshot>()
        // Lotti limitati per tenere sotto controllo memoria e durata di ogni processo.
        files.chunked(400).forEach { chunk ->
            val res = try {
                runExifTool(locator, runner, ExifToolArgs.read(chunk), timeoutMillis = 10 * 60_000L)
            } catch (e: Exception) {
                chunk.forEach { out[it] = failed(e.message ?: "ExifTool non risponde") }
                return@forEach
            }
            if (res == null) {
                chunk.forEach { out[it] = failed("ExifTool non è disponibile in questa installazione.") }
                return@forEach
            }
            val (_, streams) = res
            out.putAll(parse(chunk, streams.first, streams.second))
        }
        return out
    }

    internal fun parse(files: List<Path>, stdout: String, stderr: String): Map<Path, MetadataSnapshot> {
        val array = runCatching { json.parseToJsonElement(stdout) as JsonArray }.getOrNull()
            ?: return files.associateWith { failed(stderr.lineSequence().firstOrNull { it.isNotBlank() } ?: "Metadati non leggibili") }
        val byKey = files.associateBy { key(it.toAbsolutePath().toString()) }
        val result = LinkedHashMap<Path, MetadataSnapshot>()
        array.forEachIndexed { index, element ->
            val obj = element as? JsonObject ?: return@forEachIndexed
            val source = (obj["SourceFile"] as? JsonPrimitive)?.content
            val path = source?.let { byKey[key(it)] } ?: files.getOrNull(index) ?: return@forEachIndexed
            result[path] = toSnapshot(obj)
        }
        files.filter { it !in result }.forEach { result[it] = failed("Nessun metadato restituito") }
        return result
    }

    private fun toSnapshot(obj: JsonObject): MetadataSnapshot {
        val tags = obj.entries.filter { it.key != "SourceFile" }.mapNotNull { (k, v) ->
            val prim = v as? JsonPrimitive ?: return@mapNotNull null
            val group = k.substringBefore(':', "")
            val name = k.substringAfter(':')
            MetadataTag(group, name, prim.content)
        }
        val capture = pick(tags, "DateTimeOriginal") ?: pick(tags, "CreateDate")
        return MetadataSnapshot(
            tags = tags.filter { it.name != "FileModifyDate" },
            captureDate = capture?.second,
            captureSource = capture?.first?.let { "${it.group}:${it.name}" },
            fileModifyDate = tags.firstOrNull { it.name == "FileModifyDate" }?.value,
            error = null,
        )
    }

    /** Precedenza per gruppo documentata: EXIF, poi XMP, poi QuickTime e contenitori video. */
    private fun pick(tags: List<MetadataTag>, name: String): Pair<MetadataTag, LocalDateTime>? {
        val order = listOf("ExifIFD", "IFD0", "XMP-exif", "XMP-xmp", "XMP-photoshop", "Keys", "QuickTime", "UserData", "ItemList")
        return tags.filter { it.name == name }
            .sortedBy { t -> order.indexOf(t.group).let { if (it < 0) order.size else it } }
            .firstNotNullOfOrNull { t -> parseExifDate(t.value)?.let { t to it } }
    }

    private fun failed(message: String) = MetadataSnapshot(emptyList(), null, null, null, message)

    private fun key(path: String) = Normalizer.normalize(path, Normalizer.Form.NFC)
}

/** "2026:08:15 12:03:00" (eventuali frazioni o fuso ignorati). Date nulle non inventate. */
fun parseExifDate(value: String): LocalDateTime? {
    if (value.length < 19 || value.startsWith("0000")) return null
    return try {
        LocalDateTime.parse(value.substring(0, 19), DateRules.EXIF_FORMAT)
    } catch (e: DateTimeParseException) {
        null
    }
}

class ExifToolMetadataWriter(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
) : MetadataWriter {
    override suspend fun writeDates(file: Path, value: LocalDateTime): MetadataWriteResult =
        write(ExifToolArgs.writeDates(file, value.format(DateRules.EXIF_FORMAT)))

    override suspend fun restoreDates(file: Path, tags: List<MetadataTag>): MetadataWriteResult =
        write(ExifToolArgs.restoreDates(file, tags))

    override suspend fun copyAll(source: Path, target: Path, upright: Boolean): MetadataWriteResult =
        write(ExifToolArgs.copyAll(source, target, upright))

    private suspend fun write(args: List<String>): MetadataWriteResult {
        val res = try {
            runExifTool(locator, runner, args, timeoutMillis = 5 * 60_000L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return MetadataWriteResult(-1, emptyList(), e.localizedText() ?: Res.string.tool_exiftool_not_responding.text(), "")
        } ?: return MetadataWriteResult(
            -1, emptyList(),
            Res.string.tool_exiftool_missing.text(), "",
        )
        val (code, streams) = res
        val (stdout, stderr) = streams
        val lines = (stdout.lines() + stderr.lines()).map { it.trim() }.filter { it.isNotEmpty() }
        val warnings = lines.filter { it.startsWith("Warning") }
        val error = lines.firstOrNull { it.startsWith("Error") }
            ?: lines.firstOrNull { it.contains("weren't updated due to errors") }
        val message = if (code != 0 && error == null) {
            Res.string.tool_exiftool_exit_code.text(code)
        } else {
            error?.let(::raw)
        }
        return MetadataWriteResult(code, warnings, message, lines.joinToString("\n"))
    }
}
