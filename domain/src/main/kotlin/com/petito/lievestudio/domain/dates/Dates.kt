package com.petito.lievestudio.domain.dates

import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.naming.NaturalOrderComparator
import com.petito.lievestudio.domain.naming.NumericName
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@JvmInline
value class RuleId(val value: Long)

/**
 * Riga del modulo già interpretata. I campi null indicano un input mancante o non valido;
 * la presentazione conserva comunque il testo digitato.
 */
data class DateRuleInput(
    val id: RuleId,
    val date: LocalDate?,
    val dateInvalid: Boolean = false,
    val baseTime: LocalTime?,
    val timeInvalid: Boolean = false,
    val from: Long?,
    val fromInvalid: Boolean = false,
    val to: Long?,
    val toInvalid: Boolean = false,
)

enum class RuleField { DATE, TIME, FROM, TO }

sealed interface RuleIssue {
    val ruleId: RuleId
    val blocking: Boolean get() = true

    data class Missing(override val ruleId: RuleId, val field: RuleField) : RuleIssue
    data class Invalid(override val ruleId: RuleId, val field: RuleField) : RuleIssue
    data class Inverted(override val ruleId: RuleId) : RuleIssue
    data class Overlap(override val ruleId: RuleId, val otherRuleId: RuleId, val number: Long) : RuleIssue
    data class NoMatches(override val ruleId: RuleId) : RuleIssue {
        override val blocking: Boolean get() = false
    }
}

enum class DateWarning {
    /** 3.JPG e 3.MOV (o 3 e 003) ricevono lo stesso istante. */
    DUPLICATE_NUMBER,
    /** L'orario cade in un'ora che non esiste per il cambio d'ora. */
    DST_GAP,
    /** L'orario cade in un'ora ripetuta: serve la scelta dell'offset. */
    DST_OVERLAP,
    /** La data calcolata esce dagli anni 1..9999 rappresentabili in EXIF. */
    OUT_OF_RANGE,
}

/** Politica per le ore ripetute al passaggio ora legale → solare. */
enum class OverlapChoice { EARLIER_OFFSET, LATER_OFFSET }

data class DateAssignment(
    val item: MediaItem,
    /** Numero nel nome, oppure posizione in tabella: sono i minuti da aggiungere all'ora. */
    val number: Long,
    val ruleId: RuleId,
    val target: LocalDateTime?,
    val offset: ZoneOffset?,
    val warnings: Set<DateWarning>,
) {
    val blocking: Boolean
        get() = target == null || DateWarning.DST_GAP in warnings || DateWarning.OUT_OF_RANGE in warnings ||
            (DateWarning.DST_OVERLAP in warnings && offset == null)
}

data class DatePlan(
    /** Almeno un file senza nome numerico: vale la posizione in tabella e si aggiornano tutti i file. */
    val byPosition: Boolean,
    val zone: ZoneId,
    val assignments: List<DateAssignment>,
    val issues: List<RuleIssue>,
    val matchCounts: Map<RuleId, Int>,
) {
    val hasBlockingIssues: Boolean get() = issues.any { it.blocking }
    val needsOverlapChoice: Boolean get() = assignments.any { DateWarning.DST_OVERLAP in it.warnings && it.offset == null }
    val hasGap: Boolean get() = assignments.any { DateWarning.DST_GAP in it.warnings }

    val canApply: Boolean
        get() = assignments.isNotEmpty() && !hasBlockingIssues && assignments.none { it.blocking }
}

object DateRules {
    /** Formato EXIF con anno civile `uuuu` (non il week-year `YYYY`). */
    val EXIF_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")

    /**
     * Regola fondamentale: data della riga + ora + numero del file in minuti.
     * Il numero non si azzera all'inizio dell'intervallo; i secondi restano a zero.
     */
    fun effectiveDateTime(date: LocalDate, baseTime: LocalTime, number: Long): LocalDateTime? = try {
        val result = date.atTime(baseTime.withSecond(0).withNano(0)).plusMinutes(number)
        if (result.year in 1..9999) result else null
    } catch (e: DateTimeException) {
        null
    } catch (e: ArithmeticException) {
        null
    }

    fun validate(rules: List<DateRuleInput>, allMode: Boolean): List<RuleIssue> {
        val issues = mutableListOf<RuleIssue>()
        val active = if (allMode) rules.take(1) else rules
        for (rule in active) {
            if (rule.dateInvalid) issues += RuleIssue.Invalid(rule.id, RuleField.DATE)
            else if (rule.date == null) issues += RuleIssue.Missing(rule.id, RuleField.DATE)
            if (rule.timeInvalid) issues += RuleIssue.Invalid(rule.id, RuleField.TIME)
            else if (rule.baseTime == null) issues += RuleIssue.Missing(rule.id, RuleField.TIME)
            if (allMode) continue
            if (rule.fromInvalid || (rule.from != null && rule.from < 0)) issues += RuleIssue.Invalid(rule.id, RuleField.FROM)
            else if (rule.from == null) issues += RuleIssue.Missing(rule.id, RuleField.FROM)
            if (rule.toInvalid || (rule.to != null && rule.to < 0)) issues += RuleIssue.Invalid(rule.id, RuleField.TO)
            else if (rule.to == null) issues += RuleIssue.Missing(rule.id, RuleField.TO)
            if (rule.from != null && rule.to != null && rule.from >= 0 && rule.to >= 0 && rule.from > rule.to) {
                issues += RuleIssue.Inverted(rule.id)
            }
        }
        if (!allMode) {
            // Due righe non possono condividere neppure un estremo, in qualsiasi ordine siano inserite.
            val complete = active.filter { it.from != null && it.to != null && it.from >= 0 && it.from <= it.to }
            for (i in complete.indices) for (j in i + 1 until complete.size) {
                val a = complete[i]
                val b = complete[j]
                val lo = maxOf(a.from!!, b.from!!)
                val hi = minOf(a.to!!, b.to!!)
                if (lo <= hi) {
                    issues += RuleIssue.Overlap(a.id, b.id, lo)
                    issues += RuleIssue.Overlap(b.id, a.id, lo)
                }
            }
        }
        return issues
    }

    fun numberOf(item: MediaItem): Long? = (NumericName.parse(item.fileName) as? NumericName.Result.Number)?.value

    fun byPosition(items: List<MediaItem>): Boolean = items.any { numberOf(it) == null }

    /** Ordine della tabella: per numero, poi per nome i file che non ne hanno uno. */
    fun ordered(items: List<MediaItem>): List<MediaItem> =
        items.map { it to (numberOf(it) ?: Long.MAX_VALUE) }.sortedWith(
            compareBy<Pair<MediaItem, Long>> { it.second }.thenComparing { a, b -> NaturalOrderComparator.compare(a.first.fileName, b.first.fileName) },
        ).map { it.first }

    fun plan(
        items: List<MediaItem>,
        rules: List<DateRuleInput>,
        allMode: Boolean,
        zone: ZoneId,
        overlapChoice: OverlapChoice?,
    ): DatePlan {
        val byPosition = byPosition(items)
        val all = allMode || byPosition
        val issues = validate(rules, all).toMutableList()
        val blockingRows = issues.filter { it.blocking }.map { it.ruleId }.toSet()

        val assignments = mutableListOf<DateAssignment>()
        val matchCounts = HashMap<RuleId, Int>()

        ordered(items).forEachIndexed { index, item ->
            val number = if (byPosition) index + 1L else numberOf(item)!!
            val rule = if (all) {
                rules.firstOrNull()
            } else {
                rules.firstOrNull { r ->
                    r.id !in blockingRows && r.from != null && r.to != null && number in r.from..r.to
                }
            }
            if (rule == null || rule.date == null || rule.baseTime == null || rule.id in blockingRows) {
                return@forEachIndexed
            }
            matchCounts[rule.id] = (matchCounts[rule.id] ?: 0) + 1
            val target = effectiveDateTime(rule.date, rule.baseTime, number)
            val warnings = mutableSetOf<DateWarning>()
            var offset: ZoneOffset? = null
            if (target == null) {
                warnings += DateWarning.OUT_OF_RANGE
            } else {
                val offsets = zone.rules.getValidOffsets(target)
                when (offsets.size) {
                    0 -> warnings += DateWarning.DST_GAP
                    1 -> offset = offsets[0]
                    else -> {
                        warnings += DateWarning.DST_OVERLAP
                        offset = when (overlapChoice) {
                            OverlapChoice.EARLIER_OFFSET -> offsets.maxByOrNull { it.totalSeconds }
                            OverlapChoice.LATER_OFFSET -> offsets.minByOrNull { it.totalSeconds }
                            null -> null
                        }
                    }
                }
            }
            assignments += DateAssignment(item, number, rule.id, target, offset, warnings)
        }

        // Numeri duplicati: 3.JPG e 3.MOV, oppure 3 e 003. Conteggio per file, non per numeri.
        val duplicates = assignments.groupBy { it.number }.filterValues { it.size > 1 }.keys
        val withDuplicates = assignments.map {
            if (it.number in duplicates) it.copy(warnings = it.warnings + DateWarning.DUPLICATE_NUMBER) else it
        }

        if (!all) {
            rules.filter { it.id !in blockingRows && (matchCounts[it.id] ?: 0) == 0 }
                .forEach { issues += RuleIssue.NoMatches(it.id) }
        }
        return DatePlan(byPosition, zone, withDuplicates, issues, matchCounts)
    }
}
