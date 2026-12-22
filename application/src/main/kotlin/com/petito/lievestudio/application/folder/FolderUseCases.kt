package com.petito.lievestudio.application.folder

import com.petito.lievestudio.application.port.FolderPicker
import com.petito.lievestudio.application.port.PathPolicy
import com.petito.lievestudio.application.port.ThumbnailProvider
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import java.nio.file.Path

class OpenFolder(private val session: FolderSession) {
    suspend operator fun invoke(folder: Path): Boolean = session.open(folder)
}

class RefreshFolder(private val session: FolderSession) {
    suspend operator fun invoke() = session.refresh()
}

class PickFolder(private val picker: FolderPicker) {
    suspend operator fun invoke(initial: Path?): Path? = picker.pickFolder(initial)
}

/** Esito della verifica di un video trascinato nel terzo tab (§3.2). */
sealed interface VideoDropResult {
    data class Selected(val item: MediaItem) : VideoDropResult
    data object NotInFolder : VideoDropResult
    data object NotAVideo : VideoDropResult
    data object Ambiguous : VideoDropResult
}

/** Un video estraneo non può cambiare implicitamente la cartella attiva. */
class SelectFolderVideo(private val pathPolicy: PathPolicy) {
    operator fun invoke(snapshot: FolderSnapshot, dropped: List<Path>): VideoDropResult {
        if (dropped.size != 1) return VideoDropResult.Ambiguous
        val file = dropped.single()
        if (!pathPolicy.isDirectChild(snapshot.folder, file)) return VideoDropResult.NotInFolder
        val name = file.fileName?.toString() ?: return VideoDropResult.NotInFolder
        val item = snapshot.items.firstOrNull { it.fileName == name } ?: return VideoDropResult.NotAVideo
        return if (item.kind == MediaKind.VIDEO) VideoDropResult.Selected(item) else VideoDropResult.NotAVideo
    }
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
