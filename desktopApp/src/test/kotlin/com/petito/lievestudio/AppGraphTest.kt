package com.petito.lievestudio

import com.petito.lievestudio.strings.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.DesktopShell
import com.petito.lievestudio.application.port.PreferencesStore
import com.petito.lievestudio.application.port.RenameJournal
import com.petito.lievestudio.infrastructure.journal.FileRenameJournal
import com.petito.lievestudio.application.port.ThemePreference
import com.petito.lievestudio.domain.text.Language
import org.koin.dsl.module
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
import com.petito.lievestudio.presentation.numbering.StatusKind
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
import kotlin.test.assertTrue

/** Preferenze in memoria: i test non leggono né modificano quelle dell'utente. */
internal class InMemoryPreferences : PreferencesStore {
    var savedTheme: ThemePreference? = ThemePreference.LIGHT
    var savedLanguage: Language? = null
    override fun readTheme() = savedTheme
    override fun writeTheme(theme: ThemePreference) = runCatching { savedTheme = theme }
    override fun readLanguage() = savedLanguage
    override fun writeLanguage(language: Language) = runCatching { savedLanguage = language }
}

/** Registra cartelle aperte e file cestinati: i test non aprono il Finder e non toccano il Cestino vero. */
internal object RecordingShell : DesktopShell {
    val opened = java.util.concurrent.CopyOnWriteArrayList<Path>()
    override fun openFolder(folder: Path) = java.nio.file.Files.isDirectory(folder).also { if (it) opened.add(folder) }

    /** Nome e contenuto dei file "cestinati". */
    val trash = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    @Volatile var trashAvailable = true
    override suspend fun moveToTrash(file: Path): Boolean {
        if (!trashAvailable) return false
        trash[file.fileName.toString()] = java.nio.file.Files.readAllBytes(file)
        java.nio.file.Files.delete(file)
        return true
    }
}

/** Preferenze e registro di recupero separati da quelli dell'app installata sullo stesso computer. */
internal fun isolatedModule(preferences: PreferencesStore) = module {
    single<PreferencesStore> { preferences }
    single<DesktopShell> { RecordingShell }
    single<RenameJournal> { FileRenameJournal(java.nio.file.Files.createTempDirectory("lieve-journal").also { it.toFile().deleteOnExit() }, get<AppDispatchers>().io) }
}

class AppGraphTest {
    private val preferences = InMemoryPreferences()

    private fun startTestKoin() = startKoin {
        modules(appModules(HostPlatform.current()) + isolatedModule(preferences))
    }.koin

    @AfterTest
    fun tearDown() = stopKoin()

    /** Il grafo Koin si risolve per intero: nessuna dipendenza mancante o ciclica. */
    @Test
    fun koinGraphResolves() {
        val koin = startTestKoin()
        val scope = koin.createScope<MainWindowScope>("test-window")
        scope.get<WindowController>()
        scope.get<NumberingController>()
        scope.get<DatesController>()
        scope.get<CompressController>()
        koin.get<LoadThumbnail>()
        scope.close()
    }

    /** Clic reali su ingranaggio → Lingua → English: l'interfaccia cambia lingua e la scelta è salvata. */
    @Test
    fun languageChangesFromSettingsMenu() {
        val scope = startTestKoin().createScope<MainWindowScope>("language")
        val window = scope.get<WindowController>()
        assertEquals(Language.IT, window.state.value.language, "italiano predefinito")
        val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
            LieveTheme(false) {
                MainContent(window, scope.get(), scope.get(), scope.get(), scope.get(), leadingInset = 0.dp)
            }
        }
        scene.settle()
        scene.openSettings()
        scene.click(LANGUAGE_FIELD)
        scene.click(LANGUAGE_FIELD + Offset(0f, 28f + 8f + 30f + 15f)) // seconda voce del menu
        waitUntil(3_000) { window.state.value.language == Language.EN }
        assertEquals(Language.EN, window.state.value.language)
        assertEquals(Language.EN, preferences.savedLanguage)
        assertEquals("Drop a folder here", window.state.value.folder.summary[window.state.value.language])
        scene.close()
        scope.close()
    }

    /** Trascinando da un punto qualsiasi della riga l'ordine cambia subito; il rilascio non lo modifica. */
    @Test
    fun rowsReorderWhileDragging() {
        val folder = java.nio.file.Files.createTempDirectory("lieve-drag")
        val names = (1..40).map { "IMG_%02d.jpg".format(it) }
        names.forEach { java.nio.file.Files.createFile(folder.resolve(it)) }
        val scope = startTestKoin().createScope<MainWindowScope>("drag")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
            LieveTheme(false) {
                MainContent(window, numbering, scope.get(), scope.get(), scope.get(), leadingInset = 0.dp)
            }
        }
        fun order() = numbering.state.value.rows.map { it.currentName }
        fun snap(name: String) = System.getProperty("lieve.screenshots")?.let(::File)?.let { out ->
            out.mkdirs()
            File(out, "$name.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        fun mouse(type: PointerEventType, y: Float) =
            scene.pointer(type, Offset(300f, y) * 2f, button = if (type == PointerEventType.Move) null else PointerButton.Primary)
        try {
            window.dropOnHeader(listOf(folder))
            waitUntil { numbering.state.value.rows.size == names.size }
            scene.settle()
            val first = 177f + TABS + BAR_GAP * 2 + ADD_ROW // centro della prima riga, senza avvisi sopra la tabella
            val row = 45f

            mouse(PointerEventType.Move, first)
            scene.settle(3)
            snap("16-riga-al-passaggio")

            // Un clic senza movimento non sposta nulla.
            mouse(PointerEventType.Press, first); mouse(PointerEventType.Release, first)
            assertEquals(names, order())

            // Verso il basso: uno scambio per ogni riga coperta, mentre il pulsante è ancora premuto.
            mouse(PointerEventType.Press, first)
            mouse(PointerEventType.Move, first + row * 0.4f); scene.settle(2)
            assertEquals(names, order(), "meno di mezza riga: nessuno scambio")
            for (step in 1..3) {
                mouse(PointerEventType.Move, first + row * (step - 0.3f)); scene.settle(2)
                assertEquals(step, order().indexOf(names[0]), "scambio $step durante il trascinamento")
            }
            snap("17-trascinamento")
            val beforeDrop = order()
            mouse(PointerEventType.Release, first + row * 2.7f); scene.settle(10)
            assertEquals(beforeDrop, order(), "il rilascio non cambia l'ordine")
            snap("18-dopo-il-rilascio")

            // Verso l'alto fino alla prima posizione: la lista non deve scorrere da sola.
            mouse(PointerEventType.Move, first + row * 3)
            mouse(PointerEventType.Press, first + row * 3)
            for (i in 1..12) { mouse(PointerEventType.Move, first + row * (3 - i * 0.25f)); scene.settle(1) }
            assertEquals(names, order())
            mouse(PointerEventType.Release, first); scene.settle(10)
            assertEquals(names, order())

            // Oltre il bordo inferiore la lista scorre e la riga arriva in fondo.
            mouse(PointerEventType.Move, first)
            mouse(PointerEventType.Press, first)
            mouse(PointerEventType.Move, HEIGHT - 10f)
            val end = System.currentTimeMillis() + 15_000
            while (order().last() != names[0] && System.currentTimeMillis() < end) scene.settle(1)
            snap("19-scorrimento-in-fondo")
            assertEquals(names.drop(1) + names[0], order())
            mouse(PointerEventType.Release, HEIGHT - 10f); scene.settle(10)
            assertEquals(names.drop(1) + names[0], order())
        } finally {
            scene.close()
            numbering.close(); window.close()
            scope.close()
            folder.toFile().deleteRecursively()
        }
    }

    /** Senza cartella "Annulla modifiche" è disattivo e muto; sotto i controlli ogni tab resta vuoto. */
    @Test
    fun noFolderState() {
        val scope = startTestKoin().createScope<MainWindowScope>("empty")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        try {
            for ((width, height) in listOf(WIDTH to HEIGHT, 760 to 560)) {
                val scene = uiScene(width * 2, height * 2, Density(2f)) {
                    LieveTheme(false) { MainContent(window, numbering, scope.get(), dates, scope.get(), leadingInset = 0.dp) }
                }
                // Dal bordo superiore delle tabelle alla barra dei pulsanti.
                val area = (124 + TABS + BAR_GAP * 2 + ADD_ROW).toInt() * 2 until (height - 50) * 2
                fun content(tab: Tab): List<Int> {
                    window.selectTab(tab); scene.settle(12)
                    val image = scene.frame()
                    System.getProperty("lieve.screenshots")?.let(::File)?.let { out ->
                        out.mkdirs()
                        File(out, "23-vuoto-$width-$tab.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                    }
                    val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
                    return area.flatMap { y -> (0 until width * 2).map { x -> bitmap.getColor(x, y) } }
                }
                for (tab in Tab.entries) assertEquals(1, content(tab).distinct().size, "$tab vuoto a $width × $height")
                scene.close()
            }
            assertEquals(false, numbering.state.value.canUndo)
            numbering.undo()
            assertEquals(null, window.state.value.message)
        } finally {
            numbering.close(); dates.close(); window.close()
            scope.close()
        }
    }

    /** La nuova cartella si apre subito, senza conferme, e riparte da ordine, intervalli e annullamento puliti. */
    @Test
    fun folderChangesWithoutConfirmation() {
        val first = java.nio.file.Files.createTempDirectory("lieve-prima")
        val second = java.nio.file.Files.createTempDirectory("lieve-seconda")
        for (folder in listOf(first, second)) (1..3).forEach { File(folder.toFile(), "IMG_0$it.jpg").writeText("$it") }
        val scope = startTestKoin().createScope<MainWindowScope>("change")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        fun names() = numbering.state.value.rows.map { it.currentName }
        try {
            window.dropOnHeader(listOf(first))
            waitUntil { names().size == 3 }
            numbering.rename()
            waitUntil { names() == listOf("1.jpg", "2.jpg", "3.jpg") && numbering.state.value.canUndo }
            numbering.move(numbering.state.value.rows[0].id, 2)
            dates.setAll(true)

            window.dropOnHeader(listOf(second))
            waitUntil { names().firstOrNull() == "IMG_01.jpg" && !dates.state.value.allMode }
            assertEquals(second.fileName.toString(), window.state.value.folder.name)
            assertEquals(listOf("IMG_01.jpg", "IMG_02.jpg", "IMG_03.jpg"), names())
            assertEquals(false, numbering.state.value.manualEdits)
            assertEquals(false, dates.state.value.allMode)
            numbering.undo()
            assertEquals(false, numbering.state.value.running, "nessuna rinomina da annullare nella nuova cartella")
            assertTrue(File(first.toFile(), "1.jpg").exists())
        } finally {
            numbering.close(); dates.close(); window.close()
            scope.close()
            first.toFile().deleteRecursively(); second.toFile().deleteRecursively()
        }
    }

    /** Cartella con soli file non compatibili: Datare lo distingue da un intervallo senza corrispondenze. */
    @Test
    fun folderWithoutMedia() {
        val documents = java.nio.file.Files.createTempDirectory("lieve-documenti")
        val photos = java.nio.file.Files.createTempDirectory("lieve-foto")
        File(documents.toFile(), "note.txt").writeText("x"); File(photos.toFile(), "1.jpg").writeText("x")
        val scope = startTestKoin().createScope<MainWindowScope>("nomedia")
        val window = scope.get<WindowController>()
        val dates = scope.get<DatesController>()
        try {
            window.dropOnHeader(listOf(documents))
            waitUntil { dates.state.value.hasFolder }
            assertEquals(true, dates.state.value.noMedia)
            window.selectTab(Tab.DATES)
            val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
                LieveTheme(false) { MainContent(window, scope.get(), scope.get(), dates, scope.get(), leadingInset = 0.dp) }
            }
            scene.settle()
            System.getProperty("lieve.screenshots")?.let(::File)?.let { out ->
                out.mkdirs()
                File(out, "24-senza-foto.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
            scene.close()

            window.dropOnHeader(listOf(photos))
            waitUntil { dates.state.value.hasFolder && !dates.state.value.noMedia }
            assertEquals(true, dates.state.value.hasFolder)
            assertEquals(false, dates.state.value.noMedia)
        } finally {
            dates.close(); window.close()
            scope.close()
            documents.toFile().deleteRecursively(); photos.toFile().deleteRecursively()
        }
    }

    /** L'icona dell'orologio apre il popup dell'ora: OK scrive l'ora scelta nel campo, Annulla non cambia nulla. */
    @Test
    fun clockIconOpensTimePicker() {
        val folder = java.nio.file.Files.createTempDirectory("lieve-time")
        java.nio.file.Files.createFile(folder.resolve("1.jpg"))
        val scope = startTestKoin().createScope<MainWindowScope>("time")
        val window = scope.get<WindowController>()
        val dates = scope.get<DatesController>()
        fun scene(width: Int, height: Int) = uiScene(width * 2, height * 2, Density(2f)) {
            LieveTheme(false) { MainContent(window, scope.get(), scope.get(), dates, scope.get(), leadingInset = 0.dp) }
        }
        fun ImageComposeScene.snap(name: String) = System.getProperty("lieve.screenshots")?.let(::File)?.let { out ->
            out.mkdirs()
            File(out, "$name.png").writeBytes(frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        try {
            window.dropOnHeader(listOf(folder))
            waitUntil { window.state.value.folder.status == FolderStatus.READY && dates.state.value.hasFolder }
            window.selectTab(Tab.DATES)
            val id = dates.state.value.rows.first().input.id
            fun time() = dates.state.value.rows.first().input.timeText
            dates.updateTime(id, "09:15")
            scene(WIDTH, HEIGHT).apply {
                settle(); snap("20-date-senza-testi")
                click(CLOCK_ICON); snap("21-seleziona-ora")
                click(Offset(666f, 334f)) // le 14 sul quadrante
                click(Offset(705f, 542f)) // OK
                assertEquals("14:15", time())
                click(CLOCK_ICON)
                click(Offset(546f, 403f)) // le 20
                click(Offset(632f, 542f)) // Annulla
                assertEquals("14:15", time())
                close()
            }
            scene(760, 560).apply {
                settle(); click(CLOCK_ICON); snap("22-min-seleziona-ora")
                close()
            }
            for ((width, height) in listOf(WIDTH to HEIGHT, 760 to 560)) scene(width, height).apply {
                settle(); click(CALENDAR_ICON); snap("22-seleziona-data-$width")
                close()
            }
            dates.updateDate(id, ""); dates.updateTime(id, "")
            scene(760, 560).apply {
                settle(); snap("23-min-campi-vuoti")
                dates.updateDate(id, "2026/13/01"); dates.updateTime(id, "25:00"); dates.updateFrom(id, "5"); dates.updateTo(id, "2")
                val row = dates.state.value.rows.first()
                kotlin.test.assertTrue(row.dateError && row.timeError && row.fromError && row.toError)
                settle(); snap("24-min-errori")
                close()
            }
        } finally {
            dates.close(); window.close()
            scope.close()
            folder.toFile().deleteRecursively()
        }
    }

    /** "Annulla modifiche" riporta ordine e nomi a quelli iniziali, anche dopo più rinomine e file modificati. */
    @Test
    fun undoRestoresOriginalNamesAndOrder() {
        val folder = java.nio.file.Files.createTempDirectory("lieve-undo")
        val names = (1..5).map { "IMG_0$it.jpg" }
        names.forEach { File(folder.toFile(), it).writeText(it) }
        val scope = startTestKoin().createScope<MainWindowScope>("undo")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
            LieveTheme(false) {
                MainContent(window, numbering, scope.get(), scope.get(), scope.get(), leadingInset = 0.dp)
            }
        }
        val undoButton = Offset(745f, 736f)
        fun order() = numbering.state.value.rows.map { it.currentName }
        fun onDisk() = folder.toFile().listFiles()!!.associate { it.name to it.readText().take(10) }
        fun idle() { waitUntil { !numbering.state.value.running && window.state.value.activeOperation == null }; Thread.sleep(1_200); scene.settle() }
        fun rename() { numbering.rename(); idle() }
        try {
            window.dropOnHeader(listOf(folder))
            waitUntil { order() == names }
            scene.settle()
            assertEquals(false, numbering.state.value.canUndo, "nessuna modifica da annullare")

            // Solo ordine: basta il clic, nessun file toccato.
            numbering.selectOrder(com.petito.lievestudio.domain.numbering.StartOrder.MODIFICATION_DATE)
            numbering.invert()
            numbering.move(numbering.state.value.rows[0].id, 3)
            assertEquals(true, numbering.state.value.canUndo)
            scene.settle()
            scene.click(undoButton)
            assertEquals(names, order())
            assertEquals(com.petito.lievestudio.domain.numbering.StartOrder.NAME, numbering.state.value.order)
            assertEquals("Ordine originale ripristinato.", numbering.state.value.status.it)
            assertEquals(false, numbering.state.value.canUndo)

            // Due rinomine consecutive, poi un file modificato: si torna comunque ai nomi di partenza.
            numbering.invert(); rename()
            assertEquals("IMG_05.jpg", onDisk()["1.jpg"])
            numbering.move(numbering.state.value.rows[0].id, 2); rename()
            assertEquals("IMG_05.jpg", onDisk()["3.jpg"])
            File(folder.toFile(), "3.jpg").appendText(" modificato"); idle()
            scene.click(undoButton)
            idle()
            assertEquals(names.associateWith { it }, onDisk())
            assertEquals(names, order())
            assertEquals(false, numbering.state.value.canUndo)

            // Un file eliminato nel frattempo non blocca il ripristino degli altri.
            rename()
            File(folder.toFile(), "2.jpg").delete(); idle()
            numbering.undo(); idle()
            assertEquals((names - "IMG_02.jpg").associateWith { it }, onDisk())
            assertEquals(StatusKind.WARNING, numbering.state.value.statusKind)

            // Un nome originale occupato da un file nuovo: ci si ferma senza toccare nulla.
            rename()
            File(folder.toFile(), "IMG_01.jpg").writeText("estraneo"); idle()
            val before = onDisk()
            numbering.undo(); idle()
            assertEquals(before, onDisk())
            assertEquals(StatusKind.ERROR, numbering.state.value.statusKind)
        } finally {
            scene.close()
            numbering.close(); window.close()
            scope.close()
            folder.toFile().deleteRecursively()
        }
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
        val koin = startTestKoin()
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

        fun shot(name: String, dark: Boolean, tab: Tab, width: Int = 960, height: Int = 760, act: ImageComposeScene.() -> Unit = {}, prepare: () -> Unit = {}) {
            window.selectTab(tab)
            prepare()
            Thread.sleep(700)
            val scene = uiScene(width * 2, height * 2, Density(2f)) {
                LieveTheme(dark) {
                    CompositionLocalProvider(LocalThumbnails provides thumbs) {
                        MainContent(window, numbering, scope.get(), dates, compress, leadingInset = 0.dp)
                    }
                }
            }
            scene.settle(20)
            scene.act()
            val image = scene.frame()
            File(out, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }

        // Prima passata a vuoto: le miniature entrano nella cache e i metadati vengono letti.
        shot("00-riscaldamento", false, Tab.NUMBERING) { Thread.sleep(6000) }
        File(out, "00-riscaldamento.png").delete()

        for (dark in listOf(false, true)) {
            val t = if (dark) "dark" else "light"
            shot("01-numera-$t", dark, Tab.NUMBERING)
            shot("33-convertire-$t", dark, Tab.CONVERT)
            shot("04-comprimi-$t", dark, Tab.COMPRESS)
            shot("08-impostazioni-$t", dark, Tab.NUMBERING, act = { openSettings() }) {
                window.setTheme(if (dark) ThemePreference.DARK else ThemePreference.LIGHT)
            }
            shot("09-lingua-$t", dark, Tab.NUMBERING, act = { openSettings(); click(LANGUAGE_FIELD) })
        }
        // Dimensione minima della finestra (760 × 560): niente tagli né sovrapposizioni.
        shot("05-min-numera", false, Tab.NUMBERING, 760, 560)
        shot("07-min-comprimi", false, Tab.COMPRESS, 760, 560)
        // I nomi della cartella di prova non sono numerici: in Datare restano solo data e ora.
        shot("25-date-senza-numeri", false, Tab.DATES)
        assertTrue(dates.state.value.byPosition)
        dates.updateTime(dates.state.value.rows.first().input.id, "09:00")
        shot("25-date-senza-numeri-modificate", false, Tab.DATES)
        dates.discardChanges()
        // Stesso stato in inglese: anche avvisi ed esiti già a schermo cambiano lingua.
        window.setLanguage(Language.EN)
        shot("10-en-number", false, Tab.NUMBERING, act = { openSettings() })
        shot("12-en-compress", false, Tab.COMPRESS)
        shot("14-en-min-number", false, Tab.NUMBERING, 760, 560)
        shot("26-en-min-dates-names", true, Tab.DATES, 760, 560)
        window.setLanguage(Language.IT)

        // Copia con nomi numerici per il modulo delle date.
        val numbered = java.nio.file.Files.createTempDirectory("lieve-shots").resolve("Dolomiti").toFile().apply { mkdirs() }
        fixture.toFile().listFiles()!!.filter { it.isFile && it.extension.lowercase() != "aae" && !it.name.startsWith(".") }.sortedBy { it.name }
            .forEachIndexed { i, f -> f.copyTo(File(numbered, "${i + 1}.${f.extension}")) }
        window.dropOnHeader(listOf(numbered.toPath()))
        waitUntil { dates.state.value.editable && !dates.state.value.metadataLoading }
        val ranges = {
            val id = dates.state.value.rows.first().input.id
            dates.updateDate(id, "2026/08/20"); dates.updateTime(id, "09:00")
            dates.updateFrom(id, "1"); dates.updateTo(id, "3")
            dates.addRow()
            val id2 = dates.state.value.rows.last().input.id
            dates.updateDate(id2, "2026/08/21"); dates.updateTime(id2, "10:00")
            dates.updateTo(id2, "5")
        }
        shot("02-date-iniziale", false, Tab.DATES)
        ranges()
        for (dark in listOf(false, true)) {
            val t = if (dark) "dark" else "light"
            shot("02-date-intervalli-$t", dark, Tab.DATES) { dates.setAll(false) }
            shot("03-date-all-$t", dark, Tab.DATES) { dates.setAll(true) }
        }
        shot("06-min-date", false, Tab.DATES, 760, 560) { dates.setAll(false) }
        window.setLanguage(Language.EN)
        shot("11-en-dates", true, Tab.DATES) { dates.setAll(true) }
        shot("13-en-min-dates", false, Tab.DATES, 760, 560) { dates.setAll(false) }
        numbered.parentFile.deleteRecursively()
        scope.close()
    }

    /**
     * Flusso completo su una copia sacrificabile: Rinominare → Date (ALL) → Comprimere, con strumenti reali.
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
        val koin = startTestKoin()
        val scope = koin.createScope<MainWindowScope>("e2e")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        val compress = scope.get<CompressController>()
        try {
            window.dropOnHeader(listOf(work))
            waitUntil { window.state.value.folder.status == FolderStatus.READY && numbering.state.value.canRename }

            // 0. Datare con i nomi originali, non numerici: tutti i file, un minuto per posizione.
            fun ds() = dates.state.value
            waitUntil { ds().byPosition && !ds().metadataLoading && ds().canApply }
            assertEquals("Aggiorna 10 file", ds().applyLabel.it)
            assertEquals(false, ds().pending || ds().canRestore)
            /** Campi data e data di modifica di ogni file, nell'ordine della tabella, letti senza passare dall'app. */
            fun onDisk() = ds().preview.map { row ->
                val p = ProcessBuilder("/usr/local/bin/exiftool", "-a", "-G1", "-s", "-DateTimeOriginal", "-CreateDate", "-ModifyDate", row.path.toString()).start()
                p.inputStream.bufferedReader().readText() to row.path.toFile().lastModified() / 1000
            }
            fun set(date: String, time: String) = ds().rows.first().input.id.let { dates.updateDate(it, date); dates.updateTime(it, time) }
            fun finish() {
                waitUntil(120_000) { ds().summary != null && !ds().running }
                javax.swing.SwingUtilities.invokeAndWait {} // i tasti si ricalcolano nello stesso passaggio sul thread della UI
            }
            fun apply() { dates.requestApply(); dates.confirmApply(); finish() }
            fun picture(name: String) {
                val shots = File(System.getProperty("lieve.screenshots") ?: return).apply { mkdirs() }
                val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
                    LieveTheme(false) { MainContent(window, numbering, scope.get(), dates, compress, leadingInset = 0.dp) }
                }
                scene.settle(20)
                File(shots, "$name.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
            }
            window.selectTab(Tab.DATES)
            val original = onDisk()
            // Interrotto a metà: il tasto resta acceso con gli stessi valori, per riprovare.
            set("2024/01/05", "10:00")
            dates.requestApply(); dates.confirmApply()
            waitUntil(60_000) { ds().progress?.text?.it?.startsWith("Aggiornamento 3") == true }
            dates.cancelRun(); finish()
            assertEquals(true, ds().canApply && ds().pending && ds().canRestore)
            assertEquals("10:00", ds().rows.single().input.timeText)
            assertEquals("2024/01/05  10:01", ds().preview.first().current.it)
            // Secondo aggiornamento, completo.
            set("2025/03/10", "15:00"); apply()
            ds().let { s ->
                assertEquals("10 file aggiornati.", s.summary?.text?.it)
                assertEquals((1..10).map { "2025/03/10  15:%02d".format(it) }, s.preview.map { it.current.it })
                assertEquals(List(10) { "—" }, s.preview.map { it.next.it })
                assertEquals("Aggiorna 0 file", s.applyLabel.it)
                assertEquals(false, s.pending || s.canApply)
                assertEquals(true, s.canRestore)
            }
            Thread.sleep(2_000) // la rilettura automatica della cartella non toglie l'esito
            assertEquals("10 file aggiornati.", ds().summary?.text?.it)
            picture("43-datare-aggiornato")
            // Con una modifica in sospeso "Annulla modifiche" toglie solo quella.
            set("2025/03/11", "15:00"); assertEquals(true, ds().canApply)
            dates.discardChanges()
            assertEquals(false, ds().running || ds().canApply)
            // Poi ripristina le date di partenza, non quelle del primo aggiornamento, e riaccende il tasto.
            dates.discardChanges(); finish()
            assertEquals("Ripristinate le vecchie date di 10 file.", ds().summary?.text?.it)
            assertEquals(original, onDisk())
            assertEquals(false, ds().canRestore || ds().pending)
            assertEquals(true, ds().canApply)
            assertEquals("Aggiorna 10 file", ds().applyLabel.it)
            picture("44-datare-ripristinato")
            // Il ripristino vale anche dopo una rinomina.
            apply()
            waitUntil { numbering.state.value.canRename && !window.state.value.tabsLocked }
            window.selectTab(Tab.NUMBERING)

            // 1. Rinominare: 10 media → 1..10, il file AAE resta intatto.
            numbering.rename()
            waitUntil(30_000) { !numbering.state.value.running && numbering.state.value.canUndo }
            val names = java.nio.file.Files.list(work).use { s -> s.map { it.fileName.toString() }.toList() }.sorted()
            println("Dopo Rinomina: $names")
            for (n in 1..10) kotlin.test.assertTrue(names.any { it.substringBeforeLast('.') == "$n" }, "manca $n")
            kotlin.test.assertTrue("IMG_1482.AAE" in names)
            kotlin.test.assertTrue(names.none { it.startsWith(".lieve-") })

            // 2. Date: ALL dal 2026/08/20 09:00, un minuto per numero.
            window.selectTab(Tab.DATES)
            waitUntil { dates.state.value.hasFolder && !dates.state.value.metadataLoading }
            waitUntil { !ds().byPosition && ds().canRestore }
            assertEquals(false, ds().canApply)
            dates.discardChanges(); finish()
            assertEquals("Ripristinate le vecchie date di 10 file.", ds().summary?.text?.it)
            assertEquals(original, onDisk())
            dates.setAll(true)
            val id = dates.state.value.rows.first().input.id
            dates.updateDate(id, "2026/08/20"); dates.updateTime(id, "09:00")
            waitUntil { dates.state.value.canApply }
            dates.requestApply(); dates.confirmApply()
            waitUntil(120_000) { dates.state.value.summary != null && !dates.state.value.running }
            val dated = dates.state.value
            println("Date: ${dated.summary?.text?.it}")
            assertEquals("10 file aggiornati.", checkNotNull(dated.summary) { "date non aggiornate: $dated" }.text.it)
            // La tabella è già aggiornata con le date appena scritte.
            assertEquals(10, dated.preview.size)
            assertEquals("2026/08/20  09:03", dated.preview.first { it.fileName.startsWith("3.") }.current.it)
            System.getProperty("lieve.screenshots")?.let { out ->
                val scene = uiScene(WIDTH * 2, HEIGHT * 2, Density(2f)) {
                    LieveTheme(false) { MainContent(window, numbering, scope.get(), dates, compress, leadingInset = 0.dp) }
                }
                scene.settle(20)
                File(out, "42-datare-finito.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
            }
            val jpg = work.toFile().listFiles()!!.first { it.name.startsWith("3.") }
            val proc = ProcessBuilder("/usr/local/bin/exiftool", "-s3", "-DateTimeOriginal", jpg.absolutePath).start()
            val dto = proc.inputStream.bufferedReader().readText().trim()
            println("DateTimeOriginal di ${jpg.name}: $dto")
            if (jpg.extension.lowercase() in setOf("jpg", "jpeg", "heic", "png")) assertEquals("2026:08:20 09:03:00", dto)
            kotlin.test.assertTrue(work.toFile().listFiles()!!.none { it.name.endsWith("_original") }, "nessun file _original")

            // Date salvate: il modulo torna ai valori iniziali e gli altri tab si riattivano.
            assertEquals(false, dates.state.value.pending)
            assertEquals(false, dates.state.value.allMode)
            assertEquals("12:00", dates.state.value.rows.single().input.timeText)
            waitUntil { !window.state.value.tabsLocked }

            fun compressShot(name: String, width: Int, height: Int, dark: Boolean) {
                val shots = File(System.getProperty("lieve.screenshots") ?: return).apply { mkdirs() }
                val scene = uiScene(width * 2, height * 2, Density(2f)) {
                    LieveTheme(dark) { MainContent(window, numbering, scope.get(), dates, compress, leadingInset = 0.dp) }
                }
                scene.settle(20)
                File(shots, "$name.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
            }

            // 3. Comprimere: una foto e un video insieme, Medium, CRF 26.
            window.selectTab(Tab.COMPRESS)
            val rows = compress.state.value.rows
            val video = rows.first { it.kind == com.petito.lievestudio.domain.model.MediaKind.VIDEO }
            compress.toggleFile(rows.first { it.fileName.endsWith(".jpg", ignoreCase = true) }.id)
            compress.toggleFile(video.id)
            waitUntil { compress.state.value.canCompress && window.state.value.tabsLocked }
            compressShot("17-compressione-selezione", 960, 760, dark = false)
            compress.start()
            waitUntil(60_000) { compress.state.value.progress?.text?.it?.contains("%") == true }
            compressShot("18-min-compressione-in-corso", 760, 560, dark = false)
            waitUntil(300_000) { compress.state.value.summary != null && !compress.state.value.running }
            println("Compressione: ${compress.state.value.summary?.text?.it} / ${compress.state.value.summary?.text?.en}")
            compress.state.value.rows.forEach { println("${it.fileName}: ${it.current.it} → ${it.result.text.it}") }
            assertEquals(com.petito.lievestudio.presentation.common.RowResultUi.Kind.DONE,
                compress.state.value.rows.first { it.fileName == video.fileName }.result.kind)
            assertEquals(false, compress.state.value.pending)
            compressShot("15-min-compressione-finita", 760, 560, dark = false)
            compressShot("16-compressione-finita", 960, 760, dark = true)
            val out = work.toFile().listFiles()!!.first { it.name == video.fileName }
            kotlin.test.assertTrue(work.toFile().listFiles()!!.none { it.name.contains("_compressed") }, "l'originale è stato sostituito")
            val codec = ProcessBuilder("/usr/local/bin/ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                "stream=codec_name,codec_tag_string", "-of", "csv=p=0", out.absolutePath).start()
                .inputStream.bufferedReader().readText().trim()
            println("Output ${out.name}: $codec")
            assertEquals("hevc,hvc1", codec)

            // 4. Ripristino dopo la compressione: il file sostituito si salta e si segnala, gli altri tornano com'erano.
            waitUntil { ds().canRestore && !ds().metadataLoading }
            dates.discardChanges(); finish()
            println("Ripristino: ${ds().summary?.text?.it}")
            kotlin.test.assertTrue("non ripristinati: " in ds().summary!!.text.it)
            val restored = onDisk()
            assertEquals(original.last(), restored.last())
            kotlin.test.assertTrue(ds().preview.first { it.fileName == video.fileName }.current.it.startsWith("2026/08/20"))
            kotlin.test.assertTrue(work.toFile().listFiles()!!.none { it.name.startsWith(".lieve-") })
        } finally {
            numbering.close(); dates.close(); compress.close(); window.close()
            scope.close()
            work.toFile().parentFile.deleteRecursively()
        }
    }

    private fun ImageComposeScene.openSettings() = click(Offset(WIDTH - 30f, 16f))

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 760

        /** Centro del campo Lingua nel pannello Impostazioni, con finestra 960 × 760. */
        val LANGUAGE_FIELD = Offset(WIDTH - 90f, 138f)

        val CALENDAR_ICON = Offset(32f, 98f + TABS + BAR_GAP * 2)

        /** Icona dell'orologio nella prima riga di Datare. */
        val CLOCK_ICON = Offset(179f, 98f + TABS + BAR_GAP * 2)
    }
}

/** Come nell'app: scene, disegno e clic sul thread dell'interfaccia, lo stesso su cui i controller aggiornano lo stato. */
private fun <T> onUi(block: () -> T): T {
    if (javax.swing.SwingUtilities.isEventDispatchThread()) return block()
    val task = java.util.concurrent.FutureTask(block)
    javax.swing.SwingUtilities.invokeLater(task)
    return try { task.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
}

internal fun uiScene(width: Int, height: Int, density: Density, content: @androidx.compose.runtime.Composable () -> Unit) =
    onUi { ImageComposeScene(width, height, density, content = content) }

internal fun ImageComposeScene.frame() = onUi { render(System.nanoTime()) }

internal fun ImageComposeScene.pointer(type: PointerEventType, at: Offset, button: PointerButton? = null) =
    onUi { sendPointerEvent(type, at, button = button) }

internal fun ImageComposeScene.settle(frames: Int = 8) = repeat(frames) { frame(); Thread.sleep(40) }

/** Altezza dei tab: le posizioni dei clic la seguono se cambia nel tema. */
internal val TABS = com.petito.lievestudio.ui.theme.LieveDimens.tabBarHeight.value

/** Distanza della zona di rilascio dai tab e dai controlli: le posizioni dei clic la seguono se cambia nel tema. */
internal val BAR_GAP = com.petito.lievestudio.ui.theme.LieveDimens.folderBarGap.value

/** Spazio sopra le tabelle di Rinominare e Comprimere, pari alla riga del "+" di Datare. */
internal val ADD_ROW = com.petito.lievestudio.ui.theme.LieveDimens.addRowHeight.value

/** Clic del mouse in coordinate dp della finestra. */
internal fun ImageComposeScene.click(at: Offset) {
    val px = at * 2f
    pointer(PointerEventType.Move, px)
    pointer(PointerEventType.Press, px, button = PointerButton.Primary)
    pointer(PointerEventType.Release, px, button = PointerButton.Primary)
    settle(12)
}

internal fun waitUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < end) Thread.sleep(100)
}
