package com.petito.lievestudio.presentation.compression

import com.petito.lievestudio.application.compression.CompressVideo
import com.petito.lievestudio.application.compression.CompressionListener
import com.petito.lievestudio.application.compression.CompressionOutcome
import com.petito.lievestudio.application.compression.CompressionRequest
import com.petito.lievestudio.application.compression.CompressionStats
import com.petito.lievestudio.application.compression.ProbeVideo
import com.petito.lievestudio.application.compression.RevealOutput
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.folder.SelectFolderVideo
import com.petito.lievestudio.application.folder.VideoDropResult
import com.petito.lievestudio.application.operation.OperationBusyException
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.ClipboardPort
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.ToolInventory
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.application.preferences.DiagnosticBuffer
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.CompressionProfile
import com.petito.lievestudio.domain.compression.OutputNamePolicy
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaId
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.SafeCanceller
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

enum class CompressPhase { IDLE, PROBING, READY, ENCODING, FINALIZING, COMPLETED, FAILED, CANCELLED }

data class VideoOptionUi(val id: MediaId, val name: String, val detail: String, val compressedCopy: Boolean)

data class CompressStatsUi(
    val progress: Float?,
    val percentText: String,
    val elapsed: String,
    val remainingTime: String,
    val remainingInput: String,
    val outputWritten: String,
)

data class CompressUiState(
    val hasFolder: Boolean = false,
    val folderName: String = "",
    val preset: CompressionPreset = CompressionPreset.DEFAULT,
    val profileLabel: String = "${CompressionProfile.CODEC_LABEL}  ·  CRF ${CompressionProfile.CRF}",
    val videos: List<VideoOptionUi> = emptyList(),
    val selectedId: MediaId? = null,
    val selectedName: String? = null,
    val selectedPath: Path? = null,
    val thumbnailKey: String? = null,
    val sizeText: String = "",
    val durationText: String = "",
    val availableText: String = "",
    val phase: CompressPhase = CompressPhase.IDLE,
    val statusText: String = "",
    val stats: CompressStatsUi = emptyStats(),
    val log: String = "",
    val outputPath: Path? = null,
    val resultText: String? = null,
    val resultKind: MessageKind = MessageKind.INFO,
    val emptyMessage: String? = null,
    val revealLabel: String = "",
    val toolProblem: String? = null,
) {
    val busy: Boolean get() = phase == CompressPhase.ENCODING || phase == CompressPhase.FINALIZING || phase == CompressPhase.PROBING
    val canStart: Boolean get() = selectedId != null && phase == CompressPhase.READY && toolProblem == null
    val canCancel: Boolean get() = phase == CompressPhase.ENCODING
    val canReveal: Boolean get() = phase == CompressPhase.COMPLETED && outputPath != null
    val presetLocked: Boolean get() = busy

    companion object {
        fun emptyStats() = CompressStatsUi(0f, "0%  ·  100% rimanente", "00:00:00", "—", "—", "0 B")
    }
}

/**
 * Comprimi: un video della cartella attiva per volta, preset Medium/Slow, CRF 26 fisso.
 * Cambiare tab non interrompe la compressione: il lavoro è legato al controller, non alla vista.
 */
class CompressController(
    private val session: FolderSession,
    private val probeVideo: ProbeVideo,
    private val compressVideo: CompressVideo,
    private val revealOutput: RevealOutput,
    private val selectFolderVideo: SelectFolderVideo,
    private val clipboard: ClipboardPort,
    private val tools: ToolInventory,
    private val coordinator: OperationCoordinator,
    private val messages: MessageCenter,
    private val dispatchers: AppDispatchers,
) : SafeCanceller {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(CompressUiState(revealLabel = revealOutput.label))
    val state: StateFlow<CompressUiState> = _state.asStateFlow()

    private var snapshot: FolderSnapshot? = null
    private var selected: MediaItem? = null
    private var durationSeconds: Double? = null
    private var probeJob: Job? = null
    private var encodeJob: Job? = null
    private var selectionToken = 0L
    private val log = DiagnosticBuffer()

    init {
        val missing = listOf(ExternalTool.FFMPEG, ExternalTool.FFPROBE).filter { !tools.status(it).available }
        if (missing.isNotEmpty()) {
            _state.update {
                it.copy(toolProblem = "${missing.joinToString(" e ") { t -> t.displayName }} non " +
                    (if (missing.size == 1) "è disponibile" else "sono disponibili") + " in questa installazione.")
            }
        }
        scope.launch {
            session.state.collect { s ->
                val snap = s.snapshot
                if (snap?.sessionId != snapshot?.sessionId || snap?.revision != snapshot?.revision) onSnapshot(snap)
            }
        }
    }

    override fun cancelSafely() = cancel()

    private fun onSnapshot(snap: FolderSnapshot?) {
        val previous = snapshot
        snapshot = snap
        if (snap == null) {
            selected = null
            _state.update { CompressUiState(preset = it.preset, revealLabel = it.revealLabel, toolProblem = it.toolProblem) }
            return
        }
        val videos = snap.videos
        val options = videos.map { v ->
            VideoOptionUi(v.id, v.fileName, Format.bytes(v.sizeBytes), v.isCompressedCopy)
        }
        val newFolder = previous?.sessionId != snap.sessionId
        _state.update {
            it.copy(
                hasFolder = true,
                folderName = snap.folderName,
                videos = options,
                availableText = when (videos.size) {
                    0 -> "Nessun video"
                    1 -> "1 video disponibile"
                    else -> "${videos.size} video disponibili"
                },
                emptyMessage = if (videos.isEmpty()) "La cartella contiene solo foto o file non compatibili." else null,
            )
        }
        if (newFolder) {
            // Nuova cartella: si svuota il video precedente e si filtrano i nuovi video.
            encodeJob?.cancel()
            selected = null
            log.clear()
            _state.update {
                it.copy(selectedId = null, selectedName = null, selectedPath = null, thumbnailKey = null, phase = CompressPhase.IDLE,
                    statusText = "", stats = CompressUiState.emptyStats(), log = "", outputPath = null, resultText = null, sizeText = "", durationText = "")
            }
            videos.firstOrNull { !it.isCompressedCopy }?.let { select(it.id) }
            return
        }
        // Stessa cartella: si conserva il file per identità e si aggiorna il percorso, se certo.
        val current = selected ?: return
        // Identità per file; se il file è stato riscritto (es. metadati aggiornati: nuovo inode)
        // si riconosce lo stesso video dal nome, che nella stessa cartella è univoco.
        val same = snap.byId(current.id)
            ?: snap.videos.firstOrNull { it.fileName == current.fileName }
        if (same == null) {
            if (_state.value.busy) return
            selected = null
            _state.update {
                it.copy(selectedId = null, selectedName = null, selectedPath = null, thumbnailKey = null, phase = CompressPhase.IDLE,
                    statusText = "Il video selezionato non è più presente. Scegline un altro.", sizeText = "", durationText = "")
            }
        } else if (same != current) {
            selected = same
            _state.update {
                it.copy(selectedName = same.fileName, selectedPath = snap.pathOf(same), sizeText = Format.bytes(same.sizeBytes),
                    thumbnailKey = thumbKey(snap, same))
            }
            // File sostituito, modificato o analisi fallita/in corso sul vecchio percorso: nuova analisi.
            val phase = _state.value.phase
            val changed = same.sizeBytes != current.sizeBytes || same.modifiedAt != current.modifiedAt || same.id != current.id
            val pathMoved = same.fileName != current.fileName && (phase == CompressPhase.PROBING || phase == CompressPhase.FAILED)
            if ((changed || pathMoved) && (!_state.value.busy || phase == CompressPhase.PROBING)) select(same.id)
        }
    }

    private fun thumbKey(snap: FolderSnapshot, item: MediaItem) = "${snap.sessionId}:${item.id}:${item.sizeBytes}:${item.modifiedAt}"

    fun select(id: MediaId) {
        val snap = snapshot ?: return
        if (_state.value.busy && _state.value.phase != CompressPhase.PROBING) return
        val item = snap.byId(id) ?: return
        selected = item
        durationSeconds = null
        val token = ++selectionToken
        probeJob?.cancel()
        // Si azzerano le statistiche obsolete.
        log.clear()
        _state.update {
            it.copy(
                selectedId = id, selectedName = item.fileName, selectedPath = snap.pathOf(item), thumbnailKey = thumbKey(snap, item),
                sizeText = Format.bytes(item.sizeBytes), durationText = "", phase = CompressPhase.PROBING,
                statusText = "Analisi del video…", stats = CompressUiState.emptyStats(), log = "", outputPath = null, resultText = null,
            )
        }
        if (item.isCompressedCopy) {
            messages.show("${item.fileName} è già una copia compressa: verrà creata una nuova copia.", MessageKind.WARNING)
        }
        probeJob = scope.launch {
            val result = probeVideo(snap.pathOf(item))
            if (token != selectionToken) return@launch // risposta tardiva di una selezione precedente
            when (result) {
                is VideoProbeResult.Ok -> {
                    durationSeconds = result.probe.durationSeconds
                    _state.update {
                        it.copy(
                            phase = CompressPhase.READY,
                            durationText = result.probe.durationSeconds?.let { d -> Format.duration(d) } ?: "durata ignota",
                            statusText = "Pronto",
                        )
                    }
                }
                is VideoProbeResult.Failed -> {
                    log.append(result.message)
                    if (result.raw.isNotBlank()) log.append(result.raw.trim())
                    _state.update {
                        it.copy(phase = CompressPhase.FAILED, statusText = result.message, resultText = result.message,
                            resultKind = MessageKind.ERROR, log = log.text())
                    }
                }
            }
        }
    }

    /** Un video trascinato nel riquadro deve appartenere alla cartella attiva. */
    fun dropVideo(paths: List<Path>) {
        val snap = snapshot ?: run {
            messages.show("Scegli prima una cartella con Sfoglia… o trascinandola sulla testata.", MessageKind.WARNING); return
        }
        when (val r = selectFolderVideo(snap, paths)) {
            is VideoDropResult.Selected -> select(r.item.id)
            VideoDropResult.NotInFolder -> messages.show("Questo video non appartiene alla cartella selezionata.", MessageKind.WARNING)
            VideoDropResult.NotAVideo -> messages.show("Il file non è un video compatibile della cartella.", MessageKind.WARNING)
            VideoDropResult.Ambiguous -> messages.show("Rilascia un solo video alla volta.", MessageKind.WARNING)
        }
    }

    fun setPreset(preset: CompressionPreset) {
        if (_state.value.presetLocked) return
        _state.update {
            // Dopo un successo il comando torna a "Comprimi" mantenendo il sorgente originale.
            val phase = if (it.phase == CompressPhase.COMPLETED || it.phase == CompressPhase.CANCELLED) CompressPhase.READY else it.phase
            it.copy(preset = preset, phase = phase, outputPath = if (phase == CompressPhase.READY) null else it.outputPath)
        }
    }

    fun start() {
        val snap = snapshot ?: return
        val item = selected ?: return
        if (!_state.value.canStart && _state.value.phase != CompressPhase.COMPLETED && _state.value.phase != CompressPhase.CANCELLED) return
        val preset = _state.value.preset
        log.clear()
        _state.update {
            it.copy(phase = CompressPhase.ENCODING, statusText = "Compressione in corso…", stats = CompressUiState.emptyStats(),
                outputPath = null, resultText = null, log = "")
        }
        val listener = object : CompressionListener {
            override fun onStarted(commandLine: String, toolVersion: String?, destinationHint: String) {
                log.append("Origine        ${snap.folderName}/${item.fileName}")
                log.append("Destinazione   ${snap.folderName}/$destinationHint")
                log.append("${CompressionProfile.CODEC_LABEL}  ·  Preset ${preset.label}  ·  CRF ${CompressionProfile.CRF}")
                log.append("FFmpeg         ${toolVersion ?: "versione sconosciuta"}")
                log.append("Comando        $commandLine")
                log.append("")
            }

            override fun onStats(stats: CompressionStats) {
                _state.update {
                    it.copy(
                        stats = statsUi(stats, item.sizeBytes),
                        phase = if (stats.finalizing && it.phase == CompressPhase.ENCODING) CompressPhase.FINALIZING else it.phase,
                        statusText = if (stats.finalizing) "Finalizzazione…" else it.statusText,
                        log = log.text(),
                    )
                }
            }

            override fun onDiagnostic(line: String) = log.append(line)
        }
        encodeJob = scope.launch {
            try {
                val outcome = compressVideo(CompressionRequest(snap, item, preset, durationSeconds), listener)
                finish(outcome, item)
            } catch (e: CancellationException) {
                log.append("")
                log.append("Annullato dall'utente. Temporanei rimossi, nessun file finale creato.")
                _state.update {
                    it.copy(phase = CompressPhase.CANCELLED, statusText = "Compressione annullata. L'originale è intatto.",
                        log = log.text(), stats = CompressUiState.emptyStats())
                }
            } catch (e: OperationBusyException) {
                _state.update { it.copy(phase = CompressPhase.READY, statusText = "Un'altra operazione è in corso.") }
            }
        }
    }

    private fun finish(outcome: CompressionOutcome, item: MediaItem) {
        when (outcome) {
            is CompressionOutcome.Success -> {
                val savings = outcome.savingsPercent
                val result = when {
                    savings == null -> "Copia creata: ${outcome.output.fileName} (${Format.bytes(outcome.outputBytes)})."
                    savings >= 0 -> "Copia creata: ${outcome.output.fileName} · ${Format.bytes(outcome.outputBytes)} · risparmio ${Format.percent(savings)}."
                    else -> "Copia creata: ${outcome.output.fileName} · ${Format.bytes(outcome.outputBytes)} · file più grande del ${Format.percent(-savings)}. Nessuna copia è stata eliminata."
                }
                log.append("")
                log.append("Codice di uscita 0 · ${outcome.output}")
                log.append(result)
                _state.update {
                    it.copy(
                        phase = CompressPhase.COMPLETED,
                        statusText = "Compressione completata",
                        outputPath = outcome.output,
                        resultText = result,
                        resultKind = if (savings != null && savings < 0) MessageKind.WARNING else MessageKind.SUCCESS,
                        stats = CompressStatsUi(1f, "100%  ·  0% rimanente", Format.duration(outcome.elapsedSeconds), "00:00:00",
                            "0 B", Format.bytes(outcome.outputBytes)),
                        log = log.text(),
                    )
                }
            }
            is CompressionOutcome.Failed -> {
                log.append("")
                log.append("Errore: ${outcome.message}")
                outcome.toolLine?.let { log.append("Strumento: $it") }
                _state.update {
                    it.copy(phase = CompressPhase.FAILED, statusText = outcome.message, resultText = outcome.message,
                        resultKind = MessageKind.ERROR, outputPath = outcome.recoverableOutput, log = log.text())
                }
            }
            is CompressionOutcome.Stale -> {
                _state.update { it.copy(phase = CompressPhase.IDLE, statusText = outcome.message, resultText = outcome.message, resultKind = MessageKind.WARNING) }
                scope.launch { session.refresh(); snapshot?.byId(item.id)?.let { select(it.id) } }
            }
        }
    }

    private fun statsUi(s: CompressionStats, sourceBytes: Long): CompressStatsUi {
        val pct = s.completedPercent
        return CompressStatsUi(
            progress = s.fraction?.toFloat(),
            percentText = if (pct == null) "Avanzamento non stimabile" else "$pct%  ·  ${s.remainingPercent}% rimanente",
            elapsed = Format.duration(s.elapsedSeconds),
            remainingTime = when {
                s.finalizing -> "Finalizzazione…"
                s.remainingSeconds == null -> "—"
                else -> "≈ " + Format.duration(s.remainingSeconds!!)
            },
            remainingInput = s.remainingInputBytes?.let { "≈ " + Format.bytes(it) } ?: "—",
            outputWritten = Format.bytes(s.outputWrittenBytes),
        )
    }

    fun cancel() {
        if (_state.value.phase == CompressPhase.ENCODING || _state.value.phase == CompressPhase.FINALIZING) {
            _state.update { it.copy(statusText = "Annullamento…") }
            encodeJob?.cancel()
        }
    }

    fun reveal() {
        val out = _state.value.outputPath ?: return
        if (!revealOutput(out)) messages.show("Impossibile mostrare il file.", MessageKind.WARNING)
    }

    fun copyLog() {
        clipboard.copy(log.text())
        messages.show("Registro copiato. Può contenere nomi di file e percorsi personali.", MessageKind.INFO)
    }

    /** Anteprima del nome di destinazione, calcolata dalla sola politica dei nomi. */
    fun destinationPreview(): String? {
        val snap = snapshot ?: return null
        val item = selected ?: return null
        return OutputNamePolicy.firstFree(item.fileName) { it in snap.allNames }.first
    }

    fun close() = scope.cancel()
}
