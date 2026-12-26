package com.petito.lievestudio.infrastructure.filesystem

import com.petito.lievestudio.domain.text.localizedText
import com.petito.lievestudio.application.port.FileOperationException
import com.petito.lievestudio.application.port.FileOperations
import com.petito.lievestudio.application.port.FileTimeResult
import com.petito.lievestudio.application.port.FileTimeWriter
import com.petito.lievestudio.application.port.FolderWatcher
import com.petito.lievestudio.application.port.MonotonicClock
import com.petito.lievestudio.application.port.ZoneProvider
import com.petito.lievestudio.domain.model.FileFingerprint
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.StandardWatchEventKinds
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.time.Instant
import java.time.ZoneId
import kotlin.concurrent.thread

class NioFileOperations(private val io: CoroutineDispatcher) : FileOperations {

    override suspend fun exists(path: Path): Boolean = withContext(io) { Files.exists(path, LinkOption.NOFOLLOW_LINKS) }

    override suspend fun fingerprint(path: Path): FileFingerprint? = withContext(io) {
        runCatching {
            val a = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!a.isRegularFile) null else FileFingerprint(a.fileKey()?.toString(), a.size(), a.lastModifiedTime().toInstant())
        }.getOrNull()
    }

    /**
     * Rinomina senza REPLACE_EXISTING: se la destinazione esiste lo spostamento fallisce.
     * ATOMIC_MOVE non è usato perché su alcuni sistemi sostituirebbe la destinazione.
     */
    override suspend fun moveNoReplace(from: Path, to: Path) = withContext(io) {
        if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
            throw FileOperationException(Res.string.error_file_exists.text(to.fileName), FileOperationException.Kind.ALREADY_EXISTS)
        }
        try {
            Files.move(from, to)
            Unit
        } catch (e: IOException) {
            throw map(e)
        }
    }

    override suspend fun size(path: Path): Long? = withContext(io) { runCatching { Files.size(path) }.getOrNull() }

    override suspend fun createPrivateDirectory(parent: Path, prefix: String): Path = withContext(io) {
        try {
            Files.createTempDirectory(parent, prefix)
        } catch (e: IOException) {
            throw map(e)
        }
    }

    override suspend fun deleteIfExists(path: Path) = withContext(io) {
        runCatching { Files.deleteIfExists(path) }
        Unit
    }

    override suspend fun prepareReplacement(original: Path, replacement: Path) = withContext(io) {
        try {
            val source = Files.readAttributes(original, BasicFileAttributes::class.java)
            val target = Files.getFileAttributeView(replacement, BasicFileAttributeView::class.java)
            // macOS sposta indietro la data di creazione quando quella di modifica la precede; Windows la imposta direttamente.
            target.setTimes(source.creationTime(), null, source.creationTime())
            target.setTimes(source.lastModifiedTime(), null, null)
            FileChannel.open(replacement, StandardOpenOption.WRITE).use { it.force(true) }
        } catch (e: IOException) {
            throw map(e)
        }
    }

    /** Elimina solo directory private dell'app (prefisso `.lieve-`) e il loro contenuto diretto. */
    override suspend fun deletePrivateDirectory(dir: Path) = withContext(io) {
        val name = dir.fileName?.toString().orEmpty()
        require(name.startsWith(".lieve-")) { "Rifiutata la rimozione di una directory non privata: $dir" }
        runCatching {
            if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                Files.newDirectoryStream(dir).use { s -> s.forEach { Files.deleteIfExists(it) } }
                Files.deleteIfExists(dir)
            }
        }
        Unit
    }

    override suspend fun usableSpace(path: Path): Long? = withContext(io) {
        runCatching { Files.getFileStore(path).usableSpace }.getOrNull()
    }

    override suspend fun isWritableDirectory(path: Path): Boolean = withContext(io) {
        Files.isDirectory(path) && Files.isWritable(path)
    }

    private fun map(e: IOException): FileOperationException {
        val text = (e.message.orEmpty() + " " + (e as? FileSystemException)?.reason.orEmpty()).lowercase()
        val kind = when {
            e is FileAlreadyExistsException -> FileOperationException.Kind.ALREADY_EXISTS
            e is NoSuchFileException -> FileOperationException.Kind.NOT_FOUND
            e is AccessDeniedException -> FileOperationException.Kind.ACCESS_DENIED
            "no space" in text || "not enough space" in text || "disk full" in text -> FileOperationException.Kind.NO_SPACE
            "being used by another process" in text || "used by another" in text -> FileOperationException.Kind.IN_USE
            else -> FileOperationException.Kind.OTHER
        }
        return FileOperationException(e.message ?: e.toString(), kind, e)
    }
}

/**
 * Parità con `touch -t` dello script: modifica e accesso. La data di creazione del
 * filesystem non viene forzata.
 */
class NioFileTimeWriter(private val io: CoroutineDispatcher) : FileTimeWriter {
    override suspend fun setTimes(file: Path, instant: Instant): FileTimeResult = withContext(io) {
        try {
            val view = Files.getFileAttributeView(file, BasicFileAttributeView::class.java)
            val time = FileTime.from(instant)
            view.setTimes(time, time, null)
            val readBack = Files.getLastModifiedTime(file).toInstant()
            val delta = kotlin.math.abs(readBack.toEpochMilli() - instant.toEpochMilli())
            when {
                delta == 0L -> FileTimeResult(true, null, null)
                delta <= 2000L -> FileTimeResult(true, null, Res.string.dates_filesystem_reduced_precision.text())
                else -> FileTimeResult(false, Res.string.dates_filesystem_mismatch.text(readBack), null)
            }
        } catch (e: IOException) {
            FileTimeResult(false, e.localizedText() ?: Res.string.dates_filesystem_error.text(), null)
        }
    }
}

/** Monitor del primo livello. È un aiuto: la verifica definitiva resta la nuova scansione. */
class NioFolderWatcher : FolderWatcher {
    override fun watch(folder: Path): Flow<Unit> = callbackFlow {
        val service = runCatching { folder.fileSystem.newWatchService() }.getOrNull()
        if (service == null) {
            awaitClose { }
            return@callbackFlow
        }
        runCatching {
            folder.register(
                service,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY,
            )
        }
        val worker = thread(isDaemon = true, name = "lieve-folder-watcher") {
            try {
                while (true) {
                    val key = service.take()
                    val events = key.pollEvents()
                    // Ignora i temporanei privati dell'app.
                    val relevant = events.any { ev ->
                        val ctx = ev.context()?.toString().orEmpty()
                        !ctx.startsWith(".lieve-")
                    }
                    if (relevant) trySendBlocking(Unit)
                    if (!key.reset()) break
                }
            } catch (_: ClosedWatchServiceException) {
            } catch (_: InterruptedException) {
            }
        }
        awaitClose {
            runCatching { service.close() }
            worker.interrupt()
        }
    }
}

class SystemZoneProvider : ZoneProvider {
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

class SystemMonotonicClock : MonotonicClock {
    override fun nanos(): Long = System.nanoTime()
}
