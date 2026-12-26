package com.petito.lievestudio.application.compression

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.localizedText
import com.petito.lievestudio.domain.text.raw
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
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.application.port.MonotonicClock
import com.petito.lievestudio.application.port.PhotoCompressor
import com.petito.lievestudio.application.port.VideoEncoder
import com.petito.lievestudio.application.port.VideoProbePort
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.OutputNamePolicy
import com.petito.lievestudio.domain.compression.CompressionRules
import com.petito.lievestudio.domain.compression.ProcessedTimeTracker
import com.petito.lievestudio.domain.compression.ProgressMath
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.domain.model.MediaItem
import com.petito.lievestudio.domain.model.MediaKind
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.nio.file.Path

class ProbeVideo(private val probe: VideoProbePort) {
    suspend operator fun invoke(file: Path): VideoProbeResult = when (val r = probe.probe(file)) {
        is VideoProbeResult.Ok ->
            if (r.probe.videoTracks == 0) VideoProbeResult.Failed(Res.string.compress_error_no_video_track.text(), r.probe.raw) else r
        is VideoProbeResult.Failed -> r
    }
}

interface CompressionListener {
    fun onFile(index: Int, item: MediaItem)

    /** Avanzamento del video in corso; [remainingSeconds] null finché non è stimabile. */
    fun onProgress(fraction: Double, remainingSeconds: Double?)
    fun onLog(line: Localized)
    fun onResult(item: MediaItem, outcome: CompressionOutcome)
}

sealed interface CompressionOutcome {
    data class Success(val sourceBytes: Long, val outputBytes: Long) : CompressionOutcome {
        val savingsPercent: Double get() = ProgressMath.savingsPercent(sourceBytes, outputBytes) ?: 0.0
    }

    /** Risparmio troppo piccolo: il file resta com'è. */
    data object AlreadyOptimized : CompressionOutcome
    data class Failed(val message: Localized, val detail: Localized? = null) : CompressionOutcome
}

/**
 * Comprime foto e video uno alla volta. Ogni file compresso sostituisce il suo originale, con lo stesso
 * nome e gli stessi metadati, solo quando è completo. Un file non riuscito resta com'è e non ferma gli
 * altri. L'annullamento ferma lo strumento in esecuzione e conserva i file già compressi.
 */
class CompressFiles(
    private val session: FolderSession,
    private val files: FileOperations,
    private val probe: ProbeVideo,
    private val encoder: VideoEncoder,
    private val photos: PhotoCompressor,
    private val metadata: MetadataWriter,
    private val shell: DesktopShell,
    private val clock: MonotonicClock,
    private val coordinator: OperationCoordinator,
) {
    suspend operator fun invoke(
        snapshot: FolderSnapshot,
        items: List<MediaItem>,
        preset: CompressionPreset,
        listener: CompressionListener,
    ) = coordinator.runExclusive(OperationKind.COMPRESSION) {
        try {
            items.forEachIndexed { index, item ->
                listener.onFile(index, item)
                listener.onResult(item, compress(snapshot.folder, item, preset, listener))
            }
        } finally {
            withContext(NonCancellable) { session.refresh() }
        }
    }

    private suspend fun compress(folder: Path, item: MediaItem, preset: CompressionPreset, listener: CompressionListener): CompressionOutcome {
        val source = folder.resolve(item.fileName)
        val current = files.fingerprint(source) ?: return CompressionOutcome.Failed(Res.string.compress_error_missing.text())
        if (!sameFile(current, item.fingerprint)) return CompressionOutcome.Failed(Res.string.compress_error_changed.text())
        if (!files.isWritableDirectory(folder)) return CompressionOutcome.Failed(Res.string.error_folder_not_writable.text())

        var tempDir: Path? = null
        try {
            val dir = files.createPrivateDirectory(folder, ".lieve-compress-").also { tempDir = it }
            val output = dir.resolve("output.${item.extension?.lowercase()}")
            val failure = when (item.kind) {
                MediaKind.VIDEO -> encodeVideo(source, output, preset, listener)
                MediaKind.PHOTO -> compressPhoto(source, output, listener)
            }
            if (failure != null) return failure
            val written = files.size(output) ?: 0L
            if (written <= 0L) return CompressionOutcome.Failed(Res.string.compress_error_no_valid_output.text())
            val savings = ProgressMath.savingsPercent(item.sizeBytes, written) ?: 0.0
            if (savings < CompressionRules.MIN_SAVINGS_PERCENT) return CompressionOutcome.AlreadyOptimized
            // L'originale può essere cambiato durante la compressione: in quel caso non si tocca.
            if (files.fingerprint(source)?.let { sameFile(it, item.fingerprint) } != true) {
                return CompressionOutcome.Failed(Res.string.compress_error_changed.text())
            }
            return withContext(NonCancellable) { replace(source, output, folder) } ?: CompressionOutcome.Success(item.sizeBytes, written)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FileOperationException) {
            return CompressionOutcome.Failed(messageFor(e), e.text)
        } catch (e: Exception) {
            return CompressionOutcome.Failed(Res.string.compress_error_disk.text(), e.localizedText())
        } finally {
            withContext(NonCancellable) { tempDir?.let { files.deletePrivateDirectory(it) } }
        }
    }

    private suspend fun compressPhoto(source: Path, output: Path, listener: CompressionListener): CompressionOutcome.Failed? {
        val result = photos.compress(source, output)
        result.log.forEach { listener.onLog(raw(it)) }
        return result.error?.let { CompressionOutcome.Failed(it) }
    }

    private suspend fun encodeVideo(
        source: Path, output: Path, preset: CompressionPreset, listener: CompressionListener,
    ): CompressionOutcome.Failed? {
        val duration = when (val r = probe(source)) {
            is VideoProbeResult.Ok -> r.probe.durationSeconds
            is VideoProbeResult.Failed -> return CompressionOutcome.Failed(r.message, raw(r.raw.trim()).takeIf { it.isNotBlank() })
        }
        val tracker = ProcessedTimeTracker()
        val start = clock.nanos()
        var finished: EncodeEvent.Finished? = null
        encoder.encode(EncodeRequest(source, output, preset.toolValue)).collect { event ->
            when (event) {
                is EncodeEvent.Started -> {
                    listener.onLog(raw("FFmpeg ") + (event.toolVersion?.let(::raw) ?: Res.string.compress_log_unknown_version.text()))
                    listener.onLog(raw(event.commandLine))
                }
                is EncodeEvent.Progress -> {
                    tracker.offer(event.outTimeSeconds)
                    ProgressMath.fraction(duration, tracker.maxSeconds)?.let { fraction ->
                        listener.onProgress(fraction, ProgressMath.remainingSeconds((clock.nanos() - start) / 1e9, fraction))
                    }
                }
                is EncodeEvent.Diagnostic -> listener.onLog(raw(event.line))
                is EncodeEvent.Finished -> finished = event
            }
        }
        // Serve il codice 0: `progress=end` da solo non basta.
        val end = finished
        if (end?.exitCode != 0) return CompressionOutcome.Failed(messageFor(end?.failure, end?.exitCode), end?.failureLine)
        // FFmpeg non conserva data di ripresa, posizione e modello: senza l'originale andrebbero persi.
        val copied = metadata.copyAll(source, output)
        return copied.error?.let { CompressionOutcome.Failed(it, raw(copied.log)) }
    }

    /**
     * "n_compressed" completo → "n" nel Cestino → rinomina in "n". In ogni istante sul disco c'è almeno un file
     * completo: se un passaggio non riesce resta la copia "_compressed", indicata nel messaggio.
     */
    private suspend fun replace(source: Path, output: Path, folder: Path): CompressionOutcome.Failed? {
        files.prepareReplacement(source, output)
        val copy = publish(output, folder, source.fileName.toString())
        // Senza Cestino (es. dischi di rete) l'originale resta al suo posto e la rinomina qui sotto non riesce.
        shell.moveToTrash(source)
        return try {
            files.moveNoReplace(copy, source)
            null
        } catch (e: FileOperationException) {
            CompressionOutcome.Failed(Res.string.compress_error_replace_failed.text(copy.fileName), e.text)
        }
    }

    /** La destinazione si controlla solo ora: una copia creata nel frattempo non viene mai sovrascritta. */
    private suspend fun publish(output: Path, folder: Path, sourceName: String): Path {
        var attempt = 1
        while (true) {
            val destination = folder.resolve(OutputNamePolicy.candidate(sourceName, attempt++))
            if (files.exists(destination)) continue
            try {
                files.moveNoReplace(output, destination)
                return destination
            } catch (e: FileOperationException) {
                if (e.kind != FileOperationException.Kind.ALREADY_EXISTS) throw e
            }
        }
    }

    private fun messageFor(e: FileOperationException): Localized = when (e.kind) {
        FileOperationException.Kind.ACCESS_DENIED -> Res.string.error_folder_not_writable.text()
        FileOperationException.Kind.NO_SPACE -> Res.string.compress_error_disk_full.text()
        else -> Res.string.compress_error_disk.text()
    }

    private fun messageFor(failure: EncodeFailure?, exitCode: Int?): Localized = when (failure) {
        EncodeFailure.NO_SPACE -> Res.string.compress_error_disk_full.text()
        EncodeFailure.CORRUPT_INPUT -> Res.string.compress_error_unreadable_format.text()
        EncodeFailure.INCOMPATIBLE_TRACK -> Res.string.compress_error_unsupported_track.text()
        EncodeFailure.ODD_DIMENSIONS -> Res.string.compress_error_odd_dimensions.text()
        EncodeFailure.ACCESS_DENIED -> Res.string.error_folder_not_writable.text()
        EncodeFailure.TOOL_MISSING -> Res.string.tool_ffmpeg_missing.text()
        EncodeFailure.UNKNOWN, null ->
            if (exitCode == 0) Res.string.compress_error_no_valid_output.text()
            else Res.string.compress_failed_exit_code.text(exitCode ?: Res.string.unknown.text())
    }
}
