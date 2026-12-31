package com.petito.lievestudio.domain.model

import com.petito.lievestudio.domain.naming.FileNameParts
import com.petito.lievestudio.domain.compression.OutputNamePolicy
import java.nio.file.Path
import java.time.Instant

/** Tipo di media riconosciuto dall'inventario (§3.2). */
enum class MediaKind { PHOTO, VIDEO }

/**
 * Formati ammessi. Il confronto è senza distinzione di maiuscole, la grafia originale
 * viene conservata dalla rinomina. Nessun formato aggiunto implicitamente (RAW...).
 */
object MediaFormats {
    val photoExtensions: Set<String> = setOf("jpg", "jpeg", "png", "heic", "heif")
    val videoExtensions: Set<String> = setOf("mp4", "mov", "m4v")

    /** Estensioni di file ausiliari che seguono il media per nome e non vanno modificati. */
    val sidecarExtensions: Set<String> = setOf("xmp", "aae")

    fun kindOf(fileName: String): MediaKind? {
        val ext = FileNameParts.of(fileName).extension?.lowercase() ?: return null
        return when (ext) {
            in photoExtensions -> MediaKind.PHOTO
            in videoExtensions -> MediaKind.VIDEO
            else -> null
        }
    }
}

/** Identità di sessione, distinta dal nome del file. */
@JvmInline
value class MediaId(val value: String) {
    override fun toString(): String = value
}

/** Identità, dimensione e mtime per i controlli ottimistici prima di ogni scrittura. */
data class FileFingerprint(
    val fileKey: String?,
    val sizeBytes: Long,
    val modifiedAt: Instant,
)

/**
 * Un media del primo livello della cartella. Nessun contenuto binario nello stato.
 */
data class MediaItem(
    val id: MediaId,
    val fileName: String,
    val kind: MediaKind,
    val sizeBytes: Long,
    val createdAt: Instant?,
    val modifiedAt: Instant,
    val fileKey: String?,
    /** Formato vero di un finto JPG ("PNG", "WebP", "HEIC" o "GIF" con estensione .jpg), altrimenti null. */
    val realFormat: String? = null,
) {
    val extension: String? get() = FileNameParts.of(fileName).extension
    val baseName: String get() = FileNameParts.of(fileName).base
    val fingerprint: FileFingerprint get() = FileFingerprint(fileKey, sizeBytes, modifiedAt)
    val isCompressedCopy: Boolean get() = OutputNamePolicy.isCompressedCopyName(fileName)
}

enum class ExclusionReason { DIRECTORY, HIDDEN, SYMBOLIC_LINK, UNSUPPORTED_FORMAT, SIDECAR, UNREADABLE }

data class ExcludedEntry(val name: String, val reason: ExclusionReason)

/**
 * Fotografia immutabile della cartella attiva. La revisione cresce a ogni scansione,
 * così i risultati asincroni possono essere scartati se obsoleti.
 */
data class FolderSnapshot(
    val sessionId: Long,
    val folder: Path,
    val revision: Long,
    val items: List<MediaItem>,
    val excluded: List<ExcludedEntry>,
    /** Tutti i nomi presenti al primo livello, inclusi quelli esclusi: servono per i conflitti. */
    val allNames: Set<String>,
    val caseInsensitive: Boolean,
    val writable: Boolean,
) {
    val folderName: String get() = folder.shownName ?: folder.toString()
    val photoCount: Int get() = items.count { it.kind == MediaKind.PHOTO }
    val videoCount: Int get() = items.count { it.kind == MediaKind.VIDEO }

    fun byId(id: MediaId): MediaItem? = items.firstOrNull { it.id == id }
    fun pathOf(item: MediaItem): Path = folder.resolve(item.fileName)
}

/** Nome come lo mostra il Finder: su disco macOS salva "/" come ":" (carattere vietato nei nomi Windows). */
fun String.asShown(): String = replace(':', '/')

val Path.shownName: String? get() = fileName?.toString()?.asShown()
