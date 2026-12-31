package com.petito.lievestudio.infrastructure

import com.petito.lievestudio.infrastructure.photo.PhotoArguments
import com.petito.lievestudio.infrastructure.photo.photoFailure
import com.petito.lievestudio.infrastructure.photo.withoutEmptyHuffmanTables
import com.petito.lievestudio.application.port.EncodeFailure
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.VideoProbeResult
import com.petito.lievestudio.infrastructure.metadata.ExifToolArgs
import com.petito.lievestudio.infrastructure.metadata.parseExifDate
import com.petito.lievestudio.infrastructure.process.LineSplitter
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import com.petito.lievestudio.infrastructure.tools.ToolLocator
import com.petito.lievestudio.infrastructure.video.FfmpegArguments
import com.petito.lievestudio.infrastructure.video.FfmpegDiagnosis
import com.petito.lievestudio.infrastructure.video.FfmpegProgressParser
import com.petito.lievestudio.infrastructure.video.FfprobeVideoProbe
import kotlinx.coroutines.Dispatchers
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FfmpegArgumentsTest {
    /** Contratto dello script: ordine e valori esatti; cambia solo il preset. */
    @Test fun exactCompressArguments() {
        val args = FfmpegArguments.compress(listOf("ffmpeg"), Path.of("/v/In put.MOV"), Path.of("/v/.lieve-compress-x/out.mov"), "medium")
        assertEquals(
            listOf(
                "ffmpeg", "-nostdin", "-nostats", "-progress", "pipe:1", "-y", "-i", "/v/In put.MOV",
                "-map", "0", "-c:v", "libx265", "-crf", "26", "-preset", "medium", "-pix_fmt", "yuv420p", "-tag:v", "hvc1",
                "-c:a", "aac", "-b:a", "160k", "-ac", "2", "-movflags", "+faststart", "/v/.lieve-compress-x/out.mov",
            ),
            args,
        )
        val slow = FfmpegArguments.compress(listOf("ffmpeg"), Path.of("/v/a.mp4"), Path.of("/v/o.mp4"), "slow")
        assertEquals(args.size, slow.size)
        assertEquals("slow", slow[slow.indexOf("-preset") + 1])
        assertFailsWith<IllegalArgumentException> { FfmpegArguments.compress(listOf("ffmpeg"), Path.of("/a"), Path.of("/b"), "fast") }
    }

    @Test fun progressParserHandlesNaAndEnd() {
        val p = FfmpegProgressParser()
        assertNull(p.accept("frame=10"))
        p.accept("out_time_us=N/A")
        assertNull(p.accept("progress=continue")!!.outTimeSeconds)
        p.accept("out_time_us=332800000")
        assertEquals(332.8, p.accept("progress=continue")!!.outTimeSeconds)
        assertTrue(p.accept("progress=end")!!.ended)
    }

    @Test fun diagnosis() {
        assertEquals(EncodeFailure.NO_SPACE, FfmpegDiagnosis.classify(listOf("av_interleaved_write_frame(): No space left on device")).first)
        assertEquals(EncodeFailure.ODD_DIMENSIONS, FfmpegDiagnosis.classify(listOf("[libx265] width not divisible by 2 (1279x720)")).first)
    }
}

class PhotoArgumentsTest {
    @Test fun photoFailureExplainsTheCause() {
        fun check(head: String, output: String = "jpegli decoding failed") = photoFailure(head.toByteArray(Charsets.ISO_8859_1), "JPG", output, 1).it
        assertEquals("Il file è in realtà un WebP: convertilo in Convertire.", check("RIFF1234WEBPVP8 "))
        assertEquals("Il file è in realtà un HEIC: convertilo in Convertire.", check("\u0000\u0000\u0000\u0018ftypheic0000"))
        assertEquals("Il file è in realtà un GIF: correggi l'estensione.", check("GIF87a......"))
        assertEquals("Il file non è una foto riconosciuta.", check(""))
        assertEquals("Foto rovinata o incompleta.", check("\u00FF\u00D8\u00FF"))
        // Senza indizi sulla foto (per esempio disco pieno) non si dà la colpa al file.
        assertEquals("Compressione non riuscita per un errore imprevisto (codice 1).", check("\u00FF\u00D8\u00FF", "Failed to write"))
    }

    /** Si tolgono solo le tabelle vuote: non quelle piene, né gli stessi byte dentro i metadati o i dati compressi. */
    @Test fun emptyHuffmanTablesAreRemoved() {
        fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
        val app = "FF E1 00 06 FF C4 00 02"
        val table = "FF C4 00 03 07"
        val scan = "FF DA 00 02 11 FF 00 C4 FF D0 22"
        val empty = "FF C4 00 02"
        val clean = bytes("FF D8 $app $table $scan $scan FF D9")
        assertTrue(withoutEmptyHuffmanTables(clean) === clean)
        assertEquals(clean.toList(), withoutEmptyHuffmanTables(bytes("FF D8 $app $empty $table $scan $empty $scan FF D9")).toList())
        for (broken in listOf(ByteArray(0), bytes("FF D8 FF"), bytes("FF D8 FF C4 FF FF 00"), "testo".toByteArray())) {
            assertTrue(withoutEmptyHuffmanTables(broken) === broken)
        }
    }

    /** JPEG a 4:4:4 senza ridimensionamento, PNG senza perdita. */
    @Test fun exactArguments() {
        assertEquals(
            listOf("a.png", "b.jpg", "-d", PhotoArguments.JPEG_DISTANCE, "--chroma_subsampling", "444", "-p", "2", "--quiet"),
            PhotoArguments.encodeJpeg("a.png", "b.jpg"),
        )
        assertEquals(listOf("-o", "4", "--strip", "none", "--preserve", "--out", "b.png", "a.png"), PhotoArguments.optimizePng("a.png", "b.png"))
    }
}

class ProcessTextTest {
    @Test fun lineSplitterHandlesCrLfCrAndSplitUtf8() {
        val lines = mutableListOf<String>()
        val s = LineSplitter()
        val bytes = "a\r\nb\rc\nè".toByteArray()
        // Spezza a metà del carattere multibyte finale.
        s.feed(bytes, bytes.size - 1) { lines += it }
        s.feed(byteArrayOf(bytes.last()), 1) { lines += it }
        s.finish { lines += it }
        assertEquals(listOf("a", "b", "c", "è"), lines)
    }
}

class ParsingTest {
    private val probe = FfprobeVideoProbe(ToolLocator(HostPlatform.current()), ProcessRunner(Dispatchers.IO))

    @Test fun ffprobeIgnoresAttachedPictures() {
        val raw = """{"streams":[{"codec_type":"video","disposition":{"attached_pic":1}},
            {"codec_type":"audio","disposition":{"attached_pic":0}}],"format":{"duration":"8.0"}}"""
        val r = probe.parse(raw) as VideoProbeResult.Ok
        assertEquals(0, r.probe.videoTracks)
        assertEquals(1, r.probe.audioTracks)
        assertEquals(8.0, r.probe.durationSeconds)
    }

    @Test fun ffprobeUnknownDuration() {
        val r = probe.parse("""{"streams":[{"codec_type":"video"}],"format":{"duration":"N/A"}}""") as VideoProbeResult.Ok
        assertNull(r.probe.durationSeconds)
        assertEquals(1, r.probe.videoTracks)
    }

    @Test fun exifDates() {
        assertEquals(LocalDateTime.of(2026, 8, 20, 9, 3), parseExifDate("2026:08:20 09:03:00"))
        assertEquals(LocalDateTime.of(2026, 8, 20, 9, 3), parseExifDate("2026:08:20 09:03:00+02:00"))
        assertNull(parseExifDate("0000:00:00 00:00:00"))
        assertNull(parseExifDate("garbage"))
    }

    @Test fun exiftoolWriteNeverCreatesBackupsOrUsesRiskyFlags() {
        val args = ExifToolArgs.writeDates(Path.of("/v/1.JPG"), "2026:08:20 09:01:00")
        assertTrue("-overwrite_original" in args)
        assertFalse(args.any { it == "-F" || it == "-m" || it.contains("MakerNotes", ignoreCase = true) })
        assertEquals("/v/1.JPG", args.last())
    }
}

class ToolLocatorTest {
    private val mac = HostPlatform(com.petito.lievestudio.application.port.OsFamily.MAC, "x64")

    private fun checkout(): Path {
        val root = java.nio.file.Files.createTempDirectory("lieve-checkout")
        val tools = java.nio.file.Files.createDirectories(root.resolve("desktopApp/resources/${mac.resourceKey}/tools"))
        java.nio.file.Files.writeString(tools.resolve("ffmpeg"), "bin")
        return root
    }

    /** Avvio dai sorgenti (es. Hot Reload): si usano gli strumenti del progetto. */
    @Test fun sourceCheckoutFallback() {
        val root = checkout()
        val found = ToolLocator(mac, resourcesDir = null, devToolsDir = null, workingDir = root.resolve("desktopApp"))
            .locate(com.petito.lievestudio.application.port.ExternalTool.FFMPEG)
        assertEquals(root.resolve("desktopApp/resources/${mac.resourceKey}/tools/ffmpeg").toRealPath(), found?.toRealPath())
    }

    /** App installata: solo le risorse del pacchetto, mai i sorgenti o il PATH. */
    @Test fun packagedAppIgnoresCheckout() {
        val root = checkout()
        val emptyResources = java.nio.file.Files.createTempDirectory("lieve-res")
        val found = ToolLocator(mac, resourcesDir = emptyResources, devToolsDir = null, workingDir = root)
            .locate(com.petito.lievestudio.application.port.ExternalTool.FFMPEG)
        assertNull(found)
    }
}

class PreferencesTest {
    /** Tema e lingua si salvano in modo indipendente; un valore sconosciuto equivale a nessuna scelta. */
    @Test
    fun languageRoundTrip() {
        val node = java.util.prefs.Preferences.userRoot().node("com/petito/lievestudio-test-${java.util.UUID.randomUUID()}")
        try {
            val store = com.petito.lievestudio.infrastructure.preferences.JavaPreferencesStore(node)
            assertEquals(null, store.readLanguage())
            store.writeLanguage(com.petito.lievestudio.domain.text.Language.EN).getOrThrow()
            assertEquals(com.petito.lievestudio.domain.text.Language.EN, store.readLanguage())
            assertEquals(null, store.readTheme())
            node.put("language", "XX")
            assertEquals(null, store.readLanguage())
        } finally {
            node.removeNode()
        }
    }
}
