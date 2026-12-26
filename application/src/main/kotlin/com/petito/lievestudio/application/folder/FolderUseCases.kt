package com.petito.lievestudio.application.folder

import com.petito.lievestudio.application.port.FolderPicker
import com.petito.lievestudio.application.port.PathPolicy
import com.petito.lievestudio.application.port.ThumbnailProvider
import com.petito.lievestudio.domain.model.MediaKind
import java.nio.file.Path

class OpenFolder(private val session: FolderSession) {
    suspend operator fun invoke(folder: Path): Boolean = session.open(folder)
}

class PickFolder(private val picker: FolderPicker) {
    suspend operator fun invoke(initial: Path?): Path? = picker.pickFolder(initial)
}

/** Esito di un rilascio sulla testata: una sola cartella cambia contesto. */
sealed interface FolderDropResult {
    data class Folder(val path: Path) : FolderDropResult
    data object NotAFolder : FolderDropResult
    data object Ambiguous : FolderDropResult
}

class ClassifyFolderDrop(private val pathPolicy: PathPolicy) {
    operator fun invoke(dropped: List<Path>): FolderDropResult {
        if (dropped.size != 1) return FolderDropResult.Ambiguous
        val path = dropped.single()
        return if (pathPolicy.isDirectory(path)) FolderDropResult.Folder(path) else FolderDropResult.NotAFolder
    }
}

class LoadThumbnail(private val provider: ThumbnailProvider) {
    suspend operator fun invoke(file: Path, kind: MediaKind, maxEdge: Int): ByteArray? =
        provider.thumbnail(file, kind, maxEdge)
}
