package com.petito.lievestudio.application.compression

import com.petito.lievestudio.domain.text.loc
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.numbering.sameFile
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.operation.OperationKind
import com.petito.lievestudio.application.port.DesktopShell
import com.petito.lievestudio.application.port.EncodeEvent
import com.petito.lievestudio.application.port.EncodeFailure
import com.petito.lievestudio.application.port.EncodeRequest
import com.petito.lievestudio.application.port.FileOperationException
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.MonotonicClock
import com.petito.lievestudio.application.port.VideoEncoder
import com.petito.lievestudio.application.port.VideoProbePort
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.OutputNamePolicy
import com.petito.lievestudio.domain.compression.ProcessedTimeTracker
import com.petito.lievestudio.domain.compression.ProgressMath
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

class ProbeVideo(private val probe: VideoProbePort) {
    suspend operator fun invoke(file: Path): VideoProbeResult = when (val r = probe.probe(file)) {
        is VideoProbeResult.Ok ->
            if (r.probe.videoTracks == 0) VideoProbeResult.Failed(loc("Il file non contiene una traccia video reale.", "The file has no real video track."), r.probe.raw) else r
        is VideoProbeResult.Failed -> r
    }
}

class RevealOutput(private val shell: DesktopShell) {
    val label: Localized get() = shell.revealLabel
    operator fun invoke(file: Path): Boolean = shell.reveal(file)
}

data class CompressionRequest(
    val snapshot: FolderSnapshot,
    val item: MediaItem,
    val preset: CompressionPreset,
    val durationSeconds: Double?,
)

/** Valori misurati e stimati per l'interfaccia (§6.4). */
data class CompressionStats(
    /** null = durata ignota, barra indeterminata. */
    val fraction: Double?,
    val elapsedSeconds: Double,
    val remainingSeconds: Double?,
    val remainingInputBytes: Long?,
    val outputWrittenBytes: Long,
    val finalizing: Boolean,
) {
    val completedPercent: Int? get() = fraction?.let { ProgressMath.completedPercent(it) }
    val remainingPercent: Int? get() = fraction?.let { ProgressMath.remainingPercent(it) }
}

interface CompressionListener {
    fun onStarted(commandLine: String, toolVersion: String?, destinationHint: String)
    fun onStats(stats: CompressionStats)
    fun onDiagnostic(line: String)
}

sealed interface CompressionOutcome {
    data class Success(val output: Path, val sourceBytes: Long, val outputBytes: Long, val elapsedSeconds: Double) :
        CompressionOutcome {
        val savingsPercent: Double? get() = ProgressMath.savingsPercent(sourceBytes, outputBytes)
    }

    data class Failed(val message: Localized, val toolLine: Localized?, val recoverableOutput: Path?) : CompressionOutcome
    data class Stale(val message: Localized) : CompressionOutcome
}

/**
 * Codifica un solo video in una copia nuova, senza mai sovrascrivere l'originale né una copia
 * creata nel frattempo. L'annullamento ferma il processo, attende la chiusura e rimuove
 * soltanto i temporanei del lavoro.
 */
class CompressVideo(
    private val session: FolderSession,
    private val files: FileOperations,
    private val encoder: VideoEncoder,
    private val clock: MonotonicClock,
    private val coordinator: OperationCoordinator,
) {
    suspend operator fun invoke(request: CompressionRequest, listener: CompressionListener): CompressionOutcome =
        coordinator.runExclusive(OperationKind.COMPRESSION) { run(request, listener) }

    private suspend fun run(request: CompressionRequest, listener: CompressionListener): CompressionOutcome {
        val folder = request.snapshot.folder
        val item = request.item
        val source = folder.resolve(item.fileName)

        val current = files.fingerprint(source)
            ?: return CompressionOutcome.Stale(loc("Il video non è più presente. Scegline un altro.", "The video no longer exists. Choose another one."))
        if (!sameFile(current, item.fingerprint)) {
            return CompressionOutcome.Stale(loc("Il video è stato modificato o sostituito. Selezionalo di nuovo.", "The video was modified or replaced. Select it again."))
        }
        if (!files.isWritableDirectory(folder)) {
            return CompressionOutcome.Failed(loc("Non posso scrivere in questa cartella.", "Cannot write to this folder."), null, null)
        }

        val tempDir = try {
            files.createPrivateDirectory(folder, ".lieve-compress-")
        } catch (e: FileOperationException) {
            return CompressionOutcome.Failed(messageFor(e), e.text, null)
        }
        val ext = item.extension?.lowercase() ?: "mp4"
        val tempOut = tempDir.resolve("output.$ext")
        val tracker = ProcessedTimeTracker()
        val start = clock.nanos()
        var exitCode: Int? = null
        var failure: EncodeFailure? = null
        var failureLine: Localized? = null
        var finalizing = false
        val preview = OutputNamePolicy.firstFree(item.fileName) { request.snapshot.allNames.contains(it) }.first

        fun stats(written: Long): CompressionStats {
            val elapsed = (clock.nanos() - start) / 1e9
            val r = ProgressMath.fraction(request.durationSeconds, tracker.maxSeconds)
            return CompressionStats(
                fraction = r,
                elapsedSeconds = elapsed,
                remainingSeconds = if (finalizing) null else r?.let { ProgressMath.remainingSeconds(elapsed, it) },
                remainingInputBytes = r?.let { ProgressMath.remainingInputBytes(item.sizeBytes, it) },
                outputWrittenBytes = written,
                finalizing = finalizing,
            )
        }

        try {
            coroutineScope {
                val poller = launch {
                    while (isActive) {
                        listener.onStats(stats(files.size(tempOut) ?: 0L))
                        delay(400)
                    }
                }
                encoder.encode(EncodeRequest(source, tempOut, request.preset.toolValue)).collect { event ->
                    when (event) {
                        is EncodeEvent.Started -> listener.onStarted(event.commandLine, event.toolVersion, preview)
                        is EncodeEvent.Progress -> {
                            tracker.offer(event.outTimeSeconds)
                            if (event.ended) finalizing = true
                        }
                        is EncodeEvent.Diagnostic -> listener.onDiagnostic(event.line)
                        is EncodeEvent.Finished -> {
                            exitCode = event.exitCode
                            failure = event.failure
                            failureLine = event.failureLine
                        }
                    }
                }
                poller.cancel()
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { files.deletePrivateDirectory(tempDir) }
            throw e
        }

        // Finalizzazione: codice 0 e output non vuoto. `progress=end` da solo non basta.
        finalizing = true
        val written = files.size(tempOut) ?: 0L
        listener.onStats(stats(written))
        if (exitCode != 0 || written <= 0L) {
            withContext(NonCancellable) { files.deletePrivateDirectory(tempDir) }
            return CompressionOutcome.Failed(messageFor(failure, exitCode), failureLine, null)
        }

        // Pubblicazione: la destinazione si ricontrolla ora, anche se all'inizio era libera.
        var attempt = 1
        while (true) {
            while (files.exists(folder.resolve(OutputNamePolicy.candidate(item.fileName, attempt)))) attempt++
            val used = attempt
            val destination = folder.resolve(OutputNamePolicy.candidate(item.fileName, used))
            try {
                withContext(NonCancellable) { files.moveNoReplace(tempOut, destination) }
                withContext(NonCancellable) { files.deletePrivateDirectory(tempDir) }
                val finalSize = files.size(destination) ?: written
                val elapsed = (clock.nanos() - start) / 1e9
                session.refresh()
                return CompressionOutcome.Success(destination, item.sizeBytes, finalSize, elapsed)
            } catch (e: FileOperationException) {
                if (e.kind == FileOperationException.Kind.ALREADY_EXISTS) {
                    attempt = used + 1
                    continue
                }
                // Il file completo è recuperabile: si preserva e se ne indica il percorso.
                return CompressionOutcome.Failed(
                    loc(
                        "La copia compressa è completa ma non è stato possibile spostarla. È conservata qui: $tempOut",
                        "The compressed copy is complete but could not be moved. It is kept here: $tempOut",
                    ),
                    e.text, tempOut,
                )
            }
        }
    }

    private fun messageFor(e: FileOperationException): Localized = when (e.kind) {
        FileOperationException.Kind.ACCESS_DENIED -> loc("Non posso scrivere in questa cartella.", "Cannot write to this folder.")
        FileOperationException.Kind.NO_SPACE -> loc("Spazio esaurito. L'originale è stato conservato.", "Not enough disk space. The original was kept.")
        else -> loc("Operazione sul disco non riuscita.", "Disk operation failed.")
    }

    private fun messageFor(failure: EncodeFailure?, exitCode: Int?): Localized = when (failure) {
        EncodeFailure.NO_SPACE -> loc("Spazio esaurito. L'originale è stato conservato.", "Not enough disk space. The original was kept.")
        EncodeFailure.CORRUPT_INPUT -> loc("Il file è incompleto o il formato non è riconosciuto.", "The file is incomplete or its format is not recognized.")
        EncodeFailure.INCOMPATIBLE_TRACK -> loc("Il contenitore non accetta una delle tracce.", "The container does not accept one of the tracks.")
        EncodeFailure.ODD_DIMENSIONS -> loc(
            "Il codificatore non accetta le dimensioni del video (lato dispari). L'algoritmo non è stato modificato.",
            "The encoder does not accept the video dimensions (odd side). The algorithm was not changed.",
        )
        EncodeFailure.ACCESS_DENIED -> loc("Non posso scrivere in questa cartella.", "Cannot write to this folder.")
        EncodeFailure.TOOL_MISSING -> loc("FFmpeg non è disponibile in questa installazione.", "FFmpeg is not available in this installation.")
        EncodeFailure.UNKNOWN, null ->
            if (exitCode == 0) loc("FFmpeg ha terminato senza produrre un file valido.", "FFmpeg finished without producing a valid file.")
            else loc(
                "La compressione non è riuscita (codice di uscita ${exitCode ?: "sconosciuto"}).",
                "Compression failed (exit code ${exitCode ?: "unknown"}).",
            )
    }
}
