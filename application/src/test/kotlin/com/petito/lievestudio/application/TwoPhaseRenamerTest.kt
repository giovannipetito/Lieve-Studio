package com.petito.lievestudio.application

import com.petito.lievestudio.application.numbering.RenameExecution
import com.petito.lievestudio.application.numbering.TwoPhaseRenamer
import com.petito.lievestudio.application.port.EntryLocation
import com.petito.lievestudio.application.port.JournalEntry
import com.petito.lievestudio.testsupport.InMemoryFileOperations
import com.petito.lievestudio.testsupport.InMemoryRenameJournal
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TwoPhaseRenamerTest {
    private val folder = Path.of("/media/Viaggio")
    private fun fs(vararg names: String) = InMemoryFileOperations(names.associate { folder.resolve(it) to "contenuto di $it" })

    /** N03: scambio 1↔2 risolto via temporanei, contenuti esatti, nessun temporaneo residuo. */
    @Test fun swapCycle() = runTest {
        val files = fs("1.JPG", "2.JPG")
        val journal = InMemoryRenameJournal()
        val entries = listOf(
            JournalEntry("2.JPG", ".lieve-t-1.JPG", "1.JPG"),
            JournalEntry("1.JPG", ".lieve-t-2.JPG", "2.JPG"),
        )
        val result = TwoPhaseRenamer(files, journal).execute(folder, "t", entries)
        assertIs<RenameExecution.Completed>(result)
        assertEquals(mapOf("1.JPG" to "contenuto di 2.JPG", "2.JPG" to "contenuto di 1.JPG"), files.names(folder))
        assertTrue(journal.records.isEmpty(), "registro eliminato dopo il successo")

        // Annullamento = piano inverso: ripristino esatto.
        val undo = entries.map { JournalEntry(it.targetName, it.tempName.replace("-t-", "-u-"), it.originalName) }
        assertIs<RenameExecution.Completed>(TwoPhaseRenamer(files, journal).execute(folder, "u", undo))
        assertEquals(mapOf("1.JPG" to "contenuto di 1.JPG", "2.JPG" to "contenuto di 2.JPG"), files.names(folder))
    }

    /** N05: errore in fase A e in fase B → ripristino completo, nessun media perso. */
    @Test fun failureInEitherPhaseRollsBack() = runTest {
        for (failAt in 1..6) {
            val files = fs("a.JPG", "b.MOV", "c.HEIC")
            files.failingMoves += failAt
            val journal = InMemoryRenameJournal()
            val entries = listOf(
                JournalEntry("a.JPG", ".lieve-t-1.JPG", "1.JPG"),
                JournalEntry("b.MOV", ".lieve-t-2.MOV", "2.MOV"),
                JournalEntry("c.HEIC", ".lieve-t-3.HEIC", "3.HEIC"),
            )
            val result = TwoPhaseRenamer(files, journal).execute(folder, "t", entries)
            assertIs<RenameExecution.RolledBack>(result, "errore alla mossa $failAt")
            assertEquals(setOf("a.JPG", "b.MOV", "c.HEIC"), files.names(folder).keys, "mossa $failAt")
            assertEquals("contenuto di b.MOV", files.names(folder)["b.MOV"])
            assertTrue(journal.records.isEmpty())
        }
    }

    /** Ripristino che a sua volta fallisce: esito parziale con i nomi residui, registro conservato. */
    @Test fun partialRestoreKeepsJournal() = runTest {
        val files = fs("a.JPG", "b.JPG")
        files.failingMoves += setOf(3, 5) // fallisce in fase B, poi la prima mossa di ripristino
        val journal = InMemoryRenameJournal()
        val entries = listOf(JournalEntry("a.JPG", ".lieve-t-1.JPG", "1.JPG"), JournalEntry("b.JPG", ".lieve-t-2.JPG", "2.JPG"))
        val result = TwoPhaseRenamer(files, journal).execute(folder, "t", entries)
        assertIs<RenameExecution.PartiallyRestored>(result)
        assertTrue(result.residual.isNotEmpty())
        assertEquals(2, files.names(folder).size, "nessun media perso")
        assertTrue("t" in journal.records)
    }

    /** Arresto dopo una mossa non ancora registrata: il recupero si allinea al disco. */
    @Test fun recoveryReconcilesUnrecordedMove() = runTest {
        val files = fs(".lieve-t-1.JPG", "b.JPG") // a.JPG già spostato ma il registro dice ORIGINAL
        val journal = InMemoryRenameJournal()
        val entries = listOf(JournalEntry("a.JPG", ".lieve-t-1.JPG", "1.JPG"), JournalEntry("b.JPG", ".lieve-t-2.JPG", "2.JPG"))
        val restore = TwoPhaseRenamer(files, journal).restore(folder, "t", entries, Array(2) { EntryLocation.ORIGINAL })
        assertTrue(restore.complete)
        assertEquals(setOf("a.JPG", "b.JPG"), files.names(folder).keys)
    }
}
