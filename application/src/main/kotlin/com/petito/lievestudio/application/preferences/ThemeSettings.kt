package com.petito.lievestudio.application.preferences

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.loc
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.PreferencesStore
import com.petito.lievestudio.application.port.ThemePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tema esplicito dell'utente. Letto prima del primo disegno; se il salvataggio fallisce la
 * scelta resta in memoria e l'errore viene restituito per l'avviso.
 */
class ThemeSettings(private val store: PreferencesStore) {
    private val _theme = MutableStateFlow(runCatching { store.readTheme() }.getOrNull())
    val theme: StateFlow<ThemePreference?> = _theme.asStateFlow()

    fun set(theme: ThemePreference): Result<Unit> {
        _theme.value = theme
        return store.writeTheme(theme)
    }
}

/** Lingua dell'interfaccia: italiano finché l'utente non sceglie altro. Stesse regole di [ThemeSettings]. */
class LanguageSettings(private val store: PreferencesStore) {
    private val _language = MutableStateFlow(runCatching { store.readLanguage() }.getOrNull() ?: Language.DEFAULT)
    val language: StateFlow<Language> = _language.asStateFlow()

    fun set(language: Language): Result<Unit> {
        _language.value = language
        return store.writeLanguage(language)
    }
}

/**
 * Coda limitata della diagnostica: conserva le righe di testata e gli ultimi [tailBytes]
 * byte, come Lieve (64 KiB per flusso).
 */
class DiagnosticBuffer(private val headLines: Int = 12, private val tailBytes: Int = 64 * 1024) {
    private val head = ArrayList<Localized>()
    private val tail = ArrayDeque<Localized>()
    private var tailSize = 0
    private var dropped = 0L

    fun append(line: String) = append(raw(line))

    @Synchronized
    fun append(line: Localized) {
        if (head.size < headLines) {
            head += line
            return
        }
        tail.addLast(line)
        tailSize += line.it.length + 1
        while (tailSize > tailBytes && tail.isNotEmpty()) {
            tailSize -= tail.removeFirst().it.length + 1
            dropped++
        }
    }

    @Synchronized
    fun clear() {
        head.clear(); tail.clear(); tailSize = 0; dropped = 0
    }

    @Synchronized
    fun text(): Localized = Localized.of { l ->
        buildString {
            head.forEach { appendLine(it[l]) }
            if (dropped > 0) appendLine(loc("… $dropped righe omesse …", "… $dropped lines omitted …")[l])
            tail.forEach { appendLine(it[l]) }
        }
    }
}

class CopyOperationLog(private val clipboard: ClipboardPort) {
    operator fun invoke(text: String) = clipboard.copy(text)
}
