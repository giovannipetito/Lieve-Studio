package com.petito.lievestudio.application.port

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.LocalizedError
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.model.FileFingerprint
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

enum class OsFamily { MAC, WINDOWS, OTHER }

/** Sistema e CPU del runtime effettivo (anche Intel in traduzione su Apple Silicon). */
data class HostPlatform(val os: OsFamily, val arch: String) {
    /** Nome della cartella risorse per sistema e CPU, es. macos-arm64, windows-x64. */
    val resourceKey: String
        get() = when (os) {
            OsFamily.MAC -> "macos"
            OsFamily.WINDOWS -> "windows"
            OsFamily.OTHER -> "linux"
        } + "-" + arch

    companion object {
        fun current(): HostPlatform {
            val name = System.getProperty("os.name").orEmpty().lowercase()
            val os = when {
                name.contains("mac") || name.contains("darwin") -> OsFamily.MAC
                name.contains("win") -> OsFamily.WINDOWS
                else -> OsFamily.OTHER
            }
            val arch = when (System.getProperty("os.arch").orEmpty().lowercase()) {
                "aarch64", "arm64" -> "arm64"
                "x86_64", "amd64", "x64" -> "x64"
                else -> System.getProperty("os.arch").orEmpty()
            }
            return HostPlatform(os, arch)
        }
    }
}

/** Dispatcher iniettati: Main per lo stato visivo, IO per disco e processi, Default per il calcolo. */
data class AppDispatchers(
    val main: CoroutineDispatcher,
    val io: CoroutineDispatcher,
    val default: CoroutineDispatcher,
)

// ---------------------------------------------------------------- Cartella

enum class FolderProblem { NOT_FOUND, NOT_A_DIRECTORY, PERMISSION_DENIED, DISCONNECTED, UNKNOWN }

sealed interface FolderScanResult {
    data class Success(val snapshot: FolderSnapshot) : FolderScanResult
    data class Failure(val folder: Path, val problem: FolderProblem, val detail: String?) : FolderScanResult
}

interface MediaCatalog {
    /**
     * Esamina i soli file regolari al primo livello. [previous] e [renamed] (vecchio → nuovo nome)
     * permettono di conservare l'identità dei media quando il filesystem non fornisce fileKey.
     */
    suspend fun scan(
        folder: Path,
        sessionId: Long,
        revision: Long,
        previous: FolderSnapshot?,
        renamed: Map<String, String> = emptyMap(),
    ): FolderScanResult
}

interface FolderWatcher {
    /** Emette quando il contenuto del primo livello cambia. È un aiuto: la verifica resta la scansione. */
    fun watch(folder: Path): Flow<Unit>
}

interface FolderPicker {
    /** Dialogo nativo per directory. null se l'utente annulla. */
    suspend fun pickFolder(initial: Path?): Path?
}

/** Regole per i percorsi accettati: niente link che escono dalla cartella. */
interface PathPolicy {
    fun canonicalFolder(path: Path): Path?
    fun isDirectChild(folder: Path, file: Path): Boolean
    fun isDirectory(path: Path): Boolean
}

// ---------------------------------------------------------------- File

class FileOperationException(override val text: Localized, val kind: Kind, cause: Throwable? = null) :
    Exception(text.it, cause), LocalizedError {
    constructor(message: String, kind: Kind, cause: Throwable? = null) : this(raw(message), kind, cause)

    enum class Kind { ALREADY_EXISTS, NOT_FOUND, ACCESS_DENIED, NO_SPACE, IN_USE, OTHER }
}

interface FileOperations {
    suspend fun exists(path: Path): Boolean
    suspend fun fingerprint(path: Path): FileFingerprint?

    /** Spostamento atomico nella stessa cartella, senza sovrascrittura. */
    @Throws(FileOperationException::class)
    suspend fun moveNoReplace(from: Path, to: Path)

    suspend fun size(path: Path): Long?
    suspend fun createPrivateDirectory(parent: Path, prefix: String): Path
    /** Elimina un file solo se esiste. Usato soltanto sui temporanei dell'operazione. */
    suspend fun deleteIfExists(path: Path)
    /** Dà a [replacement] le date di [original] sul disco e ne completa la scrittura, prima che lo sostituisca. */
    @Throws(FileOperationException::class)
    suspend fun prepareReplacement(original: Path, replacement: Path)
    /** Rimuove una directory privata dell'operazione con il suo contenuto (un solo livello). */
    suspend fun deletePrivateDirectory(dir: Path)
    suspend fun usableSpace(path: Path): Long?
    suspend fun isWritableDirectory(path: Path): Boolean
}

// ---------------------------------------------------------------- Registro rinomina

data class JournalEntry(val originalName: String, val tempName: String, val targetName: String)

/** Dove si trova il file di una voce del piano. */
enum class EntryLocation { ORIGINAL, TEMP, TARGET }

data class RenameJournalRecord(
    val token: String,
    val folder: String,
    val createdAt: Instant,
    val entries: List<JournalEntry>,
)

data class JournalState(
    val record: RenameJournalRecord,
    /** Ultima posizione registrata per indice di voce; le voci assenti sono ORIGINAL. */
    val locations: Map<Int, EntryLocation>,
)

/**
 * Registro di recupero: solo identificativi e percorsi, mai contenuti. Il piano è scritto
 * prima della prima mossa, poi ogni spostamento riuscito viene aggiunto in coda.
 */
interface RenameJournal {
    suspend fun begin(record: RenameJournalRecord)
    suspend fun markMoved(token: String, index: Int, location: EntryLocation)
    suspend fun readAll(): List<JournalState>
    suspend fun delete(token: String)
}

// ---------------------------------------------------------------- Metadati

data class MetadataTag(val group: String, val name: String, val value: String)

data class MetadataSnapshot(
    val tags: List<MetadataTag>,
    /** Data di acquisizione: DateTimeOriginal, poi CreateDate. Nessuna data inventata. */
    val captureDate: LocalDateTime?,
    val captureSource: String?,
    val fileModifyDate: String?,
    val error: String?,
) {
    fun valuesOf(name: String): List<MetadataTag> = tags.filter { it.name == name }
}

interface MetadataReader {
    suspend fun read(files: List<Path>): Map<Path, MetadataSnapshot>
}

data class MetadataWriteResult(
    val exitCode: Int,
    val warnings: List<String>,
    val error: Localized?,
    val log: String,
) {
    val succeeded: Boolean get() = exitCode == 0 && error == null
}

interface MetadataWriter {
    /**
     * Scrive DateTimeOriginal, CreateDate e ModifyDate nel formato EXIF senza creare copie
     * `_original`. Gli argomenti restano separati: il valore con spazio è un solo argomento.
     */
    suspend fun writeDates(file: Path, value: LocalDateTime): MetadataWriteResult

    /** Riporta gli stessi tre campi ai valori di [tags], gruppo per gruppo; quelli che non c'erano si tolgono. */
    suspend fun restoreDates(file: Path, tags: List<MetadataTag>): MetadataWriteResult

    /**
     * Copia in [target] tutti i metadati di [source]: date, GPS, orientamento, profilo colore.
     * [upright]: i pixel di [target] sono già dritti, quindi l'orientamento diventa quello normale.
     */
    suspend fun copyAll(source: Path, target: Path, upright: Boolean = false): MetadataWriteResult
}

data class FileTimeResult(val ok: Boolean, val message: Localized? = null)

interface FileTimeWriter {
    /** Imposta mtime e atime, come `touch -t`. Non tocca la data di creazione. */
    suspend fun setTimes(file: Path, instant: Instant): FileTimeResult
}

interface ZoneProvider {
    fun zone(): ZoneId
}

fun ZoneProvider.offsetAt(dateTime: LocalDateTime): List<ZoneOffset> = zone().rules.getValidOffsets(dateTime)

// ---------------------------------------------------------------- Video

data class VideoProbe(
    val durationSeconds: Double?,
    val videoTracks: Int,
    val audioTracks: Int,
    val otherTracks: Int,
    val raw: String,
)

sealed interface VideoProbeResult {
    data class Ok(val probe: VideoProbe) : VideoProbeResult
    data class Failed(val message: Localized, val raw: String) : VideoProbeResult
}

interface VideoProbePort {
    suspend fun probe(file: Path): VideoProbeResult
}

data class EncodeRequest(
    val input: Path,
    val temporaryOutput: Path,
    val presetValue: String,
)

/** Classificazione dell'insuccesso fatta dall'adattatore, che conosce il formato dei log. */
enum class EncodeFailure { NO_SPACE, CORRUPT_INPUT, INCOMPATIBLE_TRACK, ODD_DIMENSIONS, ACCESS_DENIED, TOOL_MISSING, UNKNOWN }

sealed interface EncodeEvent {
    data class Started(val commandLine: String, val toolVersion: String?) : EncodeEvent
    data class Progress(val outTimeSeconds: Double?, val ended: Boolean) : EncodeEvent
    data class Diagnostic(val line: String) : EncodeEvent
    data class Finished(val exitCode: Int, val failure: EncodeFailure?, val failureLine: Localized?) : EncodeEvent
}

interface VideoEncoder {
    /** Flusso freddo: la cancellazione del collector termina il processo e attende la chiusura. */
    fun encode(request: EncodeRequest): Flow<EncodeEvent>
}

// ---------------------------------------------------------------- Foto

/** [log]: comandi eseguiti e messaggi degli strumenti. [error] null = copia pronta. */
data class PhotoCompression(val log: List<String>, val error: Localized?)

interface PhotoCompressor {
    /**
     * Crea [output], con gli stessi metadati dell'originale, in una cartella privata usata anche per
     * i file intermedi. L'annullamento termina gli strumenti in esecuzione.
     */
    suspend fun compress(source: Path, output: Path): PhotoCompression
}

// ---------------------------------------------------------------- Conversione

/**
 * Crea [output] in una cartella privata usata anche per i file intermedi, con gli stessi metadati
 * dell'originale. Restituisce il motivo dell'insuccesso, null se riuscito. L'annullamento termina gli strumenti.
 */
interface MediaConverter {
    /** Da HEIC/HEIF o PNG: stessa risoluzione, foto già dritta, sfondo bianco al posto della trasparenza. */
    suspend fun toJpeg(source: Path, output: Path): Localized?

    /** [onProgress] da 0 a 1. */
    suspend fun toMp4(source: Path, output: Path, onProgress: (Double) -> Unit): Localized?
}

interface MonotonicClock {
    fun nanos(): Long
}

interface DesktopShell {
    /** Apre la cartella nel gestore di file; se è già aperta porta la sua finestra in primo piano. */
    fun openFolder(folder: Path): Boolean

    /** Sposta un file nel Cestino. false se non è possibile: il file resta dov'è, mai eliminato. */
    suspend fun moveToTrash(file: Path): Boolean
}

// ---------------------------------------------------------------- Miniature

interface ThumbnailProvider {
    /** Immagine codificata (JPEG/PNG) ridotta; null se nessun decoder è disponibile. */
    suspend fun thumbnail(file: Path, kind: MediaKind, maxEdge: Int): ByteArray?
}

// ---------------------------------------------------------------- Preferenze, appunti, strumenti

enum class ThemePreference { LIGHT, DARK }

interface PreferencesStore {
    /** null = mai scelto: si propone il tema del sistema. */
    fun readTheme(): ThemePreference?
    fun writeTheme(theme: ThemePreference): Result<Unit>
    /** null = mai scelta: si usa [Language.DEFAULT]. */
    fun readLanguage(): Language?
    fun writeLanguage(language: Language): Result<Unit>
}

enum class ExternalTool(val displayName: String) {
    FFMPEG("FFmpeg"),
    FFPROBE("FFprobe"),
    EXIFTOOL("ExifTool"),
    CJPEGLI("cjpegli"),
    DJPEGLI("djpegli"),
    OXIPNG("oxipng"),
}

data class ToolStatus(val tool: ExternalTool, val path: Path?, val version: String?, val platform: String) {
    val available: Boolean get() = path != null
}

interface ToolInventory {
    fun status(tool: ExternalTool): ToolStatus
    suspend fun version(tool: ExternalTool): String?
}
