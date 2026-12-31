package com.petito.lievestudio.application.conversion

import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.numbering.RenameHistory
import com.petito.lievestudio.application.numbering.sameFile
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.operation.OperationKind
import com.petito.lievestudio.application.port.DesktopShell
import com.petito.lievestudio.application.port.FileOperationException
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.MediaConverter
import com.petito.lievestudio.domain.conversion.ConversionRules
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

interface ConversionListener {
    fun onFile(index: Int, item: MediaItem)

    /** Avanzamento del video in corso, da 0 a 1. */
    fun onProgress(fraction: Double)

    /** [newName]: nome del file convertito. [error] null = riuscito. */
    fun onResult(item: MediaItem, newName: String, error: Localized?)
}

/**
 * Converte le foto in JPG e i video in MP4, uno alla volta. L'originale va nel Cestino solo quando il
 * nuovo file è completo. Un file non riuscito resta com'è e non ferma gli altri; l'annullamento
 * conserva i file già convertiti.
 */
class ConvertFiles(
    private val session: FolderSession,
    private val files: FileOperations,
    private val converter: MediaConverter,
    private val shell: DesktopShell,
    private val coordinator: OperationCoordinator,
    private val history: RenameHistory,
) {
    suspend operator fun invoke(snapshot: FolderSnapshot, items: List<MediaItem>, listener: ConversionListener) =
        coordinator.runExclusive(OperationKind.CONVERSION) {
            val converted = mutableMapOf<String, String>()
            try {
                items.forEachIndexed { index, item ->
                    val extension = ConversionRules.targetExtension(item) ?: return@forEachIndexed
                    // Un finto JPG tiene il suo nome: cambia solo il contenuto.
                    val newName = if (item.realFormat != null) item.fileName else ConversionRules.targetName(item.fileName, extension)
                    listener.onFile(index, item)
                    val error = convert(snapshot, item, newName, listener)
                    if (error == null) converted[item.fileName] = newName
                    listener.onResult(item, newName, error)
                }
            } finally {
                withContext(NonCancellable) { session.refresh(converted) }
            }
        }

    private suspend fun convert(snapshot: FolderSnapshot, item: MediaItem, newName: String, listener: ConversionListener): Localized? {
        val source = snapshot.pathOf(item)
        val target = snapshot.folder.resolve(newName)
        suspend fun unchanged() = files.fingerprint(source)?.let { sameFile(it, item.fingerprint) } == true
        if (!unchanged()) return Res.string.compress_error_changed.text()
        val sameName = target == source
        if (!sameName && files.exists(target)) return Res.string.rename_error_target_taken.text(newName)
        try {
            val dir = files.createPrivateDirectory(snapshot.folder, ".lieve-convert-")
            try {
                val output = dir.resolve("output." + newName.substringAfterLast('.'))
                val error = when (item.kind) {
                    MediaKind.PHOTO -> converter.toJpeg(source, output)
                    MediaKind.VIDEO -> converter.toMp4(source, output, listener::onProgress)
                }
                if (error != null) return error
                if ((files.size(output) ?: 0L) <= 0L) return Res.string.compress_error_no_valid_output.text()
                // L'originale può essere cambiato durante la conversione: in quel caso non si tocca.
                if (!unchanged()) return Res.string.compress_error_changed.text()
                return withContext(NonCancellable) {
                    files.prepareReplacement(source, output)
                    // Con lo stesso nome il posto si libera solo quando l'originale è nel Cestino.
                    if (!sameName) files.moveNoReplace(output, target)
                    if (shell.moveToTrash(source)) {
                        if (sameName) files.moveNoReplace(output, target)
                        history.recordConversion(snapshot, item.fileName, newName)
                        null
                    } else {
                        // Senza Cestino resta solo l'originale, mai due copie dello stesso file.
                        if (!sameName) files.deleteIfExists(target)
                        Res.string.convert_error_no_trash.text()
                    }
                }
            } finally {
                withContext(NonCancellable) { files.deletePrivateDirectory(dir) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FileOperationException) {
            return when (e.kind) {
                FileOperationException.Kind.ALREADY_EXISTS -> Res.string.rename_error_target_taken.text(newName)
                FileOperationException.Kind.ACCESS_DENIED -> Res.string.error_folder_not_writable.text()
                FileOperationException.Kind.NO_SPACE -> Res.string.compress_error_disk_full.text()
                else -> e.text
            }
        } catch (e: Exception) {
            return Res.string.compress_error_disk.text()
        }
    }
}
