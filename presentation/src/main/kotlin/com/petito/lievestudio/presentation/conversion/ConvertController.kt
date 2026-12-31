package com.petito.lievestudio.presentation.conversion

import com.petito.lievestudio.application.conversion.ConversionListener
import com.petito.lievestudio.application.conversion.ConvertFiles
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.domain.conversion.ConversionRules
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.asShown
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.joinLocalized
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MediaRowUi
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.ProgressUi
import com.petito.lievestudio.presentation.common.RowResultUi
import com.petito.lievestudio.presentation.common.SafeCanceller
import com.petito.lievestudio.presentation.common.SummaryUi
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ConvertUiState(
    val hasFolder: Boolean = false,
    val rows: List<MediaRowUi> = emptyList(),
    val allFiles: Boolean = false,
    val editable: Boolean = false,
    val selectedCount: Int = 0,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val progress: ProgressUi? = null,
    val summary: SummaryUi? = null,
    /** Ogni riga è "Già corretto". */
    val allCorrect: Boolean = false,
) {
    /** Sotto la tabella: l'esito dell'ultima conversione o, se non c'è nulla da convertire, lo dice. */
    val status: SummaryUi?
        get() = summary ?: if (allCorrect) SummaryUi(Res.string.convert_all_correct.text(), MessageKind.SUCCESS) else null
    val pending: Boolean get() = selectedCount > 0
    val canConvert: Boolean get() = selectedCount > 0 && !running
    val convertLabel: Localized get() = Res.string.convert_files.text(Format.files(selectedCount))
}

/** Esito legato al file che lo ha prodotto: la data di modifica resta quella dell'originale. */
private data class FileResult(val format: Localized, val ui: RowResultUi, val modified: Long)

/** Convertire: foto in JPG e video in MP4, solo i file selezionati in tabella, uno alla volta. */
class ConvertController(
    private val session: FolderSession,
    private val convertFiles: ConvertFiles,
    dispatchers: AppDispatchers,
) : SafeCanceller {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(ConvertUiState())
    val state: StateFlow<ConvertUiState> = _state.asStateFlow()

    private val _pending = MutableStateFlow(false)
    /** true con file selezionati: gli altri tab restano bloccati. */
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private var snapshot: FolderSnapshot? = null
    private var selected: Set<MediaId> = emptySet()
    /** Per nome: il file convertito è un file nuovo sul disco. */
    private var results: Map<String, FileResult> = emptyMap()
    /** File in conversione in questo momento: uno alla volta. */
    private var current: MediaId? = null
    private var job: Job? = null

    init {
        scope.launch {
            session.state.collect { s ->
                val snap = s.snapshot
                if (snap?.sessionId != snapshot?.sessionId || snap?.revision != snapshot?.revision) onSnapshot(snap)
            }
        }
    }

    private fun onSnapshot(snap: FolderSnapshot?) {
        if (snap?.sessionId != snapshot?.sessionId) {
            job?.cancel()
            selected = emptySet()
            results = emptyMap()
            _state.update { it.copy(summary = null) }
        }
        snapshot = snap
        publish()
    }

    // ------------------------------------------------------------ Scelte

    fun toggleFile(id: MediaId) = edit { selected = if (id in selected) selected - id else selected + id }

    fun setAll(all: Boolean) = edit { selected = if (all) convertible().map { it.id }.toSet() else emptySet() }

    /** "Annulla modifiche": toglie la selezione. I file già convertiti restano tali. */
    fun discardChanges() = edit { selected = emptySet() }

    private fun edit(change: () -> Unit) {
        if (_state.value.running) return
        change()
        publish()
    }

    private fun convertible(): List<MediaItem> = snapshot?.items.orEmpty().filter { ConversionRules.targetExtension(it) != null }

    private fun format(item: MediaItem): Localized = raw(item.realFormat ?: item.extension.orEmpty().uppercase())

    private fun publish() {
        val snap = snapshot
        val available = convertible()
        // Un file scomparso dalla cartella non resta selezionato.
        if (!_state.value.running) selected = available.map { it.id }.filter { it in selected }.toSet()
        _pending.value = selected.isNotEmpty()
        _state.update { state ->
            state.copy(
                hasFolder = snap != null,
                rows = snap?.items.orEmpty().map { item ->
                    val target = ConversionRules.targetExtension(item)
                    val result = results[item.fileName]?.takeIf { it.modified == item.modifiedAt.epochSecond }
                    MediaRowUi(
                        id = item.id,
                        fileName = item.fileName.asShown(),
                        path = snap!!.pathOf(item),
                        kind = item.kind,
                        thumbnailKey = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}",
                        current = result?.format ?: format(item),
                        currentWarning = item.realFormat != null,
                        result = result?.ui ?: RowResultUi.RUNNING.takeIf { item.id == current }
                            ?: if (target == null) {
                                val note = if (item.realFormat != null) Res.string.convert_not_supported else Res.string.convert_not_needed
                                RowResultUi(note.text(), RowResultUi.Kind.NOTE)
                            }
                            else RowResultUi(raw(target.uppercase()), RowResultUi.Kind.NOTE),
                        checked = item.id in selected,
                        checkable = target != null && !state.running,
                    )
                },
                allFiles = available.isNotEmpty() && available.all { it.id in selected },
                editable = available.isNotEmpty() && !state.running,
                selectedCount = selected.size,
                allCorrect = !snap?.items.isNullOrEmpty() && available.isEmpty() && snap!!.items.all { it.realFormat == null && it.fileName !in results },
            )
        }
    }

    // ------------------------------------------------------------ Conversione

    fun start() {
        val snap = snapshot ?: return
        if (!_state.value.canConvert) return
        val items = convertible().filter { it.id in selected }
        var done = 0
        var failed = 0
        results = results - items.map { it.fileName }.toSet()
        _state.update { it.copy(running = true, cancelling = false, summary = null) }
        publish()

        val listener = object : ConversionListener {
            private var title: Localized = Localized.EMPTY

            override fun onFile(index: Int, item: MediaItem) {
                title = Res.string.convert_running.text(index + 1, items.size, item.fileName.asShown())
                show(0.0, title)
                current = item.id
                publish()
            }

            override fun onProgress(fraction: Double) = show(fraction, title + "  ·  ${Format.percent(fraction * 100)}")

            private fun show(fraction: Double, text: Localized) =
                _state.update { it.copy(progress = ProgressUi(text, ((done + failed + fraction) / items.size).toFloat())) }

            override fun onResult(item: MediaItem, newName: String, error: Localized?) {
                current = null
                val result = if (error == null) {
                    done++
                    RowResultUi(raw(newName.substringAfterLast('.').uppercase()), RowResultUi.Kind.DONE)
                } else {
                    failed++
                    RowResultUi(error, RowResultUi.Kind.FAILED)
                }
                // Alla fine la tabella si aggiorna con i nomi nuovi: fino ad allora vale quello vecchio.
                val names = if (error == null) listOf(item.fileName, newName) else listOf(item.fileName)
                results = results + names.associateWith { FileResult(format(item), result, item.modifiedAt.epochSecond) }
                publish()
            }
        }
        job = scope.launch {
            var cancelled = false
            var busy = false
            try {
                convertFiles(snap, items, listener)
            } catch (e: CancellationException) {
                cancelled = true
            } catch (e: OperationBusyException) {
                busy = true
            }
            current = null
            // La cartella è già stata riletta: l'esito si mostra subito sui file nuovi, senza attendere la notifica.
            session.currentSnapshot?.let { if (it.sessionId == snap.sessionId && it.revision != snapshot?.revision) onSnapshot(it) }
            if (snapshot?.sessionId == snap.sessionId) {
                val summary = if (busy) SummaryUi(Res.string.error_operation_in_progress.text(), MessageKind.WARNING) else summary(done, failed, cancelled)
                _state.update { it.copy(summary = summary) }
            }
            _state.update { it.copy(running = false, cancelling = false, progress = null) }
            if (!busy) selected = emptySet()
            publish()
        }
    }

    private fun summary(done: Int, failed: Int, cancelled: Boolean): SummaryUi {
        val parts = buildList {
            if (cancelled) add(Res.string.convert_cancelled.text())
            if (done == 1) add(Res.string.convert_done_one.text())
            if (done > 1) add(Res.string.convert_done_other.text(done))
            if (failed > 0) add(Res.string.compress_failed_count.text(Format.files(failed)))
        }
        val kind = when {
            failed > 0 -> MessageKind.ERROR
            cancelled -> MessageKind.INFO
            else -> MessageKind.SUCCESS
        }
        return SummaryUi(parts.joinLocalized("  ·  "), kind)
    }

    fun cancel() {
        if (!_state.value.running) return
        _state.update { it.copy(cancelling = true) }
        job?.cancel()
    }

    override fun cancelSafely() = cancel()

    fun close() = scope.cancel()
}
