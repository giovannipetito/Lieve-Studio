package com.petito.lievestudio.strings

import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.Localized
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Riferimento a una voce di strings.xml, con gli eventuali valori per %1$s, %2$s…: il testo si legge
 * dal file solo quando serve, nella lingua richiesta. Così esiti e avvisi già a schermo seguono il cambio lingua.
 */
fun StringResource.text(vararg args: Any?): Localized = ResourceText(this, args.toList())

private data class ResourceText(val resource: StringResource, val args: List<Any?>) : Localized {
    override fun get(language: Language): String {
        // Un testo usato come valore entra nella lingua del testo che lo contiene.
        val values = args.map { if (it is Localized) it[language] else it.toString() }
        return runBlocking { getString(environmentOf(language), resource, *values.toTypedArray()) }
    }
}

private val environments = ConcurrentHashMap<Language, ResourceEnvironment>()

/** L'ambiente delle risorse si ottiene solo dalla lingua di sistema: la si imposta per il tempo di leggerlo, una volta per lingua. */
private fun environmentOf(language: Language): ResourceEnvironment = environments[language] ?: synchronized(environments) {
    environments.getOrPut(language) {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(if (language == Language.EN) Locale.UK else Locale.ITALY)
            getSystemResourceEnvironment()
        } finally {
            Locale.setDefault(previous)
        }
    }
}
