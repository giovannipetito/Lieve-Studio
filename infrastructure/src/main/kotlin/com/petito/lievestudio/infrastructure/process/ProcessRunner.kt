package com.petito.lievestudio.infrastructure.process

import com.petito.lievestudio.domain.text.loc
import com.petito.lievestudio.domain.text.LocalizedError
import com.petito.lievestudio.domain.text.Localized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

data class ProcessResult(val exitCode: Int, val stdout: ByteArray, val stderr: String) {
    val stdoutText: String get() = stdout.toString(Charsets.UTF_8)
}

sealed interface ProcessEvent {
    data class Stdout(val line: String) : ProcessEvent
    data class Stderr(val line: String) : ProcessEvent
    data class Exit(val code: Int) : ProcessEvent
}

class ProcessStartException(override val text: Localized, cause: Throwable?) : Exception(text.it, cause), LocalizedError

/**
 * Avvio di eseguibili locali senza shell: argomenti sempre distinti, nessuna concatenazione,
 * stdin chiuso, stdout e stderr drenati in parallelo fino alla terminazione.
 */
class ProcessRunner(
    private val io: CoroutineDispatcher,
    private val charset: Charset = Charsets.UTF_8,
) {
    private fun start(command: List<String>, workingDir: File?): Process = try {
        ProcessBuilder(command)
            .apply { if (workingDir != null) directory(workingDir) }
            .redirectInput(ProcessBuilder.Redirect.from(nullDevice()))
            .start()
    } catch (e: Exception) {
        throw ProcessStartException(loc("Impossibile avviare ${command.firstOrNull()}: ${e.message}", "Cannot start ${command.firstOrNull()}: ${e.message}"), e)
    }

    /** Esegue e raccoglie l'output (limitato). Timeout solo per le sonde, mai per le codifiche. */
    suspend fun run(
        command: List<String>,
        timeoutMillis: Long? = null,
        maxStdoutBytes: Int = 32 * 1024 * 1024,
        workingDir: File? = null,
    ): ProcessResult = withContext(io) {
        val process = start(command, workingDir)
        try {
            val block: suspend () -> ProcessResult = {
                coroutineScope {
                    val out = async(io) { readBounded(process.inputStream, maxStdoutBytes) }
                    val err = async(io) { readBounded(process.errorStream, 256 * 1024).toString(charset) }
                    val code = runInterruptible(io) { process.waitFor() }
                    ProcessResult(code, out.await(), err.await())
                }
            }
            if (timeoutMillis != null) withTimeout(timeoutMillis) { block() } else block()
        } finally {
            withContext(NonCancellable) { destroyTree(process) }
        }
    }

    /**
     * Flusso freddo di righe. La cancellazione del collector termina l'albero di processi,
     * attende la chiusura e solo allora completa.
     */
    fun stream(command: List<String>, workingDir: File? = null): Flow<ProcessEvent> = callbackFlow {
        val process = start(command, workingDir)
        val outJob = launch(io) {
            LineSplitter(charset).readAll(process.inputStream) { trySendBlocking(ProcessEvent.Stdout(it)) }
        }
        val errJob = launch(io) {
            LineSplitter(charset).readAll(process.errorStream) { trySendBlocking(ProcessEvent.Stderr(it)) }
        }
        launch(io) {
            val code = runInterruptible { process.waitFor() }
            // Svuotamento completo dei flussi prima dell'esito finale.
            outJob.join(); errJob.join()
            send(ProcessEvent.Exit(code))
            close()
        }
        awaitClose { destroyTree(process) }
    }.flowOn(io)

    private fun readBounded(stream: InputStream, max: Int): ByteArray {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        stream.use {
            while (true) {
                val n = it.read(chunk)
                if (n < 0) break
                if (buffer.size() < max) buffer.write(chunk, 0, minOf(n, max - buffer.size()))
            }
        }
        return buffer.toByteArray()
    }

    companion object {
        fun nullDevice(): File =
            if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) File("NUL") else File("/dev/null")

        /** Termina prima i discendenti (nessun processo ausiliario orfano), poi il processo. */
        fun destroyTree(process: Process) {
            if (!process.isAlive) return
            val children = runCatching { process.descendants().toList() }.getOrDefault(emptyList())
            process.destroy()
            children.forEach { it.destroy() }
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                children.forEach { it.destroyForcibly() }
                process.destroyForcibly()
                process.waitFor(5, TimeUnit.SECONDS)
            }
        }
    }
}

/**
 * Divide un flusso in righe gestendo LF, CR, CRLF e righe spezzate tra due letture.
 * I byte di una riga sono decodificati insieme, così i caratteri multibyte non si rompono.
 */
class LineSplitter(private val charset: Charset = Charsets.UTF_8) {
    private val pending = ByteArrayOutputStream()
    private var lastWasCr = false

    fun feed(bytes: ByteArray, length: Int, emit: (String) -> Unit) {
        for (i in 0 until length) {
            val b = bytes[i]
            when (b) {
                '\n'.code.toByte() -> {
                    if (lastWasCr) { lastWasCr = false; continue }
                    flushLine(emit)
                }
                '\r'.code.toByte() -> { flushLine(emit); lastWasCr = true; continue }
                else -> pending.write(b.toInt())
            }
            lastWasCr = false
        }
    }

    fun finish(emit: (String) -> Unit) {
        if (pending.size() > 0) flushLine(emit)
    }

    fun readAll(stream: InputStream, emit: (String) -> Unit) {
        val buf = ByteArray(16 * 1024)
        stream.use {
            while (true) {
                val n = it.read(buf)
                if (n < 0) break
                feed(buf, n, emit)
            }
        }
        finish(emit)
    }

    private fun flushLine(emit: (String) -> Unit) {
        emit(pending.toByteArray().toString(charset))
        pending.reset()
    }
}
