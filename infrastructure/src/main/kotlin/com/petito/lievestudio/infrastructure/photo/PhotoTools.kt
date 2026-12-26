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
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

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
        withContext(io) { Files.copy(source, input, StandardCopyOption.COPY_ATTRIBUTES) }

        suspend fun tool(tool: ExternalTool, args: List<String>): Localized? {
            val command = locator.command(tool) ?: return Res.string.tool_missing.text(tool.displayName)
            log += (listOf(tool.displayName) + args).joinToString(" ")
            val result = runner.run(command + args, workingDir = output.parent.toFile())
            result.stderr.lines().filterTo(log) { it.isNotBlank() }
            return if (result.exitCode == 0) null else Res.string.compress_failed_exit_code.text(result.exitCode)
        }

        val out = output.fileName.toString()
        val error = if (png) {
            tool(ExternalTool.OXIPNG, PhotoArguments.optimizePng("input.png", out))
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
