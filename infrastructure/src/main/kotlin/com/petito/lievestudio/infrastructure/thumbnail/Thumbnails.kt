package com.petito.lievestudio.infrastructure.thumbnail

import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.OsFamily
import com.petito.lievestudio.application.port.ThumbnailProvider
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.naming.FileNameParts
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.imageio.ImageReader
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Miniature con decodifica limitata (pool di 3), mai l'intera foto alla risoluzione piena se
 * evitabile. Catena: ImageIO (JPEG/PNG) → servizio di sistema macOS `sips` (HEIC) → fotogramma
 * FFmpeg (video, HEIC su Windows). Se nessun decoder riesce restituisce null: la UI mostra un
 * segnaposto esplicito e il file resta nell'elenco.
 */
class CompositeThumbnailProvider(
    private val host: HostPlatform,
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
    private val io: CoroutineDispatcher,
) : ThumbnailProvider {
    private val limiter = Semaphore(3)

    override suspend fun thumbnail(file: Path, kind: MediaKind, maxEdge: Int): ByteArray? = limiter.withPermit {
        withContext(io) {
            val ext = FileNameParts.of(file.fileName.toString()).extension?.lowercase()
            when {
                kind == MediaKind.VIDEO -> ffmpegFrame(file, maxEdge, seek = "0.5") ?: ffmpegFrame(file, maxEdge, seek = null)
                ext == "heic" || ext == "heif" -> (if (host.os == OsFamily.MAC) sips(file, maxEdge) else null) ?: ffmpegFrame(file, maxEdge, null)
                else -> runCatching { imageIo(file, maxEdge) }.getOrNull() ?: ffmpegFrame(file, maxEdge, null)
            }
        }
    }

    private fun imageIo(file: Path, maxEdge: Int): ByteArray? {
        ImageIO.createImageInputStream(file.toFile()).use { input ->
            val reader: ImageReader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                val param = reader.defaultReadParam
                val sub = max(1, max(w, h) / (maxEdge * 2))
                param.setSourceSubsampling(sub, sub, 0, 0)
                val image = reader.read(0, param) ?: return null
                val orientation = if (reader.formatName.lowercase().contains("jp")) ExifOrientation.read(file) else 1
                return encode(orient(scale(image, maxEdge), orientation))
            } finally {
                reader.dispose()
            }
        }
    }

    private suspend fun sips(file: Path, maxEdge: Int): ByteArray? {
        val sips = Path.of("/usr/bin/sips")
        if (!Files.isExecutable(sips)) return null
        val out = Files.createTempFile("lieve-thumb-", ".jpg")
        return try {
            val r = runner.run(
                listOf(sips.toString(), "-s", "format", "jpeg", "-Z", maxEdge.toString(), file.toString(), "--out", out.toString()),
                timeoutMillis = 20_000,
            )
            if (r.exitCode == 0 && Files.size(out) > 0) Files.readAllBytes(out) else null
        } catch (e: Exception) {
            null
        } finally {
            Files.deleteIfExists(out)
        }
    }

    /** Un solo fotogramma ridotto per l'anteprima; non riguarda la compressione. */
    private suspend fun ffmpegFrame(file: Path, maxEdge: Int, seek: String?): ByteArray? {
        val ffmpeg = locator.command(ExternalTool.FFMPEG) ?: return null
        val args = ffmpeg + listOf("-nostdin", "-v", "error") +
            (if (seek != null) listOf("-ss", seek) else emptyList()) +
            listOf(
                "-i", file.toAbsolutePath().toString(),
                "-frames:v", "1",
                "-vf", "scale=w=$maxEdge:h=$maxEdge:force_original_aspect_ratio=decrease",
                "-f", "image2pipe", "-c:v", "mjpeg", "-q:v", "4", "pipe:1",
            )
        return try {
            val r = runner.run(args, timeoutMillis = 30_000, maxStdoutBytes = 4 * 1024 * 1024)
            r.stdout.takeIf { r.exitCode == 0 && it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    private fun scale(src: BufferedImage, maxEdge: Int): BufferedImage {
        val ratio = maxEdge.toDouble() / max(src.width, src.height)
        if (ratio >= 1.0) return toRgb(src)
        val w = max(1, (src.width * ratio).roundToInt())
        val h = max(1, (src.height * ratio).roundToInt())
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, w, h)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return out
    }

    private fun toRgb(src: BufferedImage): BufferedImage {
        if (src.type == BufferedImage.TYPE_INT_RGB) return src
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, src.width, src.height)
        g.drawImage(src, 0, 0, null)
        g.dispose()
        return out
    }

    /** Applica l'orientamento EXIF (1..8) per non mostrare le foto ruotate. */
    private fun orient(src: BufferedImage, orientation: Int): BufferedImage {
        if (orientation !in 2..8) return src
        val w = src.width.toDouble()
        val h = src.height.toDouble()
        val swap = orientation >= 5
        val t = AffineTransform()
        when (orientation) {
            2 -> { t.scale(-1.0, 1.0); t.translate(-w, 0.0) }
            3 -> { t.translate(w, h); t.rotate(Math.PI) }
            4 -> { t.scale(1.0, -1.0); t.translate(0.0, -h) }
            5 -> { t.rotate(-Math.PI / 2); t.scale(-1.0, 1.0) }
            6 -> { t.translate(h, 0.0); t.rotate(Math.PI / 2) }
            7 -> { t.scale(-1.0, 1.0); t.translate(-h, 0.0); t.translate(0.0, w); t.rotate(3 * Math.PI / 2) }
            8 -> { t.translate(0.0, w); t.rotate(3 * Math.PI / 2) }
        }
        val out = BufferedImage(if (swap) src.height else src.width, if (swap) src.width else src.height, BufferedImage.TYPE_INT_RGB)
        val g = out.createGraphics()
        g.drawImage(src, t, null)
        g.dispose()
        return out
    }

    private fun encode(image: BufferedImage): ByteArray {
        val out = ByteArrayOutputStream()
        ImageIO.write(image, "jpg", out)
        return out.toByteArray()
    }
}

/** Lettura minima del tag Orientation (0x0112) dall'APP1 di un JPEG, senza dipendenze. */
object ExifOrientation {
    fun read(file: Path): Int = runCatching {
        DataInputStream(Files.newInputStream(file).buffered()).use { inp ->
            if (inp.readUnsignedShort() != 0xFFD8) return 1
            while (true) {
                val marker = inp.readUnsignedShort()
                if (marker and 0xFF00 != 0xFF00 || marker == 0xFFDA || marker == 0xFFD9) return 1
                val length = inp.readUnsignedShort() - 2
                if (marker == 0xFFE1) {
                    val data = ByteArray(length)
                    inp.readFully(data)
                    return parseApp1(data)
                }
                inp.skipNBytes(length.toLong())
            }
            @Suppress("UNREACHABLE_CODE") 1
        }
    }.getOrDefault(1)

    private fun parseApp1(d: ByteArray): Int {
        if (d.size < 14 || String(d, 0, 4, Charsets.US_ASCII) != "Exif") return 1
        val tiff = 6
        val little = d[tiff] == 'I'.code.toByte()
        fun u16(o: Int) = if (little) (d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)
        else ((d[o].toInt() and 0xFF) shl 8) or (d[o + 1].toInt() and 0xFF)
        fun u32(o: Int) = if (little) u16(o) or (u16(o + 2) shl 16) else (u16(o) shl 16) or u16(o + 2)
        val ifd = tiff + u32(tiff + 4)
        if (ifd + 2 > d.size) return 1
        val count = u16(ifd)
        for (i in 0 until count) {
            val e = ifd + 2 + i * 12
            if (e + 12 > d.size) break
            if (u16(e) == 0x0112) return u16(e + 8).takeIf { it in 1..8 } ?: 1
        }
        return 1
    }
}
