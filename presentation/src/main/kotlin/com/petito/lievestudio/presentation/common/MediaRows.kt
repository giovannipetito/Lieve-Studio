package com.petito.lievestudio.presentation.common

import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.raw
import java.nio.file.Path

/** Ultima colonna di Convertire e Comprimere: mai una stima. */
data class RowResultUi(val text: Localized, val kind: Kind) {
    enum class Kind { NONE, RUNNING, NOTE, DONE, FAILED }

    companion object {
        val NONE = RowResultUi(raw("—"), Kind.NONE)
        /** File in lavorazione: la tabella mostra un indicatore circolare. */
        val RUNNING = RowResultUi(Localized.EMPTY, Kind.RUNNING)
    }
}

/** Riga di Convertire e Comprimere. [current]: formato o dimensione prima del lavoro. */
data class MediaRowUi(
    val id: MediaId,
    val fileName: String,
    val path: Path,
    val kind: MediaKind,
    val thumbnailKey: String,
    val current: Localized,
    /** Il formato vero non corrisponde all'estensione. */
    val currentWarning: Boolean = false,
    val result: RowResultUi,
    val checked: Boolean,
    val checkable: Boolean,
)

/** Avanzamento di un lavoro, uguale in tutti i tab: testo e barra da 0 a 1. */
data class ProgressUi(val text: Localized, val fraction: Float)

/** Esito di un lavoro, al posto dell'avanzamento. */
data class SummaryUi(val text: Localized, val kind: MessageKind)
