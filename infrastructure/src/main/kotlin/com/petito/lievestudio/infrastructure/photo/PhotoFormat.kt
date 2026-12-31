package com.petito.lievestudio.infrastructure.photo

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Formato vero, dai primi byte: l'estensione può essere sbagliata. */
internal fun formatOf(bytes: ByteArray): String? {
    val head = String(bytes, 0, minOf(12, bytes.size), Charsets.ISO_8859_1)
    return when {
        head.startsWith("\u00FF\u00D8\u00FF") -> "JPG"
        head.startsWith("\u0089PNG") -> "PNG"
        head.startsWith("GIF8") -> "GIF"
        head.startsWith("RIFF") && head.endsWith("WEBP") -> "WebP"
        head.drop(4) in setOf("ftypheic", "ftypheix", "ftyphevc", "ftypmif1", "ftypmsf1") -> "HEIC"
        else -> null
    }
}

/** Formato vero di un file .jpg, null se è davvero un JPG o se non si riconosce. */
internal fun disguisedFormat(file: Path): String? = try {
    formatOf(Files.newInputStream(file).use { it.readNBytes(12) }).takeIf { it != "JPG" }
} catch (e: IOException) {
    null
}
