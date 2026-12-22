package com.petito.lievestudio.infrastructure.video

import com.petito.lievestudio.domain.text.raw
import com.petito.lievestudio.domain.text.localizedText
import com.petito.lievestudio.domain.text.loc
import com.petito.lievestudio.application.port.EncodeEvent
import com.petito.lievestudio.application.port.EncodeFailure
import com.petito.lievestudio.application.port.EncodeRequest
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.ToolInventory
import com.petito.lievestudio.application.port.VideoEncoder
import com.petito.lievestudio.application.port.VideoProbe
import com.petito.lievestudio.application.port.VideoProbePort
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.CompressionProfile
import com.petito.lievestudio.infrastructure.process.ProcessEvent
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.nio.file.Path

/**
 * Contratto FFmpeg (§6.2). Il solo argomento variabile è il valore di `-preset`.
 * L'ordine logico è quello dello script, con la telemetria di Lieve in testa.
 */
object FfmpegArguments {
    private val allowedPresets = CompressionPreset.entries.map { it.toolValue }.toSet()

    fun compress(ffmpeg: List<String>, input: Path, temporaryOutput: Path, preset: String): List<String> {
        require(preset in allowedPresets) { "Preset non ammesso: $preset" }
        return ffmpeg + listOf(
            "-nostdin", "-nostats", "-progress", "pipe:1",
            "-y", "-i", input.toAbsolutePath().toString(),
            "-map", "0",
            "-c:v", "libx265", "-crf", CompressionProfile.CRF.toString(),
            "-preset", preset,
            "-pix_fmt", "yuv420p", "-tag:v", "hvc1",
            "-c:a", "aac", "-b:a", CompressionProfile.AUDIO_BITRATE, "-ac", CompressionProfile.AUDIO_CHANNELS.toString(),
            "-movflags", "+faststart",
            temporaryOutput.toAbsolutePath().toString(),
        )
    }

    /** Sonda dello script in forma JSON equivalente, con la disposizione per escludere le copertine. */
    fun probe(ffprobe: List<String>, input: Path): List<String> = ffprobe + listOf(
        "-v", "error",
        "-show_entries", "stream=codec_type:stream_disposition=attached_pic:format=duration",
        "-of", "json",
        input.toAbsolutePath().toString(),
    )
}

/**
 * Parsing incrementale di `-progress pipe:1`: righe chiave=valore, blocco chiuso da `progress=`.
 * Valori N/A o non numerici sono ignorati, indipendentemente dalla lingua della UI.
 */
class FfmpegProgressParser {
    private var lastOutTimeUs: Long? = null

    fun accept(line: String): EncodeEvent.Progress? {
        val key = line.substringBefore('=', "").trim()
        val value = line.substringAfter('=', "").trim()
        when (key) {
            "out_time_us", "out_time_ms" -> value.toLongOrNull()?.let { if (it >= 0) lastOutTimeUs = it }
            "progress" -> return EncodeEvent.Progress(lastOutTimeUs?.let { it / 1_000_000.0 }, ended = value == "end")
        }
        return null
    }
}

/** Classifica l'insuccesso dalle righe di stderr conservando la riga originale. */
object FfmpegDiagnosis {
    private val rules: List<Pair<EncodeFailure, List<String>>> = listOf(
        EncodeFailure.NO_SPACE to listOf("no space left on device", "disk full", "not enough space"),
        EncodeFailure.ACCESS_DENIED to listOf("permission denied", "access is denied"),
        EncodeFailure.TOOL_MISSING to listOf("unknown encoder 'libx265'", "encoder not found"),
        EncodeFailure.ODD_DIMENSIONS to listOf("not divisible by 2", "integer multiple of the specified chroma", "odd dimension"),
        EncodeFailure.INCOMPATIBLE_TRACK to listOf(
            "could not find tag for codec", "not currently supported in container",
            "could not write header", "incompatible with output codec", "tag hvc1 incompatible",
        ),
        EncodeFailure.CORRUPT_INPUT to listOf(
            "invalid data found when processing input", "moov atom not found",
            "could not find codec parameters", "error while decoding", "truncat",
        ),
    )

    fun classify(lines: List<String>): Pair<EncodeFailure, String?> {
        for ((failure, needles) in rules) {
            val match = lines.firstOrNull { l -> needles.any { l.lowercase().contains(it) } }
            if (match != null) return failure to match
        }
        val last = lines.lastOrNull { it.contains("error", ignoreCase = true) } ?: lines.lastOrNull()
        return EncodeFailure.UNKNOWN to last
    }
}

class FfmpegVideoEncoder(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
    private val inventory: ToolInventory,
) : VideoEncoder {
    override fun encode(request: EncodeRequest): Flow<EncodeEvent> = flow {
        val ffmpeg = locator.command(ExternalTool.FFMPEG)
        if (ffmpeg == null) {
            emit(EncodeEvent.Finished(-1, EncodeFailure.TOOL_MISSING, loc("ffmpeg non trovato per ${locator.searchRoots()}", "ffmpeg not found in ${locator.searchRoots()}")))
            return@flow
        }
        val args = FfmpegArguments.compress(ffmpeg, request.input, request.temporaryOutput, request.presetValue)
        emit(EncodeEvent.Started(args.joinToString(" ") { if (it.contains(' ')) "\"$it\"" else it }, inventory.version(ExternalTool.FFMPEG)))
        val parser = FfmpegProgressParser()
        val stderrTail = ArrayDeque<String>()
        runner.stream(args).collect { event ->
            when (event) {
                is ProcessEvent.Stdout -> parser.accept(event.line)?.let { emit(it) }
                is ProcessEvent.Stderr -> {
                    if (event.line.isNotBlank()) {
                        emit(EncodeEvent.Diagnostic(event.line))
                        stderrTail.addLast(event.line)
                        if (stderrTail.size > 200) stderrTail.removeFirst()
                    }
                }
                is ProcessEvent.Exit -> {
                    if (event.code == 0) {
                        emit(EncodeEvent.Finished(0, null, null))
                    } else {
                        val (failure, line) = FfmpegDiagnosis.classify(stderrTail.toList())
                        emit(EncodeEvent.Finished(event.code, failure, line?.let(::raw)))
                    }
                }
            }
        }
    }
}

class FfprobeVideoProbe(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
) : VideoProbePort {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun probe(file: Path): VideoProbeResult {
        val ffprobe = locator.command(ExternalTool.FFPROBE)
            ?: return VideoProbeResult.Failed(loc("FFprobe non è disponibile in questa installazione.", "FFprobe is not available in this installation."), "")
        val result = try {
            runner.run(FfmpegArguments.probe(ffprobe, file), timeoutMillis = 60_000)
        } catch (e: TimeoutCancellationException) {
            return VideoProbeResult.Failed(loc("L'analisi del video non ha risposto in tempo.", "The video analysis timed out."), "")
        } catch (e: Exception) {
            return VideoProbeResult.Failed(e.localizedText() ?: loc("Impossibile avviare FFprobe.", "Cannot start FFprobe."), "")
        }
        val raw = result.stdoutText
        if (result.exitCode != 0) {
            return VideoProbeResult.Failed(
                loc("Il file è incompleto o il formato non è riconosciuto.", "The file is incomplete or its format is not recognized."),
                result.stderr.trim().ifEmpty { raw },
            )
        }
        return parse(raw)
    }

    internal fun parse(raw: String): VideoProbeResult {
        val root = runCatching { json.parseToJsonElement(raw) as JsonObject }.getOrNull()
            ?: return VideoProbeResult.Failed(loc("Risposta di FFprobe non leggibile.", "The FFprobe response could not be read."), raw)
        var video = 0
        var audio = 0
        var other = 0
        (root["streams"] as? JsonArray)?.forEach { s ->
            val o = s as? JsonObject ?: return@forEach
            val type = (o["codec_type"] as? JsonPrimitive)?.content
            val attached = ((o["disposition"] as? JsonObject)?.get("attached_pic") as? JsonPrimitive)?.intOrNull == 1
            when {
                type == "video" && !attached -> video++
                type == "audio" -> audio++
                else -> other++
            }
        }
        val duration = ((root["format"] as? JsonObject)?.get("duration") as? JsonPrimitive)?.content
            ?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        return VideoProbeResult.Ok(VideoProbe(duration, video, audio, other, raw))
    }
}
