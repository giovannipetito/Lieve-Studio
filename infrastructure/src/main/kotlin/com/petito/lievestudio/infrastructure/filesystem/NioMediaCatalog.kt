package com.petito.lievestudio.infrastructure.filesystem

import com.petito.lievestudio.domain.conversion.ConversionRules
import com.petito.lievestudio.infrastructure.photo.disguisedFormat
import com.petito.lievestudio.application.port.FolderProblem
import com.petito.lievestudio.application.port.FolderScanResult
import com.petito.lievestudio.application.port.MediaCatalog
import com.petito.lievestudio.application.port.PathPolicy
import com.petito.lievestudio.domain.model.ExcludedEntry
import com.petito.lievestudio.domain.model.ExclusionReason
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaFormats
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.naming.FileNameParts
import com.petito.lievestudio.domain.naming.NaturalOrderComparator
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/**
 * Inventario del primo livello. Esclude directory, file nascosti e tecnici, link simbolici e
 * punti di reindirizzamento (mai seguiti), motivando ogni esclusione.
 */
class NioMediaCatalog : MediaCatalog {

    override suspend fun scan(
        folder: Path,
        sessionId: Long,
        revision: Long,
        previous: FolderSnapshot?,
        renamed: Map<String, String>,
    ): FolderScanResult {
        if (!Files.exists(folder)) {
            return FolderScanResult.Failure(folder, if (isVolumeMissing(folder)) FolderProblem.DISCONNECTED else FolderProblem.NOT_FOUND, null)
        }
        if (!Files.isDirectory(folder)) return FolderScanResult.Failure(folder, FolderProblem.NOT_A_DIRECTORY, null)

        val items = ArrayList<MediaItem>()
        val excluded = ArrayList<ExcludedEntry>()
        val allNames = LinkedHashSet<String>()
        // nuovo nome → vecchio nome, per ritrovare l'identità dopo una rinomina dell'app.
        val reverseRenamed = renamed.entries.associate { (old, new) -> new to old }
        val previousByName = previous?.items?.associateBy { it.fileName }.orEmpty()

        try {
            Files.newDirectoryStream(folder).use { stream ->
                for (entry in stream) {
                    val name = entry.fileName?.toString() ?: continue
                    allNames += name
                    val attrs = try {
                        Files.readAttributes(entry, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    } catch (e: IOException) {
                        excluded += ExcludedEntry(name, ExclusionReason.UNREADABLE); continue
                    }
                    val reason = when {
                        attrs.isSymbolicLink || attrs.isOther -> ExclusionReason.SYMBOLIC_LINK
                        attrs.isDirectory -> ExclusionReason.DIRECTORY
                        name.startsWith(".") || isHidden(entry) -> ExclusionReason.HIDDEN
                        else -> null
                    }
                    if (reason != null) {
                        excluded += ExcludedEntry(name, reason); continue
                    }
                    val kind = MediaFormats.kindOf(name)
                    if (kind == null) {
                        val ext = FileNameParts.of(name).extension?.lowercase()
                        excluded += ExcludedEntry(
                            name,
                            if (ext in MediaFormats.sidecarExtensions) ExclusionReason.SIDECAR else ExclusionReason.UNSUPPORTED_FORMAT,
                        )
                        continue
                    }
                    val fileKey = attrs.fileKey()?.toString()
                    val created = attrs.creationTime()?.toInstant()?.takeIf { it.epochSecond > 0 }
                    val modified = attrs.lastModifiedTime().toInstant()
                    val id = when {
                        fileKey != null -> MediaId("k:$fileKey")
                        else -> {
                            val oldName = reverseRenamed[name] ?: name
                            previousByName[oldName]
                                ?.takeIf { it.sizeBytes == attrs.size() && it.modifiedAt == modified }
                                ?.id
                                ?: MediaId("n:" + UUID.randomUUID())
                        }
                    }
                    items += MediaItem(
                        id, name, kind, attrs.size(), created, modified, fileKey,
                        realFormat = if (ConversionRules.isJpeg(name)) disguisedFormat(entry) else null,
                    )
                }
            }
        } catch (e: AccessDeniedException) {
            return FolderScanResult.Failure(folder, FolderProblem.PERMISSION_DENIED, e.message)
        } catch (e: NoSuchFileException) {
            return FolderScanResult.Failure(folder, FolderProblem.DISCONNECTED, e.message)
        } catch (e: NotDirectoryException) {
            return FolderScanResult.Failure(folder, FolderProblem.NOT_A_DIRECTORY, e.message)
        } catch (e: IOException) {
            return FolderScanResult.Failure(folder, FolderProblem.UNKNOWN, e.message)
        }

        items.sortWith { a, b -> NaturalOrderComparator.compare(a.fileName, b.fileName) }
        excluded.sortWith { a, b -> NaturalOrderComparator.compare(a.name, b.name) }
        val snapshot = FolderSnapshot(
            sessionId = sessionId,
            folder = folder,
            revision = revision,
            items = items,
            excluded = excluded,
            allNames = allNames,
            caseInsensitive = detectCaseInsensitive(folder, allNames),
            writable = Files.isWritable(folder),
        )
        return FolderScanResult.Success(snapshot)
    }

    private fun isHidden(path: Path): Boolean = runCatching { Files.isHidden(path) }.getOrDefault(false)

    private fun isVolumeMissing(folder: Path): Boolean {
        val parts = folder.toAbsolutePath().normalize()
        // /Volumes/<disco>/... su macOS, lettera di unità su Windows.
        if (parts.nameCount >= 2 && parts.getName(0).toString() == "Volumes") {
            return !Files.exists(parts.root.resolve(parts.subpath(0, 2)))
        }
        return parts.root != null && !Files.exists(parts.root)
    }

    /**
     * Il volume distingue le maiuscole? Si prova con un nome esistente scritto con grafia
     * diversa: nessuna scrittura sul disco.
     */
    private fun detectCaseInsensitive(folder: Path, names: Set<String>): Boolean {
        val probe = names.firstOrNull { it.uppercase() != it.lowercase() && it.uppercase() !in names && it.lowercase() !in names }
            ?: return defaultCaseInsensitive()
        val variant = if (probe.uppercase() != probe) probe.uppercase() else probe.lowercase()
        return runCatching { Files.exists(folder.resolve(variant), LinkOption.NOFOLLOW_LINKS) }.getOrDefault(true)
    }

    private fun defaultCaseInsensitive(): Boolean {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return os.contains("mac") || os.contains("win")
    }
}

class NioPathPolicy : PathPolicy {
    /** Cartella canonica reale. Un link viene risolto solo per scegliere la cartella stessa. */
    override fun canonicalFolder(path: Path): Path? = runCatching {
        val real = path.toRealPath()
        if (Files.isDirectory(real)) real else null
    }.getOrNull()

    /** Il file deve trovarsi al primo livello della cartella e non essere un link che ne esce. */
    override fun isDirectChild(folder: Path, file: Path): Boolean = runCatching {
        if (Files.isSymbolicLink(file)) return false
        val parent = file.toAbsolutePath().normalize().parent ?: return false
        Files.isSameFile(parent, folder) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
    }.getOrDefault(false)

    override fun isDirectory(path: Path): Boolean = runCatching { Files.isDirectory(path) }.getOrDefault(false)
}
