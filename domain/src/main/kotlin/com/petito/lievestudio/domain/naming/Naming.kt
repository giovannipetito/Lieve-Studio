package com.petito.lievestudio.domain.naming

import java.text.Normalizer

/** Nome scomposto sull'ultima estensione: "Vacanze.2026.MOV" → ("Vacanze.2026", "MOV"). */
data class FileNameParts(val base: String, val extension: String?) {
    fun withBase(newBase: String): String = if (extension == null) newBase else "$newBase.$extension"

    companion object {
        fun of(fileName: String): FileNameParts {
            val dot = fileName.lastIndexOf('.')
            return if (dot <= 0 || dot == fileName.length - 1) {
                FileNameParts(fileName, null)
            } else {
                FileNameParts(fileName.substring(0, dot), fileName.substring(dot + 1))
            }
        }
    }
}

/**
 * Confronto naturale per blocchi di testo e numeri: IMG_2 precede IMG_10.
 * A parità usa il nome completo originale, così l'ordine è deterministico.
 */
object NaturalOrderComparator : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val ca = chunks(a)
        val cb = chunks(b)
        for (i in 0 until minOf(ca.size, cb.size)) {
            val x = ca[i]
            val y = cb[i]
            val xDigit = x[0].isAsciiDigit()
            val yDigit = y[0].isAsciiDigit()
            val r = when {
                xDigit && yDigit -> compareNumeric(x, y)
                else -> x.compareTo(y, ignoreCase = true)
            }
            if (r != 0) return r
        }
        if (ca.size != cb.size) return ca.size.compareTo(cb.size)
        // Spareggio: prima ignorando le maiuscole, poi il nome esatto.
        val ci = a.compareTo(b, ignoreCase = true)
        return if (ci != 0) ci else a.compareTo(b)
    }

    private fun compareNumeric(x: String, y: String): Int {
        val tx = x.trimStart('0')
        val ty = y.trimStart('0')
        if (tx.length != ty.length) return tx.length.compareTo(ty.length)
        val r = tx.compareTo(ty)
        // 8 e 008 hanno lo stesso valore: meno zeri iniziali prima.
        return if (r != 0) r else x.length.compareTo(y.length)
    }

    private fun chunks(s: String): List<String> {
        if (s.isEmpty()) return listOf("")
        val out = ArrayList<String>()
        var start = 0
        for (i in 1..s.length) {
            if (i == s.length || s[i].isAsciiDigit() != s[i - 1].isAsciiDigit()) {
                out += s.substring(start, i)
                start = i
            }
        }
        return out
    }
}

fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

/**
 * Chiave di confronto dei nomi sul volume effettivo: normalizzazione Unicode NFC e,
 * per i volumi che non distinguono le maiuscole, confronto case-insensitive.
 */
fun nameKey(name: String, caseInsensitive: Boolean): String {
    val nfc = Normalizer.normalize(name, Normalizer.Form.NFC)
    return if (caseInsensitive) nfc.lowercase() else nfc
}

/**
 * Numero di un nome di file secondo la regola dello script: solo cifre ASCII prima
 * dell'ultima estensione, interpretate in base dieci (anche 008). Nessuna valutazione
 * di espressioni. Restituisce null se il nome non è numerico o fuori dominio.
 */
object NumericName {
    sealed interface Result {
        data class Number(val value: Long) : Result
        data object NotNumeric : Result
        data object OutOfRange : Result
    }

    fun parse(fileName: String): Result {
        val base = FileNameParts.of(fileName).base
        if (base.isEmpty() || !base.all { it.isAsciiDigit() }) return Result.NotNumeric
        val trimmed = base.trimStart('0').ifEmpty { "0" }
        // 10 cifre bastano per qualsiasi data supportata; oltre il valore è fuori dominio.
        if (trimmed.length > 10) return Result.OutOfRange
        return Result.Number(trimmed.toLong())
    }

    fun valueOrNull(fileName: String): Long? = (parse(fileName) as? Result.Number)?.value
}
