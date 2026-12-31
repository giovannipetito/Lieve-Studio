package com.petito.lievestudio.infrastructure.conversion

import com.petito.lievestudio.application.port.EncodeFailure
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.MediaConverter
import com.petito.lievestudio.application.port.MetadataWriter
import com.petito.lievestudio.domain.compression.CompressionPreset
import com.petito.lievestudio.domain.compression.CompressionProfile
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.infrastructure.photo.PhotoArguments
import com.petito.lievestudio.infrastructure.photo.disguisedFormat
import com.petito.lievestudio.infrastructure.process.ProcessEvent
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.infrastructure.video.FfmpegDiagnosis
import com.petito.lievestudio.infrastructure.video.FfmpegProgressParser
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path

/** Tracce di un video: codec di immagini e audio, in ordine. "unknown" = formato che FFmpeg non legge. */
data class VideoTracks(val video: String?, val audio: List<String>, val durationSeconds: Double?)

object ConversionArguments {
    /** Immagini già adatte a un MP4: si copiano senza perdita di qualità. */
    private val copyableVideo = setOf("h264", "hevc", "mpeg4", "av1")
    private val copyableAudio = setOf("aac", "alac", "ac3", "eac3", "mp3")
    private const val UNKNOWN = "unknown"

    /** FFmpeg ricompone i riquadri dell'HEIC e applica la rotazione. */
    fun decodeHeic(input: String, output: String) = listOf("-nostdin", "-v", "error", "-i", input) + onePng(output)

    /** Le parti trasparenti diventano bianche: il JPG non ha trasparenza. */
    fun flatten(input: String, output: String) = listOf(
        "-nostdin", "-v", "error", "-i", input, "-filter_complex",
        "[0]format=rgba,split[a][b];[a]drawbox=c=white:t=fill:replace=1[w];[w][b]overlay=format=auto,format=rgb24",
    ) + onePng(output)

    private fun onePng(output: String) = listOf("-frames:v", "1", "-update", "1", "-compression_level", "1", output)

    fun probe(input: Path) = listOf(
        "-v", "error", "-show_entries", "stream=codec_type,codec_name:stream_disposition=attached_pic:format=duration",
        "-of", "json", input.toAbsolutePath().toString(),
    )

    /**
     * Le immagini si ricodificano solo se l'MP4 non le accetta (es. ProRes), con la qualità di Comprimere.
     * Si salta l'audio che FFmpeg non legge (es. l'audio spaziale, sempre affiancato da una traccia normale).
     */
    fun toMp4(input: Path, output: Path, tracks: VideoTracks): List<String> {
        val video = if (tracks.video in copyableVideo) {
            listOf("-c:v", "copy")
        } else {
            listOf(
                "-c:v", "libx265", "-crf", CompressionProfile.CRF.toString(), "-preset", CompressionPreset.DEFAULT.toolValue,
                "-pix_fmt", "yuv420p",
            )
        }
        val tag = if (tracks.video == "hevc" || tracks.video !in copyableVideo) listOf("-tag:v", "hvc1") else emptyList()
        val known = tracks.audio.withIndex().filter { it.value != UNKNOWN }.ifEmpty { tracks.audio.withIndex().toList() }
        val audio = known.flatMapIndexed { index, (stream, codec) ->
            listOf("-map", "0:a:$stream") +
                if (codec in copyableAudio) listOf("-c:a:$index", "copy") else listOf("-c:a:$index", "aac", "-b:a:$index", "256k")
        }
        return listOf("-nostdin", "-nostats", "-progress", "pipe:1", "-y", "-i", input.toAbsolutePath().toString(), "-map", "0:V:0") +
            video + tag + audio + listOf("-movflags", "+faststart", output.toAbsolutePath().toString())
    }

    fun parseTracks(json: String): VideoTracks? = runCatching {
        val root = Json.parseToJsonElement(json).jsonObject
        val streams = root["streams"]!!.jsonArray.map { it.jsonObject }
        fun codecs(type: String) = streams
            .filter { it["codec_type"]?.jsonPrimitive?.content == type && it["disposition"]?.jsonObject?.get("attached_pic")?.jsonPrimitive?.content != "1" }
            .map { it["codec_name"]?.jsonPrimitive?.content ?: UNKNOWN }
        VideoTracks(codecs("video").firstOrNull(), codecs("audio"), root["format"]?.jsonObject?.get("duration")?.jsonPrimitive?.content?.toDoubleOrNull())
    }.getOrNull()
}

/** Foto con FFmpeg e jpegli, video con FFmpeg; i metadati li copia ExifTool. */
class ToolMediaConverter(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
    private val metadata: MetadataWriter,
    private val io: CoroutineDispatcher,
) : MediaConverter {
    /** Come in Comprimere si lavora su una copia con un nome semplice, adatto anche agli strumenti su Windows. */
    override suspend fun toJpeg(source: Path, output: Path): Localized? {
        val extension = (disguisedFormat(source) ?: source.fileName.toString().substringAfterLast('.')).lowercase()
        val heic = extension == "heic" || extension == "heif"
        val input = "input.$extension"
        withContext(io) { Files.copy(source, output.resolveSibling(input)) }
        val dir = output.parent
        val decode = if (heic) ConversionArguments.decodeHeic(input, DECODED) else ConversionArguments.flatten(input, DECODED)
        return tool(ExternalTool.FFMPEG, decode, dir)
            ?: checkSize(input, dir)
            ?: tool(ExternalTool.CJPEGLI, PhotoArguments.encodeJpeg(DECODED, output.fileName.toString()), dir)
            ?: metadata.copyAll(source, output, upright = true).error
    }

    override suspend fun toMp4(source: Path, output: Path, onProgress: (Double) -> Unit): Localized? {
        val ffprobe = locator.command(ExternalTool.FFPROBE) ?: return missing(ExternalTool.FFPROBE)
        val ffmpeg = locator.command(ExternalTool.FFMPEG) ?: return missing(ExternalTool.FFMPEG)
        val probe = runner.run(ffprobe + ConversionArguments.probe(source), timeoutMillis = 60_000)
        val tracks = ConversionArguments.parseTracks(probe.stdoutText).takeIf { probe.exitCode == 0 }
            ?: return Res.string.compress_error_unreadable_format.text()
        if (tracks.video == null) return Res.string.compress_error_no_video_track.text()

        val parser = FfmpegProgressParser()
        val errors = ArrayDeque<String>()
        var exit = -1
        runner.stream(ffmpeg + ConversionArguments.toMp4(source, output, tracks)).collect { event ->
            when (event) {
                is ProcessEvent.Stdout -> parser.accept(event.line)?.outTimeSeconds?.let { seconds ->
                    tracks.durationSeconds?.takeIf { it > 0 }?.let { onProgress((seconds / it).coerceIn(0.0, 1.0)) }
                }
                is ProcessEvent.Stderr -> { errors.addLast(event.line); if (errors.size > 200) errors.removeFirst() }
                is ProcessEvent.Exit -> exit = event.code
            }
        }
        if (exit != 0) return failure(errors, exit)
        return metadata.copyAll(source, output).error
    }

    private fun failure(errors: List<String>, exitCode: Int): Localized = when (FfmpegDiagnosis.classify(errors).first) {
        EncodeFailure.NO_SPACE -> Res.string.compress_error_disk_full.text()
        EncodeFailure.CORRUPT_INPUT -> Res.string.compress_error_unreadable_format.text()
        EncodeFailure.INCOMPATIBLE_TRACK -> Res.string.compress_error_unsupported_track.text()
        else -> Res.string.convert_failed_unexpected.text(exitCode)
    }

    private suspend fun tool(tool: ExternalTool, args: List<String>, dir: Path): Localized? {
        val command = locator.command(tool) ?: return missing(tool)
        val result = runner.run(command + args, workingDir = dir.toFile())
        return if (result.exitCode == 0) null else Res.string.convert_failed_unexpected.text(result.exitCode)
    }

    /** Un FFmpeg vecchio estrae un solo riquadro dell'HEIC senza segnalare errori: la foto deve essere intera. */
    private suspend fun checkSize(original: String, dir: Path): Localized? {
        val command = locator.command(ExternalTool.EXIFTOOL) ?: return missing(ExternalTool.EXIFTOOL)
        val sizes = runner.run(command + listOf("-q", "-s3", "-ImageSize", original, DECODED), workingDir = dir.toFile())
            .stdoutText.lines().filter { "x" in it }.map { line -> line.trim().split("x").toSet() }
        return if (sizes.size == 2 && sizes[0] == sizes[1]) null else Res.string.compress_error_unreadable_format.text()
    }

    private fun missing(tool: ExternalTool) = Res.string.tool_missing.text(tool.displayName)

    private companion object {
        const val DECODED = "decoded.png"
    }
}
