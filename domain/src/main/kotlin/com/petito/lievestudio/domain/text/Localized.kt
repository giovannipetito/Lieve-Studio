package com.petito.lievestudio.domain.text

/** Lingue dell'interfaccia. L'italiano è la lingua predefinita. */
enum class Language(val nativeName: String) {
    IT("Italiano"),
    EN("English");

    companion object {
        val DEFAULT: Language = IT
    }
}

/**
 * Testo per l'utente in tutte le lingue. Stati ed esiti conservano entrambe le versioni, così il
 * cambio lingua aggiorna subito anche ciò che è già a schermo, senza ripetere operazioni.
 * Non va interpolato direttamente in una stringa: si sceglie prima la lingua con [get].
 */
data class Localized(val it: String, val en: String) {
    operator fun get(language: Language): String = when (language) {
        Language.IT -> it
        Language.EN -> en
    }

    operator fun plus(other: Localized) = Localized(it + other.it, en + other.en)
    operator fun plus(other: String) = Localized(it + other, en + other)

    fun isBlank(): Boolean = it.isBlank() && en.isBlank()
    fun isNotBlank(): Boolean = !isBlank()

    companion object {
        val EMPTY = Localized("", "")

        /** Testo calcolato una volta per lingua (numeri, unità, elenchi). */
        inline fun of(build: (Language) -> String) = Localized(build(Language.IT), build(Language.EN))
    }
}

fun loc(it: String, en: String) = Localized(it, en)

/** Testo uguale in ogni lingua: nomi di file, percorsi, messaggi degli strumenti esterni. */
fun raw(text: String) = Localized(text, text)

fun List<Localized>.joinLocalized(separator: String): Localized =
    Localized.of { l -> joinToString(separator) { it[l] } }

/** Errore che porta con sé il testo per l'utente nelle due lingue. */
interface LocalizedError {
    val text: Localized
}

/** Testo per l'utente di un errore: quello tradotto se esiste, altrimenti il messaggio di sistema. */
fun Throwable.localizedText(): Localized? = (this as? LocalizedError)?.text ?: message?.let(::raw)
