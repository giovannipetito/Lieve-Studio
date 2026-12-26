package com.petito.lievestudio.presentation.compression

import com.petito.lievestudio.application.compression.CompressFiles
import com.petito.lievestudio.application.compression.CompressionListener
import com.petito.lievestudio.application.compression.CompressionOutcome
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.preferences.DiagnosticBuffer
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.CompressionRules
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.joinLocalized
import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.SafeCanceller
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
import java.nio.file.Path

/** Contenuto della colonna "Nuova dimensione": mai una stima. */
data class CompressResultUi(val text: Localized, val kind: Kind) {
    enum class Kind { NONE, NOTE, DONE, FAILED }

    companion object {
        val NONE = CompressResultUi(raw("—"), Kind.NONE)
    }
}

data class CompressRowUi(
    val id: MediaId,
    val fileName: String,
    val path: Path,
    val kind: MediaKind,
    val thumbnailKey: String,
    val size: Localized,
    val result: CompressResultUi,
    val checked: Boolean,
    val checkable: Boolean,
)

data class CompressProgressUi(val text: Localized, val fraction: Float)

data class CompressSummaryUi(val text: Localized, val kind: MessageKind)

data class CompressUiState(
    val hasFolder: Boolean = false,
    val rows: List<CompressRowUi> = emptyList(),
    val allFiles: Boolean = false,
    val editable: Boolean = false,
    val preset: CompressionPreset = CompressionPreset.DEFAULT,
    val hasVideos: Boolean = false,
    val pending: Boolean = false,
    val selectedCount: Int = 0,
    val running: Boolean = false,
    val cancelling: Boolean = false,
    val progress: CompressProgressUi? = null,
    val summary: CompressSummaryUi? = null,
    val hasLog: Boolean = false,
) {
    val canCompress: Boolean get() = selectedCount > 0 && !running
    val compressLabel: Localized get() = Res.string.compress_files.text(Format.files(selectedCount))
}

/** Esito legato al file che lo ha prodotto: se il file cambia, l'esito non vale più. */
private data class FileResult(val ui: CompressResultUi, val originalBytes: Long, val currentBytes: Long)

/** Comprimere: foto e video selezionati in tabella, uno alla volta; il file compresso sostituisce l'originale. */
class CompressController(
    private val session: FolderSession,
    private val compressFiles: CompressFiles,
    private val clipboard: ClipboardPort,
    private val messages: MessageCenter,
    dispatchers: AppDispatchers,
) : SafeCanceller {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(CompressUiState())
    val state: StateFlow<CompressUiState> = _state.asStateFlow()

    private val _pending = MutableStateFlow(false)
    /** true con file selezionati o velocità cambiata: gli altri tab restano bloccati. */
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    private var snapshot: FolderSnapshot? = null
    private var selected: Set<MediaId> = emptySet()
    private var preset = CompressionPreset.DEFAULT
    /** Per nome: il file compresso è un file nuovo sul disco, con lo stesso nome. */
    private var results: Map<String, FileResult> = emptyMap()
    private var job: Job? = null
    private val log = DiagnosticBuffer()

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
            resetChoices()
            results = emptyMap()
            log.clear()
            _state.update { it.copy(summary = null, hasLog = false) }
        }
        snapshot = snap
        publish()
    }

    // ------------------------------------------------------------ Scelte

    fun toggleFile(id: MediaId) = edit { selected = if (id in selected) selected - id else selected + id }

    fun setAll(all: Boolean) = edit { selected = if (all) compressible().map { it.id }.toSet() else emptySet() }

    fun setPreset(value: CompressionPreset) = edit { preset = value }

    /** "Annulla modifiche": selezione e velocità tornano ai valori iniziali. I file già compressi restano tali. */
    fun discardChanges() = edit(::resetChoices)

    private fun edit(change: () -> Unit) {
        if (_state.value.running) return
        change()
        publish()
    }

    private fun resetChoices() {
        selected = emptySet()
        preset = CompressionPreset.DEFAULT
    }

    /** Motivo per cui un file non si comprime, mostrato al posto della nuova dimensione. */
    private fun note(item: MediaItem): Localized? = when {
        item.isCompressedCopy -> Res.string.compressed_copy.text()
        CompressionRules.alreadyEfficient(item.extension) -> Res.string.compress_already_optimized.text()
        else -> null
    }

    private fun result(item: MediaItem): FileResult? = results[item.fileName]?.takeIf { it.currentBytes == item.sizeBytes }

    /** Un file appena compresso non si seleziona di nuovo: ogni passaggio in più toglierebbe qualità. */
    private fun canCompress(item: MediaItem): Boolean = note(item) == null && result(item)?.ui?.kind != CompressResultUi.Kind.DONE

    private fun compressible(): List<MediaItem> = snapshot?.items.orEmpty().filter(::canCompress)

    private fun publish() {
        val snap = snapshot
        val available = compressible()
        // Un file scomparso dalla cartella non resta selezionato.
        if (!_state.value.running) selected = available.map { it.id }.filter { it in selected }.toSet()
        _pending.value = selected.isNotEmpty() || preset != CompressionPreset.DEFAULT
        _state.update { state ->
            state.copy(
                hasFolder = snap != null,
                rows = snap?.items.orEmpty().map { item ->
                    val result = result(item)
                    CompressRowUi(
                        id = item.id,
                        fileName = item.fileName,
                        path = snap!!.pathOf(item),
                        kind = item.kind,
                        thumbnailKey = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}",
                        size = Format.bytes(result?.originalBytes ?: item.sizeBytes),
                        result = note(item)?.let { CompressResultUi(it, CompressResultUi.Kind.NOTE) } ?: result?.ui ?: CompressResultUi.NONE,
                        checked = item.id in selected,
                        checkable = canCompress(item) && !state.running,
                    )
                },
                allFiles = available.isNotEmpty() && available.all { it.id in selected },
                editable = available.isNotEmpty() && !state.running,
                preset = preset,
                hasVideos = available.any { it.kind == MediaKind.VIDEO },
                pending = _pending.value,
                selectedCount = selected.size,
            )
        }
    }

    // ------------------------------------------------------------ Compressione

    fun start() {
        val snap = snapshot ?: return
        if (!_state.value.canCompress) return
        val items = snap.items.filter { it.id in selected }
        val outcomes = mutableListOf<CompressionOutcome>()
        log.clear()
        results = results - items.map { it.fileName }.toSet()
        _state.update { it.copy(running = true, cancelling = false, summary = null, hasLog = false) }
        publish()

        val listener = object : CompressionListener {
            private var title: Localized = Localized.EMPTY

            override fun onFile(index: Int, item: MediaItem) {
                title = Res.string.compress_running.text(index + 1, items.size, item.fileName)
                if (index > 0) log.append("")
                log.append("[${index + 1}/${items.size}] ${snap.folderName}/${item.fileName}")
                show(0.0, title)
            }

            override fun onProgress(fraction: Double, remainingSeconds: Double?) {
                val left = remainingSeconds?.let { "  ·  ≈ " + Format.duration(it) }.orEmpty()
                show(fraction, title + "  ·  ${Format.percent(fraction * 100)}$left")
            }

            private fun show(fraction: Double, text: Localized) =
                _state.update { it.copy(progress = CompressProgressUi(text, ((outcomes.size + fraction) / items.size).toFloat())) }

            override fun onLog(line: Localized) = log.append(line)

            override fun onResult(item: MediaItem, outcome: CompressionOutcome) {
                outcomes += outcome
                val result = resultUi(outcome)
                log.append(raw("→ ") + result.text)
                (outcome as? CompressionOutcome.Failed)?.detail?.let(log::append)
                val bytes = (outcome as? CompressionOutcome.Success)?.outputBytes ?: item.sizeBytes
                results = results + (item.fileName to FileResult(result, item.sizeBytes, bytes))
                publish()
            }
        }
        job = scope.launch {
            var cancelled = false
            var busy = false
            try {
                compressFiles(snap, items, preset, listener)
            } catch (e: CancellationException) {
                cancelled = true
                log.append(Res.string.compress_log_cancelled.text())
            } catch (e: OperationBusyException) {
                busy = true
            }
            if (snapshot?.sessionId == snap.sessionId) {
                val summary = if (busy) CompressSummaryUi(Res.string.error_operation_in_progress.text(), MessageKind.WARNING) else summary(outcomes, cancelled)
                _state.update { it.copy(summary = summary, hasLog = !busy) }
            }
            _state.update { it.copy(running = false, cancelling = false, progress = null) }
            if (!busy) resetChoices()
            publish()
        }
    }

    private fun resultUi(outcome: CompressionOutcome): CompressResultUi = when (outcome) {
        is CompressionOutcome.Success -> CompressResultUi(
            Format.bytes(outcome.outputBytes) + "  ${change(outcome.savingsPercent)}", CompressResultUi.Kind.DONE,
        )
        CompressionOutcome.AlreadyOptimized -> CompressResultUi(Res.string.compress_already_optimized.text(), CompressResultUi.Kind.NOTE)
        is CompressionOutcome.Failed -> CompressResultUi(outcome.message, CompressResultUi.Kind.FAILED)
    }

    /** "−63%" quando il file è più piccolo, "+5%" quando è più grande. */
    private fun change(savings: Double): String = if (savings >= 0) "−${Format.percent(savings)}" else "+${Format.percent(-savings)}"

    private fun summary(outcomes: List<CompressionOutcome>, cancelled: Boolean): CompressSummaryUi {
        val done = outcomes.filterIsInstance<CompressionOutcome.Success>()
        val optimized = outcomes.count { it is CompressionOutcome.AlreadyOptimized }
        val failed = outcomes.count { it is CompressionOutcome.Failed }
        val saved = done.sumOf { it.sourceBytes - it.outputBytes }
        val parts = buildList {
            if (cancelled) add(Res.string.compress_cancelled.text())
            if (done.size == 1) add(Res.string.compress_done_one.text())
            if (done.size > 1) add(Res.string.compress_done_other.text(done.size))
            if (saved > 0) add(Res.string.compress_saved.text(Format.bytes(saved)))
            if (optimized > 0) add(Res.string.compress_optimized_count.text(Format.files(optimized)))
            if (failed > 0) add(Res.string.compress_failed_count.text(Format.files(failed)))
        }
        val kind = when {
            failed > 0 -> MessageKind.ERROR
            cancelled || done.isEmpty() -> MessageKind.INFO
            else -> MessageKind.SUCCESS
        }
        return CompressSummaryUi(parts.joinLocalized("  ·  "), kind)
    }

    fun cancel() {
        if (!_state.value.running) return
        _state.update { it.copy(cancelling = true) }
        job?.cancel()
    }

    override fun cancelSafely() = cancel()

    /** Copia il registro nella lingua mostrata a schermo. */
    fun copyLog(language: Language) {
        clipboard.copy(log.text()[language])
        messages.show(Res.string.log_copied.text(), MessageKind.INFO)
    }

    fun close() = scope.cancel()
}
