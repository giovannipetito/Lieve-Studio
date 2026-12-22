package com.petito.lievestudio

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.application.folder.LoadThumbnail
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.di.MainWindowScope
import com.petito.lievestudio.di.appModules
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.FolderStatus
import com.petito.lievestudio.presentation.window.WindowController
import com.petito.lievestudio.ui.components.LocalThumbnails
import com.petito.lievestudio.ui.components.ThumbnailCache
import com.petito.lievestudio.ui.theme.LieveTheme
import com.petito.lievestudio.ui.window.MainContent
import org.jetbrains.skia.EncodedImageFormat
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AppGraphTest {
    @AfterTest
    fun tearDown() = stopKoin()

    /** Il grafo Koin si risolve per intero: nessuna dipendenza mancante o ciclica. */
    @Test
    fun koinGraphResolves() {
        val koin = startKoin { modules(appModules(HostPlatform.current())) }.koin
        val scope = koin.createScope<MainWindowScope>("test-window")
        scope.get<WindowController>()
        scope.get<NumberingController>()
        scope.get<DatesController>()
        scope.get<CompressController>()
        koin.get<LoadThumbnail>()
        scope.close()
    }

    /**
     * Rendering fuori schermo delle schermate reali su una cartella di prova.
     * Attivo solo con -Plieve.screenshots=<cartella output> e -Plieve.fixture=<cartella media>.
     */
    @Test
    fun renderScreens() {
        val out = System.getProperty("lieve.screenshots")?.let(::File) ?: return
        val fixture = System.getProperty("lieve.fixture")?.let { Path.of(it) } ?: return
        out.mkdirs()
        val koin = startKoin { modules(appModules(HostPlatform.current())) }.koin
        val scope = koin.createScope<MainWindowScope>("shots")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        val compress = scope.get<CompressController>()
        val loader = koin.get<LoadThumbnail>()
        val thumbs = ThumbnailCache({ p, k -> loader(p, k, 240) })

        window.dropOnHeader(listOf(fixture))
        waitUntil { window.state.value.folder.status == FolderStatus.READY }
        assertEquals(FolderStatus.READY, window.state.value.folder.status)

        fun shot(name: String, dark: Boolean, tab: Tab, width: Int = 960, height: Int = 760, prepare: () -> Unit = {}) {
            window.selectTab(tab)
            prepare()
            Thread.sleep(2500)
            val scene = ImageComposeScene(width * 2, height * 2, Density(2f)) {
                LieveTheme(dark) {
                    CompositionLocalProvider(LocalThumbnails provides thumbs) {
                        MainContent(window, numbering, dates, compress, copyText = {}, leadingInset = 0.dp)
                    }
                }
            }
            var t = 0L
            repeat(30) { scene.render(t); t += 100_000_000; Thread.sleep(100) }
            val image = scene.render(t)
            File(out, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }

        val ranges = {
            val id = dates.state.value.rows.first().input.id
            dates.updateDate(id, "20/08/2026"); dates.updateTime(id, "09:00")
            dates.updateFrom(id, "1482"); dates.updateTo(id, "1487")
            dates.addRow()
            val id2 = dates.state.value.rows.last().input.id
            dates.updateDate(id2, "21/08/2026"); dates.updateTime(id2, "10:00")
            dates.updateFrom(id2, "1488"); dates.updateTo(id2, "1493")
        }
        for (dark in listOf(false, true)) {
            val t = if (dark) "dark" else "light"
            shot("01-numera-$t", dark, Tab.NUMBERING)
            shot("02-date-intervalli-$t", dark, Tab.DATES) { if (dates.state.value.allMode) dates.setAll(false); if (dates.state.value.rows.size < 2) ranges() }
            shot("03-date-all-$t", dark, Tab.DATES) { dates.setAll(true) }
            shot("04-comprimi-$t", dark, Tab.COMPRESS)
        }
        // Dimensione minima della finestra (760 × 560): niente tagli né sovrapposizioni.
        shot("05-min-numera", false, Tab.NUMBERING, 760, 560)
        shot("06-min-date", false, Tab.DATES, 760, 560) { dates.setAll(false) }
        shot("07-min-comprimi", false, Tab.COMPRESS, 760, 560)
        scope.close()
    }

    /**
     * Flusso completo su una copia sacrificabile: Numera → Date (ALL) → Comprimi, con strumenti reali.
     * Attivo solo con -Plieve.fixture=<cartella media> e strumenti di sviluppo configurati.
     */
    @Test
    fun endToEndOnCopy() {
        val source = System.getProperty("lieve.fixture")?.let { Path.of(it) } ?: return
        val work = java.nio.file.Files.createTempDirectory("lieve-e2e").resolve("Viaggio")
        java.nio.file.Files.createDirectories(work)
        java.nio.file.Files.list(source).use { s ->
            s.filter { java.nio.file.Files.isRegularFile(it) }.forEach { java.nio.file.Files.copy(it, work.resolve(it.fileName)) }
        }
        val koin = startKoin { modules(appModules(HostPlatform.current())) }.koin
        val scope = koin.createScope<MainWindowScope>("e2e")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        val compress = scope.get<CompressController>()
        try {
            window.dropOnHeader(listOf(work))
            waitUntil { window.state.value.folder.status == FolderStatus.READY && numbering.state.value.canRename }

            // 1. Numera: 10 media → 1..10, il file AAE resta intatto.
            numbering.requestRename(); numbering.confirmRename()
            waitUntil(30_000) { !numbering.state.value.running && numbering.state.value.canUndo }
            val names = java.nio.file.Files.list(work).use { s -> s.map { it.fileName.toString() }.toList() }.sorted()
            println("Dopo Numera: $names")
            for (n in 1..10) kotlin.test.assertTrue(names.any { it.substringBeforeLast('.') == "$n" }, "manca $n")
            kotlin.test.assertTrue("IMG_1482.AAE" in names)
            kotlin.test.assertTrue(names.none { it.startsWith(".lieve-") })

            // 2. Date: ALL dal 20/08/2026 09:00, un minuto per numero.
            window.selectTab(Tab.DATES)
            waitUntil { dates.state.value.hasFolder && !dates.state.value.metadataLoading }
            dates.setAll(true)
            val id = dates.state.value.rows.first().input.id
            dates.updateDate(id, "20/08/2026"); dates.updateTime(id, "09:00")
            waitUntil { dates.state.value.canApply }
            dates.requestApply(); dates.confirmApply()
            waitUntil(120_000) { dates.state.value.result != null }
            val result = dates.state.value.result!!
            println("Date: ${result.summary}\n${result.details.joinToString("\n")}")
            val jpg = work.toFile().listFiles()!!.first { it.name.startsWith("3.") }
            val proc = ProcessBuilder("/usr/local/bin/exiftool", "-s3", "-DateTimeOriginal", jpg.absolutePath).start()
            val dto = proc.inputStream.bufferedReader().readText().trim()
            println("DateTimeOriginal di ${jpg.name}: $dto")
            if (jpg.extension.lowercase() in setOf("jpg", "jpeg", "heic", "png")) assertEquals("2026:08:20 09:03:00", dto)
            kotlin.test.assertTrue(work.toFile().listFiles()!!.none { it.name.endsWith("_original") }, "nessun file _original")

            // 3. Comprimi: primo video, Medium, CRF 26.
            window.selectTab(Tab.COMPRESS)
            waitUntil(30_000) { compress.state.value.canStart }
            compress.start()
            waitUntil(300_000) {
                compress.state.value.phase in setOf(
                    com.petito.lievestudio.presentation.compression.CompressPhase.COMPLETED,
                    com.petito.lievestudio.presentation.compression.CompressPhase.FAILED,
                )
            }
            println("Compressione: ${compress.state.value.phase} · ${compress.state.value.resultText}")
            println(compress.state.value.log.lines().take(12).joinToString("\n"))
            assertEquals(com.petito.lievestudio.presentation.compression.CompressPhase.COMPLETED, compress.state.value.phase)
            val out = work.toFile().listFiles()!!.first { it.name.contains("_compressed") }
            val codec = ProcessBuilder("/usr/local/bin/ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                "stream=codec_name,codec_tag_string", "-of", "csv=p=0", out.absolutePath).start()
                .inputStream.bufferedReader().readText().trim()
            println("Output ${out.name}: $codec")
            assertEquals("hevc,hvc1", codec)
            kotlin.test.assertTrue(work.toFile().listFiles()!!.none { it.name.startsWith(".lieve-") })
        } finally {
            numbering.close(); dates.close(); compress.close(); window.close()
            scope.close()
            work.toFile().parentFile.deleteRecursively()
        }
    }

    private fun waitUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < end) Thread.sleep(100)
    }
}
