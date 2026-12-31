package com.petito.lievestudio

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.di.MainWindowScope
import com.petito.lievestudio.di.appModules
import com.petito.lievestudio.domain.numbering.StartOrder
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.compression.CompressController
import com.petito.lievestudio.presentation.dates.DatesController
import com.petito.lievestudio.presentation.numbering.NumberingController
import com.petito.lievestudio.presentation.window.FolderStatus
import com.petito.lievestudio.presentation.window.WindowController
import com.petito.lievestudio.ui.theme.LieveTheme
import com.petito.lievestudio.ui.window.MainContent
import org.jetbrains.skia.EncodedImageFormat
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Selezione dei file in Datare, blocco per nomi non numerici, blocco dei tab e annullamento. */
class PendingChangesTest {
    private class App(val folder: File) {
        private val scope = startKoin {
            modules(appModules(HostPlatform.current()) + isolatedModule(InMemoryPreferences()))
        }.koin.createScope<MainWindowScope>("pending")
        val window = scope.get<WindowController>()
        val numbering = scope.get<NumberingController>()
        val dates = scope.get<DatesController>()
        val compress = scope.get<CompressController>()

        val state get() = dates.state.value
        val checked get() = state.preview.filter { it.checked }.map { it.fileName }
        val bounds get() = state.rows.map { it.input.fromText to it.input.toText }
        val order get() = numbering.state.value.rows.map { it.currentName }
        fun id(row: Int) = state.rows[row].input.id
        fun range(row: Int, from: String, to: String) { dates.updateFrom(id(row), from); dates.updateTo(id(row), to) }
        fun click(name: String) = dates.toggleFile(state.preview.first { it.fileName == name }.id)
        fun locked(value: Boolean) {
            waitUntil(3_000) { window.state.value.tabsLocked == value }
            assertEquals(value, window.state.value.tabsLocked)
        }
        fun open() {
            window.dropOnHeader(listOf(folder.toPath()))
            waitUntil { window.state.value.folder.status == FolderStatus.READY && state.preview.isNotEmpty() && !state.metadataLoading && order.isNotEmpty() }
        }
        fun scene() = uiScene(960 * 2, 760 * 2, Density(2f)) {
            LieveTheme(false) { MainContent(window, numbering, scope.get(), dates, compress, leadingInset = 0.dp) }
        }
        fun close() {
            numbering.close(); dates.close(); compress.close(); window.close(); scope.close()
        }
    }

    private fun app(vararg names: String, test: App.() -> Unit) {
        // Nome fisso: la posizione dell'icona accanto al nome non deve cambiare tra un'esecuzione e l'altra.
        val folder = File(Files.createTempDirectory("lieve-pending").toFile(), "Dolomiti").apply { mkdirs() }
        RecordingShell.opened.clear()
        names.forEach { File(folder, it).writeText(it) }
        val app = App(folder)
        try {
            app.open(); app.test()
        } finally {
            app.close(); stopKoin(); folder.parentFile.deleteRecursively()
        }
    }

    private fun numbers(range: IntRange) = range.map { "$it.jpg" }.toTypedArray()

    @Test
    fun tableAlwaysShowsEveryFile() = app("10.jpg", "2.jpg", "1.jpg") {
        assertEquals(listOf("1.jpg", "2.jpg", "10.jpg"), state.preview.map { it.fileName })
        assertTrue(state.preview.all { !it.checked && it.checkable && it.next.it == "—" })
        assertEquals(0, state.selectedCount)
        assertFalse(state.canApply)
        range(0, "1", "2")
        assertEquals(3, state.preview.size)
        assertEquals(2, state.selectedCount)
        assertEquals("Aggiorna 2 file", state.applyLabel.it)
        assertEquals(listOf(false, false, true), state.preview.map { it.next.it == "—" })
        assertTrue(state.canApply)
    }

    @Test
    fun checkboxesFollowTheFields() = app("1.jpg", "3.JPG", "3.MOV", "7.jpg", "9.jpg") {
        range(0, "1", "7")
        assertEquals(setOf("1.jpg", "3.JPG", "3.MOV", "7.jpg"), checked.toSet())
        dates.updateDate(id(0), "20/0")
        assertEquals(4, checked.size, "una data incompleta non toglie la selezione")
        assertFalse(state.canApply)
        dates.updateTo(id(0), "")
        assertEquals(emptyList(), checked)
        range(0, "7", "1")
        assertEquals(emptyList(), checked)
        range(0, "", ""); click("3.MOV")
        assertEquals(setOf("3.JPG", "3.MOV"), checked.toSet())
    }

    @Test
    fun fieldsFollowTheCheckboxes() = app(*numbers(1..20)) {
        for ((file, expected) in listOf(
            "2.jpg" to ("2" to "2"), "13.jpg" to ("2" to "13"), "20.jpg" to ("2" to "20"), "7.jpg" to ("2" to "6"),
            "20.jpg" to ("2" to "20"), "1.jpg" to ("1" to "20"), "1.jpg" to ("2" to "20"),
            "3.jpg" to ("2" to "2"), "2.jpg" to ("" to ""),
        )) {
            click(file)
            assertEquals(expected, bounds.single(), "dopo il clic su $file")
        }
        assertEquals(emptyList(), checked)
        assertFalse(state.pending)
        // L'ultimo file selezionato si spegne con un clic, uno alla volta.
        range(0, "1", "5")
        click("5.jpg"); assertEquals("1" to "4", bounds.single())
        click("4.jpg"); assertEquals("1" to "3", bounds.single())
        range(0, "1", "2"); click("2.jpg"); assertEquals("1" to "1", bounds.single())
        range(0, "1", "50"); click("20.jpg"); assertEquals("1" to "19", bounds.single())
    }

    /** Ogni clic cambia proprio la casella cliccata, in qualsiasi intervallo e anche con numeri mancanti. */
    @Test
    fun clickAlwaysChangesTheClickedFile() = app("2.jpg", "3.jpg", "5.jpg", "6.jpg") {
        click("2.jpg"); click("3.jpg"); click("2.jpg")
        assertEquals(listOf("3.jpg"), checked)
        for (from in 1..7) for (to in from..7) for (name in listOf("2.jpg", "3.jpg", "5.jpg", "6.jpg")) {
            range(0, "$from", "$to")
            val before = name in checked
            click(name)
            assertEquals(!before, name in checked, "$name con Da $from e A $to")
        }
    }

    @Test
    fun clickOnLastFileSkipsMissingNumbers() = app("1.jpg", "3.JPG", "3.MOV", "7.jpg") {
        range(0, "1", "7")
        click("7.jpg"); assertEquals("1" to "3", bounds.single())
        click("3.MOV"); assertEquals("1" to "1", bounds.single())
        range(0, "2", "5"); click("3.JPG"); assertEquals("" to "", bounds.single())
    }

    @Test
    fun onlyTheActiveRangeIsEditable() = app(*numbers(1..12)) {
        assertFalse(state.canAddRange, "intervallo ancora vuoto")
        dates.addRow()
        assertEquals(1, state.rows.size)
        range(0, "1", "3")
        assertTrue(state.canAddRange)
        dates.addRow()
        assertEquals(listOf(false, true), state.rows.map { it.active })
        assertFalse(state.canAddRange, "il nuovo intervallo è incompleto")
        dates.updateTo(id(0), "9"); dates.updateTime(id(0), "08:00")
        assertEquals("1" to "3", bounds[0], "il primo intervallo è bloccato")
        assertEquals("12:00", state.rows[0].input.timeText)
        click("2.jpg")
        assertEquals("1" to "3", bounds[0])
        assertFalse(state.preview.first { it.fileName == "2.jpg" }.checkable)
        click("6.jpg"); click("8.jpg")
        assertEquals(listOf("1" to "3", "6" to "8"), bounds)
        assertEquals(6, state.selectedCount)

        dates.activateRow(id(0))
        assertEquals(listOf(true, false), state.rows.map { it.active })
        click("3.jpg")
        assertEquals("1" to "2", bounds[0])
        assertFalse(state.preview.first { it.fileName == "7.jpg" }.checkable)

        // Sovrapposizione: avviso e conferma sospesa.
        dates.updateTo(id(0), "7")
        assertTrue(state.rows.all { it.fromError && it.toError })
        assertFalse(state.canApply); assertFalse(state.canAddRange)
        dates.updateTo(id(0), "2")

        dates.removeRow(id(0))
        assertEquals(2, state.rows.size, "il primo intervallo non si elimina")
        dates.activateRow(id(1)); dates.removeRow(id(1))
        assertEquals(listOf(true), state.rows.map { it.active })
        assertEquals("1" to "2", bounds.single())
    }

    @Test
    fun allFilesKeepsTheRanges() = app(*numbers(1..5)) {
        range(0, "1", "2"); dates.addRow(); dates.updateTo(id(1), "4")
        dates.setAll(true)
        assertEquals(5, state.selectedCount)
        assertTrue(state.preview.none { it.checkable })
        assertEquals(listOf(true, false), state.rows.map { it.dateTimeEnabled })
        assertTrue(state.rows.none { it.boundsEnabled || it.removable })
        click("3.jpg"); dates.updateTime(id(1), "08:00"); dates.updateTime(id(0), "09:00")
        dates.setAll(false)
        assertEquals(listOf("1" to "2", "3" to "4"), bounds)
        assertEquals(listOf("09:00", "12:00"), state.rows.map { it.input.timeText })
        assertEquals(4, state.selectedCount)
    }

    /** Con un nome non numerico: niente intervalli né caselle, data e ora valgono per tutti i file. */
    @Test
    fun nonNumericNamesUpdateEveryFile() = app(*numbers(1..3)) {
        range(0, "1", "3")
        window.selectTab(Tab.DATES)
        dates.addRow()
        locked(true)
        // Una copia compressa compare da sola nella cartella: il modulo cambia e riparte dai valori iniziali.
        File(folder, "3_compressed.mov").writeText("x")
        waitUntil { state.byPosition }
        fun next() = state.preview.map { it.next.it }
        fun untouched() {
            // Il tasto è già acceso, con la data di oggi e le 12:00, senza bloccare gli altri tab.
            assertFalse(state.pending || state.canAddRange || state.canRestore)
            assertTrue(state.canApply)
            assertEquals((1..4).map { "12:0$it" }, next().map { it.takeLast(5) })
            assertEquals("Aggiorna 4 file", state.applyLabel.it)
        }
        assertEquals(1, state.rows.size)
        assertEquals(null, state.blockingText)
        assertEquals(listOf("1.jpg", "2.jpg", "3.jpg", "3_compressed.mov"), state.preview.map { it.fileName })
        assertTrue(state.editable && state.rows.single().dateTimeEnabled && state.preview.none { it.checkable || it.blocking })
        untouched(); locked(false)
        // Caselle, "Tutti i file" e "+" non ci sono e non hanno effetto.
        dates.setAll(true); click("1.jpg"); dates.addRow()
        assertFalse(state.allMode); untouched()

        dates.updateDate(id(0), "2026/08/20"); dates.updateTime(id(0), "09:00")
        assertEquals((1..4).map { "2026/08/20  09:0$it" }, next())
        assertTrue(state.canApply); locked(true)
        // Una rilettura della cartella non azzera i valori e un file nuovo prende il suo posto.
        File(folder, "IMG_9.jpg").writeText("x")
        waitUntil { state.preview.size == 5 }
        assertEquals("2026/08/20  09:05", state.preview.last().next.it)
        File(folder, "IMG_9.jpg").delete()
        waitUntil { state.preview.size == 4 }
        dates.updateTime(id(0), "25:00")
        assertTrue(state.rows.single().timeError); assertFalse(state.canApply)
        dates.discardChanges()
        untouched(); locked(false)
        // Tolto il nome non numerico tornano intervalli e caselle.
        File(folder, "3_compressed.mov").delete()
        waitUntil { !state.byPosition }
        assertTrue(state.preview.all { it.checkable })
    }

    @Test
    fun pendingChangesLockTheTabs() = app("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg") {
        locked(false) // i nuovi nomi proposti non contano
        numbering.invert(); locked(true)
        window.selectTab(Tab.DATES)
        assertEquals(Tab.NUMBERING, window.state.value.tab)
        assertFalse(window.state.value.tabEnabled(Tab.COMPRESS))
        numbering.invert(); locked(false) // riportato a mano com'era
        numbering.selectOrder(StartOrder.MODIFICATION_DATE); locked(true)
        numbering.selectOrder(StartOrder.NAME); locked(false)
        numbering.move(numbering.state.value.rows[0].id, 2); locked(true)
        numbering.rename()
        waitUntil { order == listOf("1.jpg", "2.jpg", "3.jpg") && !numbering.state.value.running }
        locked(false)

        window.selectTab(Tab.DATES)
        waitUntil { state.editable }
        dates.updateTime(id(0), "12:30"); locked(true)
        window.selectTab(Tab.COMPRESS)
        assertEquals(Tab.DATES, window.state.value.tab)
        dates.updateTime(id(0), "12:00"); locked(false)
        dates.setAll(true); locked(true)
        dates.discardChanges(); locked(false)
        assertFalse(state.allMode)
        window.selectTab(Tab.COMPRESS)
        waitUntil { window.state.value.tab == Tab.COMPRESS }
        locked(false)
    }

    @Test
    fun automaticUpdateKeepsPendingChanges() = app(*numbers(1..3)) {
        numbering.invert(); range(0, "1", "2")
        File(folder, "4.jpg").writeText("x")
        waitUntil { state.preview.size == 4 && order.size == 4 }
        assertEquals(listOf("3.jpg", "2.jpg", "1.jpg", "4.jpg"), order)
        assertEquals("1" to "2", bounds.single())
    }

    /** "Annulla modifiche" in Rinominare azzera tutto: ordine non salvato e nomi già cambiati. */
    @Test
    fun discardRestoresNamesAndOrderTogether() = app("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg") {
        assertEquals("", numbering.state.value.status.it)
        assertEquals("Rinomina 3 file", numbering.state.value.renameLabel.it)
        numbering.invert(); numbering.rename()
        waitUntil { numbering.state.value.status.it.startsWith("Rinominati") && !numbering.state.value.running }
        numbering.invert(); locked(true)
        numbering.undo()
        waitUntil { order.first() == "IMG_1.jpg" && !numbering.state.value.running }
        assertEquals(listOf("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg"), order)
        assertEquals("IMG_1.jpg", File(folder, "IMG_1.jpg").readText())
        locked(false)
    }

    /** Date sempre AAAA/MM/GG: scritte, proposte e mostrate; il vecchio GG/MM/AAAA è un errore. */
    @Test
    fun datesUseYearMonthDay() = app("1.jpg") {
        val today = java.time.LocalDate.now()
        assertEquals("%d/%02d/%02d".format(today.year, today.monthValue, today.dayOfMonth), state.rows[0].input.dateText)
        dates.setAll(true); dates.updateTime(id(0), "09:00")
        dates.updateDate(id(0), "2026/2/5")
        assertEquals("2026/02/05  09:01", state.preview.single().next.it)
        for (wrong in listOf("05/02/2026", "2026/02/30", "2026/13/01")) {
            dates.updateDate(id(0), wrong)
            assertEquals(true, state.rows[0].dateError, wrong)
        }
    }

    @Test
    fun failedUpdateStillUnlocksTheTabs() = app("1.jpg", "2.jpg") {
        window.selectTab(Tab.DATES)
        dates.setAll(true); locked(true)
        dates.requestApply()
        System.getProperty("lieve.screenshots")?.let { out ->
            val scene = scene(); scene.settle()
            File(out, "41-datare-conferma.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        dates.confirmApply()
        assertTrue(state.running)
        assertFalse(state.editable || state.canAddRange || state.canApply)
        assertTrue(state.rows.none { it.dateTimeEnabled || it.boundsEnabled || it.activatable || it.removable } && state.preview.none { it.checkable })
        dates.setAll(false); dates.updateTime(id(0), "08:00"); dates.discardChanges()
        assertTrue(state.allMode)
        assertEquals("12:00", state.rows[0].input.timeText)
        waitUntil(30_000) { state.summary != null && !state.running }
        assertEquals(com.petito.lievestudio.presentation.common.MessageKind.ERROR, state.summary!!.kind)
        assertFalse(state.pending || state.allMode)
        locked(false)
        // La tabella resta visibile, con il motivo nella riga di ogni file non riuscito.
        assertEquals("0 file aggiornati, 2 con errore.", state.summary!!.text.it)
        assertTrue(state.preview.size == 2 && state.preview.all { it.warning != null && it.blocking && it.checkable })
        System.getProperty("lieve.screenshots")?.let { out ->
            val scene = scene(); scene.settle()
            File(out, "42-datare-errori.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            scene.close()
        }
        click("1.jpg") // una nuova modifica chiude l'esito
        assertTrue(state.summary == null && state.preview.all { it.warning == null })
    }

    @Test
    fun rangeWithoutFilesShowsOneNotice() = app(*numbers(1..3)) {
        range(0, "50", "60")
        assertEquals(listOf("L'intervallo 1 non corrisponde a nessun file."), state.notices.map { it.it })
        assertEquals(3, state.preview.size)
        click("2.jpg")
        assertEquals("2" to "2", bounds.single())
    }

    /** Nomi troppo lunghi: i puntini restano staccati dalla colonna seguente. Solo con -Plieve.screenshots. */
    @Test
    fun longNames() {
        val out = System.getProperty("lieve.screenshots")?.let(::File) ?: return
        app("Vacanza sulle Dolomiti con tutta la famiglia, agosto 2026, primo giorno al rifugio dopo la lunga camminata.heic", "2.jpg") {
            out.mkdirs()
            com.petito.lievestudio.presentation.common.Tab.entries.forEach { tab ->
                window.selectTab(tab); waitUntil { window.state.value.tab == tab }
                val scene = scene(); scene.settle()
                File(out, "40-nomi-lunghi-$tab.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
                scene.close()
            }
        }
    }

    /** Clic reali: casella, riga bloccata, tab disattivato con suggerimento, "Annulla modifiche". */
    @Test
    fun realClicks() = app(*numbers(1..6)) {
        window.selectTab(Tab.DATES)
        val scene = scene()
        fun snap(name: String) = System.getProperty("lieve.screenshots")?.let(::File)?.let { out ->
            out.mkdirs()
            File(out, "$name.png").writeBytes(scene.frame().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        try {
            scene.settle(); snap("27-prima-dei-clic")
            scene.click(OPEN_FOLDER)
            waitUntil(3_000) { RecordingShell.opened.isNotEmpty() }
            assertEquals(listOf(folder.name), RecordingShell.opened.map { it.fileName.toString() })
            scene.click(CHECK_FIRST + Offset(0f, ROW)); scene.click(CHECK_FIRST + Offset(0f, ROW * 2))
            assertEquals("2" to "3", bounds.single())
            dates.addRow(); scene.settle()
            assertTrue(state.rows[1].active)
            scene.click(Offset(318f, 98f + TABS + BAR_GAP * 2)) // campo "Da" del primo intervallo, bloccato
            assertTrue(state.rows[0].active)
            locked(true)
            scene.click(Offset(600f, 48f)) // tab Comprimi
            assertEquals(Tab.DATES, window.state.value.tab)
            // Solo passaggio del cursore: sotto il tab disattivato compare il suggerimento.
            fun below() = org.jetbrains.skia.Bitmap.makeFromImage(scene.frame()).let { b ->
                (72..90).flatMap { y -> (610..860 step 2).map { x -> b.getColor(x * 2, y * 2) } }
            }
            scene.pointer(PointerEventType.Move, Offset(300f, 700f) * 2f); scene.settle()
            val before = below()
            scene.pointer(PointerEventType.Move, Offset(600f, 48f) * 2f)
            repeat(30) { scene.settle(1) }
            snap("28-tab-bloccato")
            assertTrue(before != below(), "suggerimento visibile")
            scene.click(DISCARD)
            waitUntil { !state.pending }
            assertEquals(listOf("" to ""), bounds)
            locked(false)
            scene.settle(); scene.click(Offset(600f, 48f))
            waitUntil { window.state.value.tab == Tab.COMPRESS }
            assertEquals(Tab.COMPRESS, window.state.value.tab)
        } finally {
            scene.close()
        }
        // Cartella non più presente: un avviso, nessuna finestra.
        folder.deleteRecursively()
        window.openInFileManager()
        waitUntil(3_000) { window.state.value.message != null }
        assertEquals("Impossibile aprire la cartella.", window.state.value.message?.text?.it)
        assertEquals(1, RecordingShell.opened.size)
    }

    private companion object {
        val CHECK_FIRST = Offset(904f, 211f + TABS + BAR_GAP * 2)
        val DISCARD = Offset(752f, 736f)
        val OPEN_FOLDER get() = Offset(142f, 50f + TABS + BAR_GAP)
        const val ROW = 45f
    }
}
