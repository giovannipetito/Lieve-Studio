package com.petito.lievestudio.infrastructure.tools

import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.HostPlatform
import com.petito.lievestudio.application.port.OsFamily
import com.petito.lievestudio.application.port.ToolInventory
import com.petito.lievestudio.application.port.ToolStatus
import com.petito.lievestudio.infrastructure.process.ProcessRunner
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * Risolutore unico degli eseguibili inclusi nel pacchetto (§9.2). Percorsi assoluti, nessun
 * download, nessun PATH di sistema, nessuna shell.
 *
 * Ordine di ricerca:
 * 1. `<compose.application.resources.dir>/tools` — risorse del pacchetto per sistema e CPU;
 * 2. `-Dlieve.devTools` — solo per il task `run` in sviluppo (vedi local.properties);
 * 3. solo se l'app gira dai sorgenti (nessuna cartella risorse di Compose, es. Hot Reload
 *    dall'IDE): gli stessi strumenti del progetto in `desktopApp/resources/<sistema-cpu>/tools`.
 *    Un'app installata ha sempre la cartella risorse e non arriva mai a questo passo.
 */
class ToolLocator(
    private val host: HostPlatform,
    private val resourcesDir: Path? = System.getProperty("compose.application.resources.dir")?.let { Path.of(it) },
    private val devToolsDir: Path? = System.getProperty("lieve.devTools")?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
    private val workingDir: Path? = System.getProperty("user.dir")?.let { Path.of(it) },
) {
    private val exe = if (host.os == OsFamily.WINDOWS) ".exe" else ""

    fun searchRoots(): List<Path> =
        listOfNotNull(resourcesDir?.resolve("tools"), devToolsDir) + sourceCheckoutTools()

    private fun sourceCheckoutTools(): List<Path> {
        if (resourcesDir != null) return emptyList()
        val start = workingDir?.toAbsolutePath() ?: return emptyList()
        val key = host.resourceKey
        return generateSequence(start) { it.parent }.take(3)
            .flatMap { dir -> sequenceOf(dir.resolve("desktopApp/resources/$key/tools"), dir.resolve("resources/$key/tools")) }
            .filter { Files.isDirectory(it) }
            .toList()
    }

    fun locate(tool: ExternalTool): Path? {
        val names = when (tool) {
            ExternalTool.FFMPEG -> listOf("ffmpeg$exe")
            ExternalTool.FFPROBE -> listOf("ffprobe$exe")
            // Distribuzione Mac: cartella exiftool/ con script e lib/. Windows: exiftool.exe con exiftool_files/.
            ExternalTool.EXIFTOOL -> listOf("exiftool/exiftool$exe", "exiftool$exe", "exiftool/exiftool")
            ExternalTool.CJPEGLI -> listOf("cjpegli$exe")
            ExternalTool.DJPEGLI -> listOf("djpegli$exe")
            ExternalTool.OXIPNG -> listOf("oxipng$exe")
        }
        for (root in searchRoots()) for (name in names) {
            val candidate = root.resolve(name)
            if (Files.isRegularFile(candidate)) {
                ensureExecutable(candidate)
                return candidate.toAbsolutePath()
            }
        }
        return null
    }

    /**
     * Comando di avvio. ExifTool per Mac è uno script Perl: lo si avvia con l'interprete di
     * sistema di macOS (/usr/bin/perl), senza dipendere dal bit di esecuzione.
     */
    fun command(tool: ExternalTool): List<String>? {
        val path = locate(tool) ?: return null
        if (tool == ExternalTool.EXIFTOOL && host.os != OsFamily.WINDOWS && isScript(path)) {
            return listOf("/usr/bin/perl", path.toString())
        }
        return listOf(path.toString())
    }

    private fun isScript(path: Path): Boolean = runCatching {
        Files.newInputStream(path).use { s -> val b = ByteArray(2); s.read(b) == 2 && b[0] == '#'.code.toByte() && b[1] == '!'.code.toByte() }
    }.getOrDefault(false)

    private fun ensureExecutable(path: Path) {
        if (host.os == OsFamily.WINDOWS) return
        runCatching { if (!Files.isExecutable(path)) path.toFile().setExecutable(true, false) }
    }
}

class ToolInventoryImpl(
    private val locator: ToolLocator,
    private val runner: ProcessRunner,
    private val host: HostPlatform,
) : ToolInventory {
    private val versions = ConcurrentHashMap<ExternalTool, String>()

    override fun status(tool: ExternalTool): ToolStatus =
        ToolStatus(tool, locator.locate(tool), versions[tool], host.resourceKey)

    override suspend fun version(tool: ExternalTool): String? {
        versions[tool]?.let { return it }
        val cmd = locator.command(tool) ?: return null
        val args = when (tool) {
            ExternalTool.EXIFTOOL -> cmd + "-ver"
            else -> cmd + "-version"
        }
        val result = runCatching { runner.run(args, timeoutMillis = 15_000) }.getOrNull() ?: return null
        val first = result.stdoutText.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return null
        val version = when (tool) {
            ExternalTool.EXIFTOOL -> first
            else -> first.removePrefix("ffmpeg version ").removePrefix("ffprobe version ").substringBefore(" Copyright").trim()
        }
        versions[tool] = version
        return version
    }
}
