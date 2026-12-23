package com.petito.lievestudio.strings

import com.petito.lievestudio.domain.text.Localized

private val PLACEHOLDER = Regex("%%|%(\\d+)\\\$s")

/** Inserisce i valori al posto di %1$s, %2$s…; un valore [Localized] entra nella lingua del testo che lo contiene. */
internal fun format(it: String, en: String, vararg args: Any?): Localized = Localized.of { language ->
    PLACEHOLDER.replace(Localized(it, en)[language]) { m ->
        if (m.value == "%%") return@replace "%"
        when (val arg = args[m.groupValues[1].toInt() - 1]) {
            is Localized -> arg[language]
            else -> arg.toString()
        }
    }
}
