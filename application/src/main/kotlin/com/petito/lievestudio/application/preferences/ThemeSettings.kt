package com.petito.lievestudio.application.preferences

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

/**
 * Coda limitata della diagnostica: conserva le righe di testata e gli ultimi [tailBytes]
 * byte, come Lieve (64 KiB per flusso).
 */
class DiagnosticBuffer(private val headLines: Int = 12, private val tailBytes: Int = 64 * 1024) {
    private val head = ArrayList<String>()
    private val tail = ArrayDeque<String>()
    private var tailSize = 0
    private var dropped = 0L

    @Synchronized
    fun append(line: String) {
        if (head.size < headLines) {
            head += line
            return
        }
        tail.addLast(line)
        tailSize += line.length + 1
        while (tailSize > tailBytes && tail.isNotEmpty()) {
            tailSize -= tail.removeFirst().length + 1
            dropped++
        }
    }

    @Synchronized
    fun clear() {
        head.clear(); tail.clear(); tailSize = 0; dropped = 0
    }

    @Synchronized
    fun text(): String = buildString {
        head.forEach { appendLine(it) }
        if (dropped > 0) appendLine("… $dropped righe omesse …")
        tail.forEach { appendLine(it) }
    }
}

class CopyOperationLog(private val clipboard: ClipboardPort) {
    operator fun invoke(text: String) = clipboard.copy(text)
}
