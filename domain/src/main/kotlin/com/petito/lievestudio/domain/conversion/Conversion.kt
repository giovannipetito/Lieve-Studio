package com.petito.lievestudio.domain.conversion

import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.naming.FileNameParts

/** Le foto diventano JPG, i video MP4. */
object ConversionRules {
    private val jpeg = setOf("jpg", "jpeg")

    /** Estensione di arrivo; null se il file è già nel formato giusto. */
    fun targetExtension(item: MediaItem): String? {
        val current = item.extension?.lowercase()
        return when (item.kind) {
            MediaKind.PHOTO -> "jpg".takeIf { current !in jpeg || (item.realFormat != null && item.realFormat != "GIF") }
            MediaKind.VIDEO -> "mp4".takeIf { current != "mp4" }
        }
    }

    fun isJpeg(fileName: String): Boolean = FileNameParts.of(fileName).extension?.lowercase() in jpeg

    fun targetName(fileName: String, extension: String): String = FileNameParts.of(fileName).base + ".$extension"
}
