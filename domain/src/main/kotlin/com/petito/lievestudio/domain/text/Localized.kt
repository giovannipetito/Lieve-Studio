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
interface Localized {
    operator fun get(language: Language): String

    val it: String get() = this[Language.IT]
    val en: String get() = this[Language.EN]

    operator fun plus(other: Localized): Localized = of { this[it] + other[it] }
    operator fun plus(other: String): Localized = of { this[it] + other }

    fun isBlank(): Boolean = it.isBlank() && en.isBlank()
    fun isNotBlank(): Boolean = !isBlank()

    companion object {
        val EMPTY: Localized get() = ComputedText("", "")

        /** Testo calcolato una volta per lingua (numeri, unità, elenchi). */
        fun of(build: (Language) -> String): Localized = ComputedText(build(Language.IT), build(Language.EN))
    }
}

private data class ComputedText(override val it: String, override val en: String) : Localized {
    override fun get(language: Language): String = when (language) {
        Language.IT -> it
        Language.EN -> en
    }
}

/** Testo uguale in ogni lingua: nomi di file, percorsi, messaggi degli strumenti esterni. */
fun raw(text: String): Localized = Localized.of { text }

fun List<Localized>.joinLocalized(separator: String): Localized =
    Localized.of { l -> joinToString(separator) { it[l] } }

/** Errore che porta con sé il testo per l'utente nelle due lingue. */
interface LocalizedError {
    val text: Localized
}

/** Testo per l'utente di un errore: quello tradotto se esiste, altrimenti il messaggio di sistema. */
fun Throwable.localizedText(): Localized? = (this as? LocalizedError)?.text ?: message?.let(::raw)
