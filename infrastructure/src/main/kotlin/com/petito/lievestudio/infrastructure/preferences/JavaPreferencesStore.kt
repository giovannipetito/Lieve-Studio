package com.petito.lievestudio.infrastructure.preferences

import com.petito.lievestudio.application.port.PreferencesStore
import com.petito.lievestudio.application.port.ThemePreference
import java.util.prefs.Preferences

/**
 * Preferenze JVM per utente (Library/Preferences su Mac, registro HKCU su Windows), fuori
 * dalla cartella dei media. Si salva solo il tema: nessun file, percorso, intervallo o log.
 * Formato versionato; valori illeggibili non bloccano l'avvio.
 */
class JavaPreferencesStore(
    private val node: Preferences = Preferences.userRoot().node("com/petito/lievestudio"),
) : PreferencesStore {

    override fun readTheme(): ThemePreference? = runCatching {
        if (node.getInt(KEY_VERSION, FORMAT_VERSION) > FORMAT_VERSION) return null
        when (node.get(KEY_THEME, null)) {
            "LIGHT" -> ThemePreference.LIGHT
            "DARK" -> ThemePreference.DARK
            else -> null
        }
    }.getOrNull()

    override fun writeTheme(theme: ThemePreference): Result<Unit> = runCatching {
        node.putInt(KEY_VERSION, FORMAT_VERSION)
        node.put(KEY_THEME, theme.name)
        node.flush()
    }

    private companion object {
        const val KEY_VERSION = "format.version"
        const val KEY_THEME = "theme"
        const val FORMAT_VERSION = 1
    }
}
