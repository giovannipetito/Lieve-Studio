package com.petito.lievestudio.domain.compression

import com.petito.lievestudio.domain.naming.FileNameParts
import kotlin.math.floor

/**
 * Preset ammessi. È l'unico parametro variabile della codifica (§6.2):
 * Medium a sinistra e preselezionato, Slow a destra.
 */
enum class CompressionPreset(val toolValue: String, val label: String) {
    MEDIUM("medium", "Medium"),
    SLOW("slow", "Slow");

    companion object {
        val DEFAULT = MEDIUM
    }
}

/** Profilo di codifica fisso: HEVC software, CRF 26, AAC stereo 160k. */
object CompressionProfile {
    const val CRF: Int = 26
    const val CODEC_LABEL: String = "HEVC"
    const val AUDIO_BITRATE: String = "160k"
    const val AUDIO_CHANNELS: Int = 2
}

/** L'originale si sostituisce solo se il risparmio è reale. */
object CompressionRules {
    const val MIN_SAVINGS_PERCENT: Double = 10.0

    /** HEIC/HEIF è già compresso in modo efficiente: ricomprimerlo farebbe solo perdere qualità. */
    fun alreadyEfficient(extension: String?): Boolean = extension?.lowercase() in setOf("heic", "heif")
}

/**
 * Unica politica per i nomi di output: nome senza ultima estensione + `_compressed` +
 * estensione in minuscolo; se occupato `_compressed_2`, `_compressed_3`...
 */
object OutputNamePolicy {
    private val compressedRegex = Regex(".+_compressed(_[0-9]+)?\\.[^.]+$")

    fun candidate(sourceName: String, attempt: Int): String {
        require(attempt >= 1)
        val parts = FileNameParts.of(sourceName)
        val ext = parts.extension?.lowercase()
        val suffix = if (attempt == 1) "_compressed" else "_compressed_$attempt"
        return parts.base + suffix + if (ext != null) ".$ext" else ""
    }

    fun firstFree(sourceName: String, startAttempt: Int = 1, isTaken: (String) -> Boolean): Pair<String, Int> {
        var attempt = startAttempt
        while (true) {
            val name = candidate(sourceName, attempt)
            if (!isTaken(name)) return name to attempt
            attempt++
        }
    }

    fun isCompressedCopyName(name: String): Boolean = compressedRegex.matches(name)
}

/**
 * Calcoli puri dell'avanzamento (§6.4).
 * D = durata in secondi, P = secondi elaborati, T = secondi trascorsi, S = byte iniziali.
 */
object ProgressMath {
    fun fraction(durationSeconds: Double?, processedSeconds: Double): Double? {
        if (durationSeconds == null || !durationSeconds.isFinite() || durationSeconds <= 0.0) return null
        if (!processedSeconds.isFinite()) return 0.0
        return (processedSeconds / durationSeconds).coerceIn(0.0, 0.999)
    }

    fun completedPercent(r: Double): Int = floor(100.0 * r + 1e-9).toInt().coerceIn(0, 100)

    fun remainingPercent(r: Double): Int = 100 - completedPercent(r)

    /** null finché r è zero: l'interfaccia mostra "—". */
    fun remainingSeconds(elapsedSeconds: Double, r: Double): Double? =
        if (r <= 0.0 || !elapsedSeconds.isFinite()) null else elapsedSeconds * (1 - r) / r

    fun remainingInputBytes(sizeBytes: Long, r: Double): Long = (sizeBytes * (1 - r)).toLong()

    /** Positivo = risparmio; negativo = file più grande. */
    fun savingsPercent(sizeBytes: Long, finalBytes: Long): Double? =
        if (sizeBytes > 0) 100.0 * (sizeBytes - finalBytes) / sizeBytes else null
}

/**
 * Tiene l'ultimo massimo valido del tempo elaborato, ignorando N/A, valori non finiti,
 * negativi o regressivi.
 */
class ProcessedTimeTracker {
    var maxSeconds: Double = 0.0
        private set

    fun offer(seconds: Double?): Boolean {
        if (seconds == null || !seconds.isFinite() || seconds < 0.0) return false
        if (seconds < maxSeconds) return false
        maxSeconds = seconds
        return true
    }
}
