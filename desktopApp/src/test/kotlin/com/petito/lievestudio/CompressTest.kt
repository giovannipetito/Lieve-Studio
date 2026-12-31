package com.petito.lievestudio

import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.domain.text.Language
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.EncodedImageFormat
import androidx.compose.ui.unit.Density
import com.petito.lievestudio.ui.window.MainContent
import com.petito.lievestudio.ui.theme.LieveTheme
import com.petito.lievestudio.application.port.EncodeEvent
import com.petito.lievestudio.application.port.EncodeFailure
import com.petito.lievestudio.application.port.EncodeRequest
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.MetadataTag
import com.petito.lievestudio.application.port.MetadataWriteResult
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.application.port.PhotoCompression
import com.petito.lievestudio.application.port.PhotoCompressor
import com.petito.lievestudio.application.port.VideoEncoder
import com.petito.lievestudio.application.port.VideoProbe
import com.petito.lievestudio.application.port.VideoProbePort
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.di.MainWindowScope
import com.petito.lievestudio.di.appModules
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.common.RowResultUi
import com.petito.lievestudio.presentation.window.WindowController
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.Random
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Comprimere: selezione mista, errori, annullamento e, con gli strumenti reali, metadati e qualità dei pixel. */
class CompressTest {
    /** Strumenti finti: il nome del file decide l'esito. */
    private class FakeTools : PhotoCompressor, VideoEncoder, VideoProbePort, MetadataWriter {
        val presets = mutableListOf<String>()

        override suspend fun compress(source: Path, output: Path): PhotoCompression {
            val name = source.fileName.toString()
            if (name.startsWith("rotta")) return PhotoCompression(listOf("dettaglio"), raw("foto illeggibile"))
            Files.write(output, ByteArray(if (name.startsWith("piccola")) 950 else 400))
            if (name.startsWith("lenta")) awaitCancellation()
            return PhotoCompression(emptyList(), null)
        }

        override suspend fun writeDates(file: Path, value: LocalDateTime) = MetadataWriteResult(0, emptyList(), null, "")
        override suspend fun restoreDates(file: Path, tags: List<MetadataTag>) = MetadataWriteResult(0, emptyList(), null, "")

        override suspend fun copyAll(source: Path, target: Path, upright: Boolean) =
            MetadataWriteResult(0, emptyList(), if (source.fileName.toString().startsWith("senzadati")) raw("metadati non copiati") else null, "")

        override suspend fun probe(file: Path) = VideoProbeResult.Ok(VideoProbe(10.0, 1, 1, 0, ""))

        override fun encode(request: EncodeRequest): Flow<EncodeEvent> = flow {
            presets += request.presetValue
            if (request.input.fileName.toString().startsWith("rotto")) {
                emit(EncodeEvent.Finished(1, EncodeFailure.CORRUPT_INPUT, null))
            } else {
                Files.write(request.temporaryOutput, ByteArray(if (request.input.fileName.toString().startsWith("piccolo")) 1100 else 500))
                emit(EncodeEvent.Finished(0, null, null))
            }
        }
    }

    private class App(val folder: File, override: Module) {
        private val koin = startKoin { modules(appModules(HostPlatform.current()) + isolatedModule(InMemoryPreferences()) + override) }.koin
        private val scope = koin.createScope<MainWindowScope>("compress")
        val window = scope.get<WindowController>()
        val compress = scope.get<CompressController>()
        val state get() = compress.state.value
        val names get() = folder.list()!!.sorted()
        fun row(name: String) = state.rows.first { it.fileName == name }
        fun result(name: String) = row(name).result.kind
        fun toggle(vararg names: String) = names.forEach { compress.toggleFile(row(it).id) }
        fun picture(file: File, width: Int) {
            window.selectTab(Tab.COMPRESS)
            val scene = uiScene(width * 2, 760 * 2, Density(2f)) {
                LieveTheme(false) { MainContent(window, scope.get(), scope.get(), scope.get(), compress, leadingInset = 0.dp) }
            }
            scene.settle(20)
            file.writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        fun run() {
            compress.start()
            waitUntil(120_000) { !state.running && state.summary != null }
            assertFalse(state.running)
        }
        fun close() { compress.close(); window.close(); scope.close() }
    }

    private fun app(vararg names: String, override: Module = module {}, prepare: (File) -> Unit = {}, test: App.() -> Unit) {
        val folder = Files.createTempDirectory("lieve-compress-test").toFile()
        names.forEach { File(folder, it).writeBytes(ByteArray(1000)) }
        prepare(folder)
        RecordingShell.trash.clear()
        val app = App(folder, override)
        try {
            app.window.dropOnHeader(listOf(folder.toPath()))
            waitUntil { app.state.rows.isNotEmpty() }
            app.test()
        } finally {
            app.close(); stopKoin(); folder.deleteRecursively()
        }
    }

    private fun fake(tools: FakeTools) = module {
        single<PhotoCompressor> { tools }
        single<VideoEncoder> { tools }
        single<VideoProbePort> { tools }
        single<MetadataWriter> { tools }
    }

    @Test fun mixedSelectionContinuesAfterFailures() {
        val tools = FakeTools()
        app("a.jpg", "b.png", "c.heic", "clip.MOV", "piccola.jpg", "piccolo.mp4", "rotta.jpg", "rotto.mp4", "senzadati.mov", "x_compressed.jpg", override = fake(tools)) {
            // HEIC e copie già compresse non si possono selezionare.
            compress.setAll(true)
            assertTrue(state.allFiles)
            assertEquals(8, state.selectedCount)
            assertFalse(row("c.heic").checkable); assertFalse(row("c.heic").checked)
            assertFalse(row("x_compressed.jpg").checkable)
            assertEquals("Comprimi 8 file", state.compressLabel.it)
            compress.setPreset(CompressionPreset.SLOW)
            val before = names

            run()
            assertEquals(List(4) { "slow" }, tools.presets)
            // Stessi nomi di prima, nessuna copia: cambiano solo i file compressi con successo.
            assertEquals(before, names)
            val sizes = names.associateWith { File(folder, it).length() }
            assertEquals(mapOf("a.jpg" to 400L, "b.png" to 400L, "clip.MOV" to 500L), sizes.filterValues { it != 1000L })
            // Nel Cestino solo gli originali sostituiti, interi.
            assertEquals(mapOf("a.jpg" to 1000, "b.png" to 1000, "clip.MOV" to 1000), RecordingShell.trash.mapValues { it.value.size })
            assertEquals("1 kB", row("a.jpg").current.it) // la dimensione prima della compressione
            assertEquals("400 B  −60%", row("a.jpg").result.text.it)
            assertEquals(RowResultUi.Kind.DONE, result("clip.MOV"))
            assertEquals("Già ottimizzato", row("piccola.jpg").result.text.it)
            assertEquals("foto illeggibile", row("rotta.jpg").result.text.it)
            assertEquals("Già ottimizzato", row("piccolo.mp4").result.text.it)
            assertEquals("metadati non copiati", row("senzadati.mov").result.text.it)
            assertEquals(RowResultUi.Kind.FAILED, result("rotto.mp4"))
            assertEquals(MessageKind.ERROR, state.summary!!.kind)
            assertEquals("3 file compressi  ·  Risparmiati 1 kB  ·  Già ottimizzati: 2 file  ·  Non riusciti: 3 file", state.summary!!.text.it)
            // A lavoro finito il modulo torna ai valori iniziali.
            assertFalse(state.pending); assertEquals(CompressionPreset.MEDIUM, state.preset)

            // Un file appena compresso non si comprime di nuovo.
            assertFalse(row("a.jpg").checkable)
            compress.setAll(true)
            assertEquals(3, state.selectedCount) // solo quelli non riusciti
        }
    }

    /** Senza Cestino l'originale non viene mai eliminato: il file compresso gli resta accanto. */
    @Test fun withoutTrashTheOriginalStays() = app("a.jpg", override = fake(FakeTools())) {
        RecordingShell.trashAvailable = false
        try {
            compress.setAll(true); run()
        } finally {
            RecordingShell.trashAvailable = true
        }
        assertEquals(listOf("a.jpg" to 1000L, "a_compressed.jpg" to 400L), names.map { it to File(folder, it).length() })
        assertEquals(RowResultUi.Kind.FAILED, result("a.jpg"))
    }

    /** Dopo un annullamento si riparte solo dai file che possono ancora cambiare. */
    @Test fun optimizedFilesCannotBeSelectedAgain() = app("a.jpg", "lenta.jpg", "piccola.jpg", "rotta.jpg", "z.jpg", override = fake(FakeTools())) {
        toggle("piccola.jpg", "rotta.jpg", "a.jpg"); run()
        assertEquals("Già ottimizzato", row("piccola.jpg").result.text.it)
        assertEquals(listOf("lenta.jpg", "rotta.jpg", "z.jpg"), state.rows.filter { it.checkable }.map { it.fileName })
        compress.setAll(true)
        assertTrue(state.allFiles); assertEquals(3, state.selectedCount)
        compress.start()
        waitUntil { result("lenta.jpg") == RowResultUi.Kind.RUNNING }
        compress.cancel(); waitUntil { !state.running }
        javax.swing.SwingUtilities.invokeAndWait {}
        assertEquals("Già ottimizzato", row("piccola.jpg").result.text.it)
        assertFalse(row("piccola.jpg").checkable); assertTrue(row("z.jpg").checkable)
        // Un file cambiato nel frattempo è un file nuovo: si può scegliere di nuovo.
        File(folder, "piccola.jpg").writeBytes(ByteArray(2000))
        waitUntil { row("piccola.jpg").checkable }
        assertTrue(row("piccola.jpg").checkable)
    }

    @Test fun cancelKeepsCompressedFiles() = app("a.jpg", "lenta.jpg", "z.jpg", override = fake(FakeTools())) {
        compress.setAll(true)
        compress.start()
        waitUntil { result("a.jpg") == RowResultUi.Kind.DONE && names.any { it.startsWith(".lieve-") } }
        // Indicatore solo sul file in corso; quelli in attesa restano con il trattino.
        assertEquals(RowResultUi.Kind.RUNNING, result("lenta.jpg"))
        assertEquals(RowResultUi.Kind.NONE, result("z.jpg"))
        assertTrue(state.running)
        // Il risultato di ogni file si vede subito, senza aspettare la fine degli altri.
        assertEquals("400 B  −60%", row("a.jpg").result.text.it)
        assertEquals("1 kB", row("a.jpg").current.it)
        compress.toggleFile(row("z.jpg").id) // durante il lavoro la selezione è bloccata
        assertEquals(3, state.selectedCount)
        compress.cancel()
        waitUntil { !state.running }
        assertEquals(listOf("a.jpg" to 400L, "lenta.jpg" to 1000L, "z.jpg" to 1000L), names.map { it to File(folder, it).length() })
        assertEquals("Compressione annullata  ·  1 file compresso  ·  Risparmiati 600 B", state.summary!!.text.it)
        assertEquals(RowResultUi.Kind.NONE, result("lenta.jpg"))
        assertEquals(RowResultUi.Kind.NONE, result("z.jpg"))
    }

    @Test fun discardResetsChoicesAndUnlocksTabs() = app("a.jpg", "clip.mov", override = fake(FakeTools())) {
        // Ogni clic cambia solo la casella cliccata.
        toggle("a.jpg", "clip.mov", "a.jpg")
        assertFalse(row("a.jpg").checked); assertTrue(row("clip.mov").checked)
        toggle("clip.mov"); assertEquals(0, state.selectedCount)
        assertFalse(state.pending); assertFalse(state.canCompress)
        toggle("a.jpg")
        assertTrue(state.pending); assertFalse(state.allFiles)
        toggle("clip.mov")
        assertTrue(state.allFiles)
        compress.setPreset(CompressionPreset.SLOW)
        compress.discardChanges()
        assertFalse(state.pending); assertEquals(0, state.selectedCount); assertEquals(CompressionPreset.MEDIUM, state.preset)
    }

    /** Strumenti reali: nomi con accenti ed emoji, metadati conservati, PNG identico pixel per pixel. */
    @Test fun realFilesKeepMetadataAndPixels() {
        if (listOf(ExternalTool.CJPEGLI, ExternalTool.DJPEGLI, ExternalTool.OXIPNG, ExternalTool.EXIFTOOL, ExternalTool.FFMPEG, ExternalTool.FFPROBE).any { tools.locate(it) == null }) return
        app(prepare = { folder ->
            val jpg = File(folder, PHOTO)
            writePhoto(jpg, "jpg")
            writePhoto(File(folder, "disegno.png"), "png")
            File(folder, "finta.jpg").writeText("non è una foto")
            writePhoto(File(folder, "scambiata.jpg"), "png")
            writePhoto(File(folder, "scambiata.png"), "jpg")
            writePhoto(File(folder, "stampa.jpg"), "jpg", cmyk = true)
            writePhoto(File(folder, "rovinata.png"), "png")
            File(folder, "rovinata.png").let { it.writeBytes(it.readBytes().copyOf(5_000)) }
            writePhoto(File(folder, "rovinata.jpg"), "jpg")
            // Tagliata, o con un pezzo azzerato: djpegli da solo le accetterebbe, perdendo parte della foto.
            writePhoto(File(folder, "rovinata-tagliata.jpg"), "jpg")
            File(folder, "rovinata-tagliata.jpg").let { it.writeBytes(it.readBytes().copyOf(60_000)) }
            writePhoto(File(folder, "rovinata-azzerata.jpg"), "jpg")
            File(folder, "rovinata-azzerata.jpg").let { f -> f.writeBytes(f.readBytes().also { it.fill(0, 60_000, 64_000) }) }
            // Tabella di Huffman impossibile: senza, i dati non si possono leggere.
            File(folder, "rovinata.jpg").let { f ->
                val b = f.readBytes()
                val table = (0 until b.size - 1).first { b[it] == 0xFF.toByte() && b[it + 1] == 0xC4.toByte() }
                f.writeBytes(b.also { it.fill(0xFE.toByte(), table + 5, table + 21) })
            }
            val icc = File(folder, "srgb.icc").apply { writeBytes(ICC_Profile.getInstance(ColorSpace.CS_sRGB).data) }
            exiftool("-overwrite_original", "-DateTimeOriginal=2026:08:20 09:01:00", "-GPSLatitude=46.41", "-GPSLatitudeRef=N",
                "-GPSLongitude=11.84", "-GPSLongitudeRef=E", "-Orientation#=6", "-Make=Prova", "-icc_profile<=${icc.path}", jpg.path)
            icc.delete()
            // Come le foto passate da WhatsApp: una tabella vuota prima dei dati, che djpegli da solo rifiuta.
            val bytes = jpg.readBytes()
            val scan = (bytes.size - 2 downTo 0).first { bytes[it] == 0xFF.toByte() && bytes[it + 1] == 0xDA.toByte() }
            jpg.writeBytes(bytes.copyOfRange(0, scan) + byteArrayOf(0xFF.toByte(), 0xC4.toByte(), 0, 2) + bytes.copyOfRange(scan, bytes.size))
            jpg.setLastModified(CREATED)
            val mov = File(folder, "clip.mov")
            run(tools.command(ExternalTool.FFMPEG)!! + listOf("-v", "error", "-nostdin", "-f", "lavfi", "-i", "testsrc=s=640x360:r=30", "-t", "2",
                "-c:v", "mpeg4", "-q:v", "1", mov.path))
            exiftool("-overwrite_original", "-Keys:Make=Apple", "-Keys:Model=iPhone 15", "-Keys:GPSCoordinates=46.41, 11.84, 2000",
                "-Keys:CreationDate=2026:08:20 09:01:00+02:00", "-CreateDate=2026:08:20 07:01:00", mov.path)
        }) { checkRealPhotos() }
    }

    private fun App.checkRealPhotos() {
        val jpg = File(folder, PHOTO); val png = File(folder, "disegno.png"); val mov = File(folder, "clip.mov")
        val photoTags = arrayOf("-s", "-n", "-DateTimeOriginal", "-GPSLatitude", "-GPSLongitude", "-Orientation", "-Make", "-ProfileDescription",
            "-ImageSize", "-FileModifyDate")
        val videoTags = arrayOf("-s", "-Make", "-Model", "-CreationDate", "-CreateDate", "-GPSCoordinates", "-FileModifyDate")
        val sizes = listOf(jpg, png, mov).map { it.length() }
        val photoBefore = exiftool(*photoTags, jpg.path); val videoBefore = exiftool(*videoTags, mov.path)
        assertTrue("Orientation" in photoBefore && "ProfileDescription" in photoBefore && "GPSLatitude" in photoBefore, photoBefore)
        assertTrue("Model" in videoBefore && "GPSCoordinates" in videoBefore, videoBefore)
        val pixels = ImageIO.read(png)
        val failing = names.filter { it.startsWith("finta") || it.startsWith("scambiata") || it.startsWith("stampa") || it.startsWith("rovinata") }
            .associateWith { File(folder, it).readBytes().toList() }
        val before = names
        compress.setAll(true)
        run()

        val report = state.rows.joinToString { "${it.fileName}: ${it.result.text.it}" }
        assertEquals(before, names)
        listOf(jpg, png, mov).forEachIndexed { i, file -> assertTrue(file.length() < sizes[i] * 0.9, report) }
        assertEquals(photoBefore, exiftool(*photoTags, jpg.path))
        assertEquals(videoBefore, exiftool(*videoTags, mov.path))
        assertEquals("YCbCr4:4:4 (1 1)", exiftool("-s3", "-YCbCrSubSampling", jpg.path).trim())
        // Anche "Data di creazione" di Rinominare resta quella dell'originale.
        val created = Files.readAttributes(jpg.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java).creationTime().toMillis()
        assertTrue(created <= CREATED, "creazione: $created")

        val after = ImageIO.read(png)
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) assertEquals(pixels.getRGB(x, y), after.getRGB(x, y))
        assertEquals("non è una foto", File(folder, "finta.jpg").readText())
        System.getProperty("lieve.screenshots")?.let { out ->
            for ((name, width, language) in listOf(Triple("45-foto-non-riuscite", 960, Language.IT), Triple("46-en-min-failed-photos", 760, Language.EN))) {
                window.setLanguage(language)
                picture(File(File(out).apply { mkdirs() }, "$name.png"), width)
            }
            window.setLanguage(Language.IT)
        }
        // Ogni causa ha il suo messaggio e il file resta com'era.
        for ((name, message) in mapOf(
            "finta.jpg" to "Il file non è una foto riconosciuta.",
            "scambiata.jpg" to "Il file è in realtà un PNG: convertilo in Convertire.",
            "scambiata.png" to "Il file è in realtà un JPG: correggi l'estensione.",
            "stampa.jpg" to "JPG con colori per la stampa (CMYK), non supportato.",
            "rovinata.jpg" to "Foto rovinata o incompleta.",
            "rovinata.png" to "Foto rovinata o incompleta.",
            "rovinata-tagliata.jpg" to "Foto rovinata o incompleta.",
            "rovinata-azzerata.jpg" to "Foto rovinata o incompleta.",
        )) {
            assertEquals(RowResultUi.Kind.FAILED, result(name), name)
            assertEquals(message, row(name).result.text.it, name)
            assertEquals(failing[name], File(folder, name).readBytes().toList(), name)
        }
        assertTrue(names.none { it.startsWith(".lieve-") })
    }

    private val tools = ToolLocator(HostPlatform.current())

    private fun exiftool(vararg args: String): String = run(tools.command(ExternalTool.EXIFTOOL)!! + args)

    private fun run(command: List<String>): String {
        val p = ProcessBuilder(command).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }

    /** Sfumature con grana leggera, salvate alla qualità massima (JPEG) o senza ottimizzazione (PNG). */
    private fun writePhoto(file: File, format: String, cmyk: Boolean = false) {
        val random = Random(7)
        val image = BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 400) for (x in 0 until 600) {
            val grain = if (format == "jpg") random.nextInt(7) else 0
            image.setRGB(x, y, ((x / 3 + grain) shl 16) or ((y / 2 + grain) shl 8) or (((x + y) / 5) + grain))
        }
        val writer = ImageIO.getImageWritersByFormatName(format).next()
        file.outputStream().use { out ->
            ImageIO.createImageOutputStream(out).use { stream ->
                writer.output = stream
                val param = writer.defaultWriteParam.apply { compressionMode = ImageWriteParam.MODE_EXPLICIT; compressionQuality = 1f }
                val raster = java.awt.image.Raster.createInterleavedRaster(java.awt.image.DataBuffer.TYPE_BYTE, 600, 400, 4, null)
                writer.write(null, if (cmyk) IIOImage(raster, null, null) else IIOImage(image, null, null), param)
            }
        }
        writer.dispose()
    }

    private companion object {
        const val CREATED = 1_780_000_000_000
        const val PHOTO = "Città 🏔 1.jpg"
    }
}
