package com.petito.lievestudio.application.preferences

import com.petito.lievestudio.domain.text.Language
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
