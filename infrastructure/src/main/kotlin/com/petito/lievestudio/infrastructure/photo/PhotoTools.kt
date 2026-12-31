package com.petito.lievestudio.infrastructure.photo

import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.application.port.PhotoCompression
import com.petito.lievestudio.application.port.PhotoCompressor
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import javax.imageio.stream.FileImageInputStream

/** Argomenti fissi. Risoluzione e dettaglio del colore (4:4:4) restano quelli dell'originale. */
object PhotoArguments {
    /**
     * Distanza percettiva di jpegli: 1.0 è la soglia di visibilità, 0.5 lascia un margine ampio.
     * Su foto reali: SSIMULACRA2 88–91. Sotto 0.3 le foto dei telefoni diventano più grandi dell'originale.
     */
    const val JPEG_DISTANCE = "0.5"

    /** 16 bit: la decodifica non aggiunge arrotondamenti prima della nuova codifica. */
    fun decodeJpeg(input: String, output: String) = listOf(input, output, "--bitdepth", "16", "--quiet")

    fun encodeJpeg(input: String, output: String) =
        listOf(input, output, "-d", JPEG_DISTANCE, "--chroma_subsampling", "444", "-p", "2", "--quiet")

    /** Senza perdita; tutti i metadati del PNG restano al loro posto. */
    fun optimizePng(input: String, output: String) = listOf("-o", "4", "--strip", "none", "--preserve", "--out", output, input)
}

private fun ByteArray.byte(i: Int): Int = this[i].toInt() and 0xFF

/** Chiama [action] con posizione, marcatore e lunghezza di ogni segmento del JPEG, anche tra i dati compressi. */
private inline fun forEachSegment(jpeg: ByteArray, action: (start: Int, marker: Int, length: Int) -> Unit) {
    var i = 2 // dopo l'inizio immagine (FF D8)
    while (i + 3 < jpeg.size) {
        val marker = jpeg.byte(i + 1)
        // Dati compressi, FF di riempimento o marcatori senza lunghezza: si avanza fino al prossimo segmento.
        if (jpeg.byte(i) != 0xFF || marker == 0x00 || marker == 0xFF || marker in 0xD0..0xD7) { i++; continue }
        if (marker == 0xD9) break
        val length = (jpeg.byte(i + 2) shl 8) or jpeg.byte(i + 3)
        action(i, marker, length)
        i += 2 + length
    }
}

/**
 * Toglie i segmenti DHT senza tabelle (`FF C4 00 02`), tipici delle foto passate da WhatsApp: sono innocui e
 * non cambiano l'immagine, ma djpegli li rifiuta. Restituisce lo stesso array se non ce ne sono.
 */
internal fun withoutEmptyHuffmanTables(jpeg: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(jpeg.size)
    var copied = 0
    forEachSegment(jpeg) { start, marker, length ->
        if (marker == 0xC4 && length == 2) {
            out.write(jpeg, copied, start - copied)
            copied = start + 4
        }
    }
    if (copied == 0) return jpeg
    out.write(jpeg, copied, jpeg.size - copied)
    return out.toByteArray()
}

/** Quattro componenti: ciano, magenta, giallo e nero. */
private fun isCmyk(jpeg: ByteArray): Boolean {
    forEachSegment(jpeg) { start, marker, _ ->
        if (marker in 0xC0..0xCF && marker !in setOf(0xC4, 0xC8, 0xCC)) return jpeg.getOrNull(start + 9)?.toInt() == 4
    }
    return false
}

/**
 * JPEG con dati mancanti o illeggibili: djpegli spesso lo accetta e ne perde una parte, il lettore di Java lo segnala
 * con un avviso. Se invece non riesce ad aprirlo (altro formato, CMYK) decide djpegli.
 */
internal fun isDamagedJpeg(file: Path): Boolean {
    val reader = ImageIO.getImageReadersByFormatName("jpeg").next()
    var damaged = false
    try {
        FileImageInputStream(file.toFile()).use { input ->
            reader.setInput(input, true, true)
            reader.addIIOReadWarningListener { _, _ -> damaged = true }
            // Tutti i dati vengono letti, ma in memoria resta un punto ogni 16.
            reader.readRaster(0, reader.defaultReadParam.apply { setSourceSubsampling(16, 16, 0, 0) })
        }
    } catch (e: IOException) {
        // Conta solo l'eventuale avviso arrivato prima.
    } catch (e: RuntimeException) {
        // Come sopra: il lettore può fallire anche così su file malformati.
    } finally {
        reader.dispose()
    }
    return damaged
}

private val DAMAGED = listOf("decoding failed", "crc mismatch", "invalid data", "invalid header", "inflate", "deflate", "truncated")

/** Perché lo strumento non ha accettato la foto [bytes], attesa nel formato [expected] (JPG o PNG). */
internal fun photoFailure(bytes: ByteArray, expected: String, toolOutput: String, exitCode: Int): Localized {
    val format = formatOf(bytes)
    return when {
        format == null -> Res.string.compress_error_not_photo.text()
        format != expected && (expected != "JPG" || format == "GIF") -> Res.string.compress_error_wrong_extension.text(format)
        format != expected -> Res.string.compress_error_fake_jpg.text(format)
        format == "JPG" && isCmyk(bytes) -> Res.string.compress_error_cmyk.text()
        DAMAGED.any { it in toolOutput.lowercase() } -> Res.string.compress_error_damaged_photo.text()
        else -> Res.string.compress_failed_unexpected.text(exitCode)
    }
}

/**
 * JPEG con jpegli, PNG con oxipng. Gli strumenti lavorano nella cartella privata, su una copia con un
 * nome semplice: su Windows non leggerebbero percorsi con emoji o alfabeti diversi da quello di sistema.
 */
class ToolPhotoCompressor(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
    private val metadata: MetadataWriter,
    private val io: CoroutineDispatcher,
) : PhotoCompressor {
    override suspend fun compress(source: Path, output: Path): PhotoCompression {
        val log = mutableListOf<String>()
        val png = output.fileName.toString().endsWith(".png")
        val input = output.resolveSibling(if (png) "input.png" else "input.jpg")
        withContext(io) {
            if (png) Files.copy(source, input, StandardCopyOption.COPY_ATTRIBUTES)
            else Files.write(input, withoutEmptyHuffmanTables(Files.readAllBytes(source)))
        }

        suspend fun tool(tool: ExternalTool, args: List<String>): Localized? {
            val command = locator.command(tool) ?: return Res.string.tool_missing.text(tool.displayName)
            log += (listOf(tool.displayName) + args).joinToString(" ")
            val result = runner.run(command + args, workingDir = output.parent.toFile())
            result.stderr.lines().filterTo(log) { it.isNotBlank() }
            if (result.exitCode == 0) return null
            val bytes = withContext(io) { Files.readAllBytes(input) }
            return photoFailure(bytes, if (png) "PNG" else "JPG", result.stderr + result.stdoutText, result.exitCode)
        }

        val out = output.fileName.toString()
        val error = if (png) {
            tool(ExternalTool.OXIPNG, PhotoArguments.optimizePng("input.png", out))
        } else if (withContext(io) { isDamagedJpeg(input) }) {
            Res.string.compress_error_damaged_photo.text()
        } else {
            tool(ExternalTool.DJPEGLI, PhotoArguments.decodeJpeg("input.jpg", "decoded.png"))
                ?: tool(ExternalTool.CJPEGLI, PhotoArguments.encodeJpeg("decoded.png", out))
                ?: metadata.copyAll(source, output).let { result ->
                    log += result.log.lines().filter { it.isNotBlank() }
                    result.error
                }
        }
        return PhotoCompression(log, error)
    }
}
