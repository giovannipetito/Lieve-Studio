package com.petito.lievestudio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.MediaConverter
import com.petito.lievestudio.di.MainWindowScope
import com.petito.lievestudio.di.appModules
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.RowResultUi
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.conversion.ConvertController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.WindowController
import com.petito.lievestudio.ui.theme.LieveTheme
import com.petito.lievestudio.ui.window.MainContent
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.skia.EncodedImageFormat
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Convertire: foto in JPG, video in MP4, solo i file selezionati. */
class ConvertTest {
    /** Il contenuto del file decide l'esito. */
    private object FakeConverter : MediaConverter {
        override suspend fun toJpeg(source: Path, output: Path): Localized? = convert(source, output, "jpg")
        override suspend fun toMp4(source: Path, output: Path, onProgress: (Double) -> Unit): Localized? {
            onProgress(0.5)
            return convert(source, output, "mp4")
        }

        private suspend fun convert(source: Path, output: Path, format: String): Localized? {
            val content = Files.readString(source)
            if (content == "rotto") return raw("illeggibile")
            Files.writeString(output, "$format di $content")
            if (content == "lento") awaitCancellation()
            return null
        }
    }

    private class App(val folder: File, override: Module) {
        private val koin = startKoin { modules(appModules(HostPlatform.current()) + isolatedModule(InMemoryPreferences()) + override) }.koin
        private val scope = koin.createScope<MainWindowScope>("convert")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val convert = scope.get<ConvertController>()
        val state get() = convert.state.value
        val contents get() = folder.listFiles()!!.filter { it.isFile }.associate { it.name to it.readText() }
        fun row(name: String) = state.rows.first { it.fileName == name }
        fun toggle(vararg names: String) = names.forEach { convert.toggleFile(row(it).id) }
        fun idle() {
            waitUntil(60_000) { !state.running && !numbering.state.value.running && window.state.value.activeOperation == null }
            assertFalse(state.running); Thread.sleep(1_000)
        }
        fun run() { convert.start(); idle() }
        /** Schermata alla dimensione minima, solo con -Plieve.screenshots. */
        fun snap(name: String) {
            val out = System.getProperty("lieve.screenshots")?.let(::File) ?: return
            out.mkdirs()
            window.selectTab(Tab.CONVERT); waitUntil { window.state.value.tab == Tab.CONVERT }
            val scene = uiScene(760 * 2, 560 * 2, Density(2f)) {
                LieveTheme(false) { MainContent(window, numbering, convert, scope.get(), scope.get(), leadingInset = 0.dp) }
            }
            scene.settle()
            File(out, "$name.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        fun close() { convert.close(); numbering.close(); window.close(); scope.close() }
    }

    private fun app(vararg files: Pair<String, String>, override: Module = module { single<MediaConverter> { FakeConverter } }, prepare: (File) -> Unit = {}, test: App.() -> Unit) {
        val folder = Files.createTempDirectory("lieve-convert-test").toFile()
        files.forEach { (name, content) -> File(folder, name).writeText(content) }
        prepare(folder)
        RecordingShell.trash.clear()
        val app = App(folder, override)
        try {
            app.window.dropOnHeader(listOf(folder.toPath()))
            waitUntil { app.state.rows.isNotEmpty() && app.numbering.state.value.rows.isNotEmpty() }
            app.test()
        } finally {
            app.close(); stopKoin(); folder.deleteRecursively()
        }
    }

    @Test fun convertsAllFormatsAndContinuesAfterFailures() =
        app("a.HEIC" to "a", "b.heif" to "b", "c.png" to "c", "d.jpeg" to "d", "e.MOV" to "e", "f.m4v" to "f", "g.mp4" to "g", "h.jpg" to "h", "i.mov" to "rotto") {
            convert.setAll(true)
            assertTrue(state.allFiles); assertEquals(6, state.selectedCount); assertTrue(convert.pending.value)
            assertEquals("Converti 6 file", state.convertLabel.it)
            listOf("d.jpeg", "g.mp4", "h.jpg").forEach { assertFalse(row(it).checkable, it); assertEquals("Già corretto", row(it).result.text.it) }
            assertEquals("HEIC" to "JPG", row("a.HEIC").let { it.current.it to it.result.text.it })
            assertEquals("MOV" to "MP4", row("e.MOV").let { it.current.it to it.result.text.it })
            run()
            assertEquals(
                mapOf("a.jpg" to "jpg di a", "b.jpg" to "jpg di b", "c.jpg" to "jpg di c", "d.jpeg" to "d", "e.mp4" to "mp4 di e", "f.mp4" to "mp4 di f",
                    "g.mp4" to "g", "h.jpg" to "h", "i.mov" to "rotto"),
                contents,
            )
            assertEquals(setOf("a.HEIC", "b.heif", "c.png", "e.MOV", "f.m4v"), RecordingShell.trash.keys.toSet())
            assertEquals("5 file convertiti  ·  Non riusciti: 1 file", state.summary!!.text.it)
            assertEquals(MessageKind.ERROR, state.summary!!.kind)
            assertEquals("HEIC" to "JPG", row("a.jpg").let { it.current.it to it.result.text.it })
            assertEquals(RowResultUi.Kind.DONE, row("a.jpg").result.kind)
            assertEquals("illeggibile", row("i.mov").result.text.it)
            assertFalse(convert.pending.value); assertEquals(null, state.progress)
        }

    @Test fun onlySelectedFilesAndNameAlreadyTaken() = app("a.heic" to "a", "a.jpg" to "x", "b.heic" to "b", "c.heic" to "c") {
        // Ogni clic cambia solo la casella cliccata.
        toggle("a.heic", "b.heic", "a.heic")
        assertFalse(row("a.heic").checked); assertTrue(row("b.heic").checked)
        toggle("b.heic"); assertEquals(0, state.selectedCount)
        toggle("a.heic", "b.heic")
        assertFalse(state.allFiles)
        run()
        assertEquals(mapOf("a.heic" to "a", "a.jpg" to "x", "b.jpg" to "jpg di b", "c.heic" to "c"), contents)
        assertEquals("a.jpg è già occupato da un altro file.", row("a.heic").result.text.it)
    }

    /** Finti JPG: formato vero in evidenza, stesso nome dopo la conversione. Le GIF non si convertono. */
    @Test fun fakeJpgsKeepTheirName() = app("a.JPG" to "RIFF0000WEBP a", "b.jpg" to "GIF89a", "c.jpg" to "RIFF0000WEBP c", "d.jpg" to "testo") {
        assertEquals(listOf("WebP" to "JPG", "GIF" to "Non convertibile", "WebP" to "JPG", "JPG" to "Già corretto"), state.rows.map { it.current.it to it.result.text.it })
        assertEquals(listOf(true, true, true, false), state.rows.map { it.currentWarning })
        assertEquals(listOf(true, false, true, false), state.rows.map { it.checkable })
        RecordingShell.trashAvailable = false
        try {
            toggle("a.JPG"); run()
        } finally {
            RecordingShell.trashAvailable = true
        }
        assertEquals("RIFF0000WEBP a", contents["a.JPG"]); assertEquals(RowResultUi.Kind.FAILED, row("a.JPG").result.kind)
        convert.setAll(true); assertEquals(2, state.selectedCount)
        run()
        assertEquals(mapOf("a.JPG" to "jpg di RIFF0000WEBP a", "b.jpg" to "GIF89a", "c.jpg" to "jpg di RIFF0000WEBP c", "d.jpg" to "testo"), contents)
        assertEquals(setOf("a.JPG", "c.jpg"), RecordingShell.trash.keys.toSet())
        assertEquals("WebP" to "JPG", row("a.JPG").let { it.current.it to it.result.text.it })
        assertFalse(row("a.JPG").currentWarning); assertFalse(row("a.JPG").checkable)
        // "Annulla modifiche" in Rinominare non trova nulla da ripristinare: i nomi non sono cambiati.
        assertFalse(numbering.state.value.canUndo)
        assertTrue(folder.list()!!.none { it.startsWith(".lieve-") })
    }

    @Test fun messageWhenEveryFormatIsCorrect() = app("a.jpg" to "a", "b.jpeg" to "b", "c.mp4" to "c") {
        assertTrue(state.rows.all { it.result.text.it == "Già corretto" })
        assertEquals("Tutti i formati sono già corretti.", state.status?.text?.it)
        assertEquals("All formats are already correct.", state.status?.text?.en)
        assertEquals(MessageKind.SUCCESS, state.status?.kind)
        snap("49-min-convertire-gia-corretti")
        // Un finto JPG, anche se non convertibile, non è corretto.
        File(folder, "d.jpg").writeText("GIF89a"); waitUntil { state.rows.size == 4 }
        assertEquals(null, state.status)
        File(folder, "d.jpg").delete(); waitUntil { state.rows.size == 3 }
        assertEquals("Tutti i formati sono già corretti.", state.status?.text?.it)
        // Dopo una conversione resta il suo esito.
        File(folder, "e.heic").writeText("e"); waitUntil { state.rows.size == 4 }
        assertEquals(null, state.status)
        convert.setAll(true); run()
        assertEquals("1 file convertito", state.status?.text?.it)
    }

    @Test fun realFakeJpgsBecomeJpg() {
        if (!realTools()) return
        app(override = module {}, prepare = { folder ->
            val image = BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply { color = Color.RED; fillRect(0, 0, 300, 200); dispose() }
            val png = File(folder, "png.jpg"); ImageIO.write(image, "png", png)
            ImageIO.write(image, "gif", File(folder, "gif.jpg"))
            ImageIO.write(image, "jpg", File(folder, "vero.jpg"))
            run(tools.command(ExternalTool.FFMPEG)!! + listOf("-v", "error", "-nostdin", "-i", png.path, "-c:v", "libwebp", "-f", "webp", File(folder, "webp.JPG").path))
            run(listOf("/usr/bin/sips", "-s", "format", "heic", png.path, "--out", File(folder, "x.heic").path))
            run(tools.command(ExternalTool.EXIFTOOL)!! + listOf("-overwrite_original", "-DateTimeOriginal=2026:08:20 09:01:00", File(folder, "x.heic").path))
            File(folder, "x.heic").renameTo(File(folder, "heic.jpeg"))
        }) {
            val before = folder.listFiles()!!.associate { it.name to it.readBytes().toList() }
            snap("47-min-convertire-finti-jpg")
            convert.setAll(true); assertEquals(3, state.selectedCount); run()
            val report = state.rows.joinToString { "${it.fileName}: ${it.result.text.it}" }
            assertEquals(before.keys, folder.list()!!.toSet(), report)
            for (name in listOf("png.jpg", "webp.JPG", "heic.jpeg")) {
                val file = File(folder, name)
                assertEquals(listOf(0xFF, 0xD8, 0xFF), file.readBytes().take(3).map { it.toInt() and 0xFF }, report)
                val image = ImageIO.read(file)
                assertEquals(300 to 200, image.width to image.height)
                Color(image.getRGB(150, 100)).let { assertTrue(it.red > 240 && it.green < 15 && it.blue < 15, "$name $it") }
                assertEquals(before[name], RecordingShell.trash[name]!!.toList())
            }
            assertEquals("2026:08:20 09:01:00", run(tools.command(ExternalTool.EXIFTOOL)!! + listOf("-s3", "-DateTimeOriginal", File(folder, "heic.jpeg").path)).trim())
            for (name in listOf("gif.jpg", "vero.jpg")) assertEquals(before[name], File(folder, name).readBytes().toList())
            snap("48-min-convertire-finti-jpg-finito")
        }
    }

    @Test fun cancelKeepsConvertedFiles() = app("1.heic" to "a", "2.mov" to "lento", "3.heic" to "c") {
        convert.setAll(true)
        snap("29-min-convertire")
        convert.start()
        waitUntil { File(folder, "1.jpg").exists() && state.progress?.text?.it == "Conversione 2 di 3  ·  2.mov  ·  50%" }
        assertEquals(0.5f, state.progress!!.fraction)
        // Indicatore solo sul file in corso; quelli in attesa mostrano ancora il formato di arrivo.
        assertEquals(RowResultUi.Kind.RUNNING, row("2.mov").result.kind)
        assertEquals("JPG", row("3.heic").result.text.it)
        snap("30-min-convertire-in-corso")
        toggle("3.heic"); assertEquals(3, state.selectedCount)
        assertTrue(state.running)
        assertEquals(RowResultUi.Kind.DONE, state.rows.first { it.fileName == "1.heic" }.result.kind)
        convert.cancel(); idle()
        assertEquals(mapOf("1.jpg" to "jpg di a", "2.mov" to "lento", "3.heic" to "c"), contents)
        assertEquals("Conversione annullata  ·  1 file convertito", state.summary!!.text.it)
        assertEquals("MP4", row("2.mov").result.text.it)
        assertTrue(folder.list()!!.none { it.startsWith(".lieve-") })
        snap("31-min-convertire-annullata")
    }

    @Test fun withoutTrashTheOriginalStays() = app("1.heic" to "a") {
        RecordingShell.trashAvailable = false
        try {
            convert.setAll(true); run()
        } finally {
            RecordingShell.trashAvailable = true
        }
        assertEquals(mapOf("1.heic" to "a"), contents)
        assertEquals(RowResultUi.Kind.FAILED, row("1.heic").result.kind)
    }

    /** Rinominare → Convertire → "Annulla modifiche" in Rinominare: tornano i nomi, con la nuova estensione e senza doppioni. */
    @Test fun undoRenameAfterConversion() = app("a.heic" to "a", "b.mov" to "b", "c.jpg" to "c", "3.png" to "p") {
        fun rename() { numbering.rename(); idle() }
        rename()
        assertEquals(mapOf("1.png" to "p", "2.heic" to "a", "3.mov" to "b", "4.jpg" to "c"), contents)
        assertEquals("Rinominati 4 file.", numbering.state.value.status.it); assertEquals(null, numbering.state.value.progress)
        convert.setAll(true); run()
        numbering.undo(); idle()
        assertEquals(mapOf("3.jpg" to "jpg di p", "a.jpg" to "jpg di a", "b.mp4" to "mp4 di b", "c.jpg" to "c"), contents)
    }

    @Test fun undoRenameNeverCollides() = app("1.jpg" to "u", "2.jpg" to "d", "3.heic" to "h", "3.jpg" to "j") {
        numbering.rename(); idle()
        convert.setAll(true); run()
        assertEquals(setOf("1.jpg", "2.jpg", "3.jpg", "4.jpg"), contents.keys)
        numbering.undo(); idle()
        assertEquals(mapOf("1.jpg" to "u", "2.jpg" to "d", "3.jpg" to "j", "3_2.jpg" to "jpg di h"), contents)
    }

    // ------------------------------------------------------------ Strumenti reali

    private val tools = ToolLocator(HostPlatform.current())

    private fun realTools() = File("/usr/bin/sips").exists() &&
        listOf(ExternalTool.FFMPEG, ExternalTool.FFPROBE, ExternalTool.CJPEGLI, ExternalTool.EXIFTOOL).all { tools.locate(it) != null }

    private fun run(command: List<String>) = ProcessBuilder(command).redirectErrorStream(true).start()
        .let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }

    /** Un FFmpeg che estrae solo un riquadro, senza errori: la foto parziale non sostituisce mai l'originale. */
    @Test fun partialPhotoIsRejected() {
        if (!realTools()) return
        val resources = Files.createTempDirectory("lieve-old-tools")
        val dir = Files.createDirectories(resources.resolve("tools"))
        val tile = resources.resolve("tile.png").toFile().also { ImageIO.write(BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB), "png", it) }
        Files.writeString(dir.resolve("ffmpeg"), "#!/bin/sh\ncp '$tile' decoded.png\n")
        Files.createSymbolicLink(dir.resolve("cjpegli"), tools.locate(ExternalTool.CJPEGLI)!!)
        Files.createSymbolicLink(dir.resolve("exiftool"), tools.locate(ExternalTool.EXIFTOOL)!!.parent)
        try {
            app(override = module { single { ToolLocator(HostPlatform.current(), resourcesDir = resources) } }, prepare = { folder ->
                val png = resources.resolve("x.png").toFile()
                ImageIO.write(BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB), "png", png)
                run(listOf("/usr/bin/sips", "-s", "format", "heic", png.path, "--out", File(folder, "1.heic").path))
            }) {
                convert.setAll(true); run()
                assertEquals(listOf("1.heic"), folder.list()!!.toList())
                assertTrue(RecordingShell.trash.isEmpty())
                assertTrue("Il file è incompleto" in row("1.heic").result.text.it)
            }
        } finally {
            // Prima i collegamenti: così la pulizia non arriva mai agli strumenti veri.
            Files.delete(dir.resolve("cjpegli")); Files.delete(dir.resolve("exiftool"))
            resources.toFile().deleteRecursively()
        }
    }

    /** Strumenti reali su un HEIC ruotato come quelli dei telefoni (creato con `sips`: solo su Mac). */
    @Test fun realHeicIsUprightAndKeepsMetadata() {
        if (!realTools()) return
        fun exif(vararg args: String) = run(tools.command(ExternalTool.EXIFTOOL)!! + args)
        val tags = arrayOf("-s", "-n", "-DateTimeOriginal", "-GPSLatitude", "-GPSLongitude", "-Make", "-ProfileDescription", "-FileModifyDate")
        app(override = module {}, prepare = { folder ->
            // Angolo rosso in alto a sinistra nei pixel: con "ruota di 90° in senso orario" va in alto a destra.
            val image = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply { color = Color.GRAY; fillRect(0, 0, 1600, 1200); color = Color.RED; fillRect(0, 0, 500, 400); dispose() }
            val jpg = File(folder, "x.jpg"); ImageIO.write(image, "jpg", jpg)
            exif("-overwrite_original", "-Orientation#=6", "-DateTimeOriginal=2026:08:20 09:01:00", "-GPSLatitude=46.41", "-GPSLatitudeRef=N",
                "-GPSLongitude=11.84", "-GPSLongitudeRef=E", "-Make=Prova", jpg.path)
            run(listOf("/usr/bin/sips", "-s", "format", "heic", jpg.path, "--out", File(folder, "Città 🏔.heic").path))
            jpg.delete()
            File(folder, "Città 🏔.heic").setLastModified(1_780_000_000_000)
        }) {
            val before = exif(*tags, File(folder, "Città 🏔.heic").path)
            assertTrue("GPSLatitude" in before && "DateTimeOriginal" in before, before)
            convert.setAll(true); run()
            assertEquals(listOf("Città 🏔.jpg"), folder.list()!!.toList(), state.rows.joinToString { it.result.text.it })
            val jpg = File(folder, "Città 🏔.jpg")
            assertEquals(before, exif(*tags, jpg.path))
            assertEquals("1", exif("-s3", "-n", "-Orientation", jpg.path).trim())
            val image = ImageIO.read(jpg)
            assertEquals(1200 to 1600, image.width to image.height)
            fun red(x: Int, y: Int) = Color(image.getRGB(x, y)).let { it.red > 180 && it.green < 90 }
            assertTrue(red(1100, 100)); assertFalse(red(100, 100)); assertFalse(red(1100, 1500))
        }
    }

    @Test fun realPngBecomesWhiteWhereTransparent() {
        if (!realTools()) return
        app(override = module {}, prepare = { folder ->
            val image = BufferedImage(300, 200, BufferedImage.TYPE_INT_ARGB)
            for (y in 0 until 200) for (x in 0 until 300) image.setRGB(x, y, if (x < 150) 0x00FF0000 else 0xFF0000FF.toInt())
            ImageIO.write(image, "png", File(folder, "1.png"))
        }) {
            convert.setAll(true); run()
            val image = ImageIO.read(File(folder, "1.jpg"))
            val left = Color(image.getRGB(50, 100)); val right = Color(image.getRGB(250, 100))
            assertTrue(left.red > 250 && left.green > 250 && left.blue > 250, "$left")
            assertTrue(right.blue > 240 && right.red < 15, "$right")
        }
    }

    /** HEVC con audio PCM: immagini identiche, audio AAC, metadati e rotazione conservati. ProRes: ricodificato in HEVC. */
    @Test fun realVideosBecomeMp4() {
        if (!realTools()) return
        val ffmpeg = tools.command(ExternalTool.FFMPEG)!! + listOf("-v", "error", "-nostdin", "-y")
        val source = listOf("-f", "lavfi", "-i", "testsrc=s=320x240:r=25", "-f", "lavfi", "-i", "sine", "-t", "2")
        val tags = arrayOf("-s", "-Make", "-Model", "-CreationDate", "-QuickTime:CreateDate", "-GPSCoordinates", "-Rotation", "-FileModifyDate")
        fun exif(vararg args: String) = run(tools.command(ExternalTool.EXIFTOOL)!! + args)
        fun streams(f: File) = run(tools.command(ExternalTool.FFPROBE)!! + listOf("-v", "error", "-show_entries", "stream=codec_name,codec_tag_string", "-of", "csv=p=0", f.path)).trim().lines()
        fun frames(f: File) = run(ffmpeg + listOf("-i", f.path, "-map", "0:v", "-f", "md5", "-"))
        app(override = module {}, prepare = { folder ->
            val plain = File(folder, "plain.mov")
            run(ffmpeg + source + listOf("-c:v", "libx265", "-x265-params", "log-level=error", "-tag:v", "hvc1", "-c:a", "pcm_s16le", plain.path))
            val clip = File(folder, "Città 🏔.mov")
            run(ffmpeg + listOf("-display_rotation", "90", "-i", plain.path, "-c", "copy", clip.path)); plain.delete()
            exif("-overwrite_original", "-Keys:Make=Apple", "-Keys:Model=iPhone 15", "-Keys:GPSCoordinates=46.41, 11.84, 2000",
                "-Keys:CreationDate=2026:08:20 09:01:00+02:00", "-QuickTime:CreateDate=2026:08:20 07:01:00", clip.path)
            clip.setLastModified(1_780_000_000_000)
            run(ffmpeg + source + listOf("-c:v", "prores_ks", "-c:a", "pcm_s16le", File(folder, "prores.mov").path))
        }) {
            val clip = File(folder, "Città 🏔.mov")
            val before = exif(*tags, clip.path); val pixels = frames(clip)
            assertTrue("GPSCoordinates" in before && "CreateDate" in before, before)
            convert.setAll(true); run()
            assertEquals(setOf("Città 🏔.mp4", "prores.mp4"), folder.list()!!.toSet(), state.rows.joinToString { it.result.text.it })
            val mp4 = File(folder, "Città 🏔.mp4")
            assertEquals(before, exif(*tags, mp4.path))
            assertEquals(pixels, frames(mp4))
            assertEquals(listOf("hevc,hvc1", "aac,mp4a"), streams(mp4))
            assertEquals(listOf("hevc,hvc1", "aac,mp4a"), streams(File(folder, "prores.mp4")))
        }
    }
}
