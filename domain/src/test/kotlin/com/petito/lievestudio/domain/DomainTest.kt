package com.petito.lievestudio.domain

import com.petito.lievestudio.domain.model.asShown
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.CompressionProfile
import com.petito.lievestudio.domain.compression.OutputNamePolicy
import com.petito.lievestudio.domain.compression.ProcessedTimeTracker
import com.petito.lievestudio.domain.compression.ProgressMath
import com.petito.lievestudio.domain.dates.DateRuleInput
import com.petito.lievestudio.domain.dates.DateRules
import com.petito.lievestudio.domain.dates.DateWarning
import com.petito.lievestudio.domain.dates.OverlapChoice
import com.petito.lievestudio.domain.dates.RuleId
import com.petito.lievestudio.domain.dates.RuleIssue
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.model.shownName
import com.petito.lievestudio.domain.naming.NaturalOrderComparator
import com.petito.lievestudio.domain.naming.NumericName
import com.petito.lievestudio.domain.numbering.MediaOrdering
import com.petito.lievestudio.domain.numbering.RenameConflict
import com.petito.lievestudio.domain.numbering.RenamePlanner
import com.petito.lievestudio.domain.numbering.StartOrder
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun item(name: String, modified: Long = 0, created: Long? = null) = MediaItem(
    id = MediaId("id:$name"),
    fileName = name,
    kind = if (name.substringAfterLast('.').lowercase() in setOf("mp4", "mov", "m4v")) MediaKind.VIDEO else MediaKind.PHOTO,
    sizeBytes = 100,
    createdAt = created?.let(Instant::ofEpochSecond),
    modifiedAt = Instant.ofEpochSecond(modified),
    fileKey = null,
)

private val folder = Path.of("/media/Viaggio")

class NamingTest {
    @Test fun naturalOrder() {
        val sorted = listOf("IMG_10.MOV", "IMG_2.JPG", "IMG_1.HEIC").sortedWith(NaturalOrderComparator)
        assertEquals(listOf("IMG_1.HEIC", "IMG_2.JPG", "IMG_10.MOV"), sorted)
    }

    @Test fun numericNamesAreDecimalAsciiOnly() {
        assertEquals(8L, NumericName.valueOrNull("008.JPG"))
        assertEquals(8L, NumericName.valueOrNull("8.MOV"))
        assertNull(NumericName.valueOrNull("IMG_8.JPG"))
        assertNull(NumericName.valueOrNull("٣.JPG")) // cifre non ASCII
        assertNull(NumericName.valueOrNull("1e3.JPG"))
        assertTrue(NumericName.parse("12345678901.JPG") !is NumericName.Result.Number)
    }
}

class NumberingTest {
    /** N01: ordine naturale, estensione originale conservata, nessun padding. */
    @Test fun n01NaturalRename() {
        val items = listOf(item("IMG_10.MOV"), item("IMG_2.JPG"), item("IMG_1.HEIC"))
        val ordered = MediaOrdering.sort(items, StartOrder.NAME)
        val plan = RenamePlanner.build("t", folder, 1, ordered, items.map { it.fileName }.toSet(), caseInsensitive = true)
        assertEquals(listOf("1.HEIC", "2.JPG", "3.MOV"), plan.entries.map { it.targetName })
        assertTrue(plan.canApply)
    }

    /** N03: scambio di due file già numerati = ciclo risolvibile, non conflitto. */
    @Test fun n03SwapIsResolvableCycle() {
        val a = item("1.JPG"); val b = item("2.JPG")
        val plan = RenamePlanner.build("t", folder, 1, listOf(b, a), setOf("1.JPG", "2.JPG"), caseInsensitive = true)
        assertEquals(listOf("2.JPG" to "1.JPG", "1.JPG" to "2.JPG"), plan.entries.map { it.originalName to it.targetName })
        assertTrue(plan.conflicts.isEmpty())
        assertTrue(plan.entries.all { it.tempName!!.startsWith(".lieve-t-") })
    }

    /** N04: destinazione occupata da un file estraneo (anche solo per maiuscole) blocca il piano. */
    @Test fun n04ForeignOccupantBlocks() {
        val items = listOf(item("IMG_1.JPG"))
        val plan = RenamePlanner.build("t", folder, 1, items, setOf("IMG_1.JPG", "1.jpg"), caseInsensitive = true)
        assertFalse(plan.canApply)
        assertTrue(plan.conflicts.single() is RenameConflict.OccupiedByForeign)
    }

    @Test fun duplicateTargetsBlock() {
        // Stessa base con estensioni diverse non collide; IMG.JPG e img.jpg su volume case-insensitive sì.
        val plan = RenamePlanner.build("t", folder, 1, listOf(item("a.JPG"), item("b.jpg")), setOf("a.JPG", "b.jpg"), true)
        assertTrue(plan.conflicts.isEmpty()) // 1.JPG e 2.jpg
    }

    @Test fun alreadyCorrectNamesAreNotMoved() {
        val plan = RenamePlanner.build("t", folder, 1, listOf(item("1.JPG"), item("x.MOV")), setOf("1.JPG", "x.MOV"), true)
        assertEquals(1, plan.changedCount)
        assertNull(plan.entries.first().tempName)
    }

    /** N06: parità di data → nome naturale; date mancanti in coda e segnalate. */
    @Test fun n06DeterministicTieBreak() {
        val items = listOf(item("c.JPG", created = 10), item("b.JPG", created = 10), item("a.JPG", created = null), item("d.JPG", created = 5))
        val sorted = MediaOrdering.sort(items, StartOrder.CREATION_DATE)
        assertEquals(listOf("d.JPG", "b.JPG", "c.JPG", "a.JPG"), sorted.map { it.fileName })
        assertEquals(setOf(MediaId("id:a.JPG")), MediaOrdering.missingKeys(items, StartOrder.CREATION_DATE, emptyMap()).toSet())
    }
}

class DatesTest {
    private val zone = ZoneId.of("Europe/Rome")
    private fun rule(id: Long, date: LocalDate?, time: LocalTime?, from: Long?, to: Long?) =
        DateRuleInput(RuleId(id), date, baseTime = time, from = from, to = to)

    @Test fun ruleIsDatePlusBasePlusNumberMinutes() {
        assertEquals(LocalDateTime.of(2026, 8, 20, 12, 6), DateRules.effectiveDateTime(LocalDate.of(2026, 8, 20), LocalTime.NOON, 6))
        // Riporto oltre la mezzanotte e a fine anno.
        assertEquals(LocalDateTime.of(2027, 1, 1, 0, 30), DateRules.effectiveDateTime(LocalDate.of(2026, 12, 31), LocalTime.of(23, 0), 90))
        // Anno bisestile.
        assertEquals(LocalDateTime.of(2028, 2, 29, 0, 1), DateRules.effectiveDateTime(LocalDate.of(2028, 2, 28), LocalTime.of(23, 59), 2))
    }

    /** D01: intervalli 3–6 e 7–12 → ultimo del primo alle 12:06, primo del secondo alle 09:07 del giorno dopo. */
    @Test fun d01TwoRanges() {
        val items = (1..12).map { item("$it.JPG") }
        val rules = listOf(
            rule(1, LocalDate.of(2026, 8, 20), LocalTime.NOON, 3, 6),
            rule(2, LocalDate.of(2026, 8, 21), LocalTime.of(9, 0), 7, 12),
        )
        val plan = DateRules.plan(items, rules, allMode = false, zone = zone, overlapChoice = null)
        assertEquals(10, plan.assignments.size)
        assertEquals(LocalDateTime.of(2026, 8, 20, 12, 6), plan.assignments.first { it.number == 6L }.target)
        assertEquals(LocalDateTime.of(2026, 8, 21, 9, 7), plan.assignments.first { it.number == 7L }.target)
        assertTrue(plan.canApply)
    }

    /** D03: intervalli sovrapposti e invertiti bloccano la conferma. */
    @Test fun d03OverlapAndInverted() {
        val items = (1..12).map { item("$it.JPG") }
        val d = LocalDate.of(2026, 8, 20)
        val overlap = DateRules.plan(items, listOf(rule(1, d, LocalTime.NOON, 3, 6), rule(2, d, LocalTime.NOON, 6, 12)), false, zone, null)
        assertTrue(overlap.issues.any { it is RuleIssue.Overlap })
        assertFalse(overlap.canApply)
        val inverted = DateRules.plan(items, listOf(rule(1, d, LocalTime.NOON, 9, 3)), false, zone, null)
        assertTrue(inverted.issues.any { it is RuleIssue.Inverted })
        assertFalse(inverted.canApply)
    }

    /** D04: 008 e 8 sono lo stesso numero (duplicato visibile). */
    @Test fun d04DecimalAndDuplicates() {
        val items = listOf(item("008.JPG"), item("8.MOV"), item("11.JPG"))
        val plan = DateRules.plan(items, listOf(rule(1, LocalDate.of(2026, 1, 1), LocalTime.of(10, 0), 1, 10)), false, zone, null)
        assertEquals(2, plan.assignments.size)
        assertTrue(plan.assignments.all { it.target == LocalDateTime.of(2026, 1, 1, 10, 8) && DateWarning.DUPLICATE_NUMBER in it.warnings })
    }

    /** ALL: tutti i file con la prima riga, un minuto per numero. */
    @Test fun allMode() {
        val ok = DateRules.plan((1..5).map { item("$it.JPG") }, listOf(rule(1, LocalDate.of(2026, 8, 20), LocalTime.of(9, 0), null, null)), true, zone, null)
        assertEquals(5, ok.assignments.size)
        assertTrue(ok.canApply)
        assertFalse(ok.byPosition)
    }

    /** Basta un nome non numerico: tutti i file, un minuto per posizione (prima i numeri, poi i nomi), senza intervalli. */
    @Test fun withoutNumericNamesThePositionCounts() {
        val items = listOf("IMG_10.JPG", "IMG_9.JPG", "7.JPG", "7.MOV", "99999999999999999999.JPG").map(::item)
        val plan = DateRules.plan(items, listOf(rule(1, LocalDate.of(2026, 8, 20), LocalTime.of(9, 0), null, null)), false, zone, null)
        assertTrue(plan.byPosition && plan.canApply)
        assertEquals(listOf("7.JPG", "7.MOV", "99999999999999999999.JPG", "IMG_9.JPG", "IMG_10.JPG"), plan.assignments.map { it.item.fileName })
        assertEquals((1..5).map { LocalDateTime.of(2026, 8, 20, 9, it) }, plan.assignments.map { it.target })
        assertTrue(plan.assignments.all { it.warnings.isEmpty() })
    }

    /** D05: ora inesistente (ora legale) bloccante; ora ripetuta richiede una scelta esplicita. */
    @Test fun d05DaylightSaving() {
        val gap = DateRules.plan(listOf(item("30.JPG")), listOf(rule(1, LocalDate.of(2026, 3, 29), LocalTime.of(2, 0), 1, 100)), false, zone, null)
        assertTrue(gap.hasGap)
        assertFalse(gap.canApply)
        val overlapRules = listOf(rule(1, LocalDate.of(2026, 10, 25), LocalTime.of(2, 0), 1, 100))
        val pending = DateRules.plan(listOf(item("30.JPG")), overlapRules, false, zone, null)
        assertTrue(pending.needsOverlapChoice)
        assertFalse(pending.canApply)
        val chosen = DateRules.plan(listOf(item("30.JPG")), overlapRules, false, zone, OverlapChoice.LATER_OFFSET)
        assertTrue(chosen.canApply)
        assertEquals(java.time.ZoneOffset.ofHours(1), chosen.assignments.single().offset)
    }
}

class CompressionTest {
    /** V01: Medium predefinito, Slow alternativo, CRF fisso 26. */
    @Test fun presetsAndProfile() {
        assertEquals(CompressionPreset.MEDIUM, CompressionPreset.DEFAULT)
        assertEquals(listOf("medium", "slow"), CompressionPreset.entries.map { it.toolValue })
        assertEquals(26, CompressionProfile.CRF)
    }

    /** V02: copie numerate, mai sovrascritte. */
    @Test fun outputNames() {
        assertEquals("Vacanze_compressed.mov", OutputNamePolicy.candidate("Vacanze.MOV", 1))
        assertEquals("Vacanze_compressed_2.mov", OutputNamePolicy.candidate("Vacanze.MOV", 2))
        val taken = setOf("Vacanze_compressed.mov", "Vacanze_compressed_2.mov")
        assertEquals("Vacanze_compressed_3.mov", OutputNamePolicy.firstFree("Vacanze.MOV") { it in taken }.first)
        assertTrue(OutputNamePolicy.isCompressedCopyName("Vacanze_compressed_2.mov"))
        assertFalse(OutputNamePolicy.isCompressedCopyName("Vacanze.mov"))
    }

    /** V04: campione §6.4 — S 1,20 GB, D 520 s, P 332,8 s, T 192 s. */
    @Test fun progressSample() {
        val r = ProgressMath.fraction(520.0, 332.8)!!
        assertEquals(64, ProgressMath.completedPercent(r))
        assertEquals(36, ProgressMath.remainingPercent(r))
        assertEquals(432L, ProgressMath.remainingInputBytes(1_200_000_000, r) / 1_000_000)
        assertEquals(108L, ProgressMath.remainingSeconds(192.0, r)!!.roundToLong()) // 00:01:48
    }

    @Test fun progressEdgeCases() {
        assertNull(ProgressMath.fraction(null, 10.0))
        assertNull(ProgressMath.fraction(0.0, 10.0))
        assertTrue(ProgressMath.fraction(10.0, 50.0)!! < 1.0) // 100% solo dopo la pubblicazione
        val t = ProcessedTimeTracker()
        assertTrue(t.offer(5.0)); assertFalse(t.offer(3.0)); assertFalse(t.offer(Double.NaN)); assertFalse(t.offer(null))
        assertEquals(5.0, t.maxSeconds)
    }

    @Test fun namesAreShownLikeInFinder() {
        assertEquals("2025/04/15 Mare", Path.of("/Foto", "2025:04:15 Mare").shownName)
        assertEquals("15/04 Mare.jpg", "15:04 Mare.jpg".asShown())
    }
}
