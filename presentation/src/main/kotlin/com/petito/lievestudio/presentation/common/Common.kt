package com.petito.lievestudio.presentation.common

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.application.dates.ReadMediaDetails
import com.petito.lievestudio.application.port.MetadataSnapshot
import com.petito.lievestudio.domain.model.FolderSnapshot
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.file.Path
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** I quattro tab fissi, da sinistra (P03). */
enum class Tab(val label: Localized) {
    NUMBERING(Res.string.tab_rename.text()),
    CONVERT(Res.string.tab_convert.text()),
    COMPRESS(Res.string.tab_compress.text()),
    DATES(Res.string.tab_dates.text()),
}

enum class MessageKind { INFO, SUCCESS, WARNING, ERROR }

data class UiMessage(val id: Long, val text: Localized, val kind: MessageKind)

/** Avvisi transitori a livello di finestra. */
class MessageCenter {
    private val ids = AtomicLong()
    private val _message = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _message.asStateFlow()

    fun show(text: Localized, kind: MessageKind = MessageKind.INFO) {
        _message.value = UiMessage(ids.incrementAndGet(), text, kind)
    }

    fun dismiss(id: Long) {
        if (_message.value?.id == id) _message.value = null
    }
}

/** Tab attivo condiviso: la navigazione non perde le bozze dei tab. */
class Navigation {
    private val _tab = MutableStateFlow(Tab.NUMBERING)
    val tab: StateFlow<Tab> = _tab.asStateFlow()
    fun select(tab: Tab) { _tab.value = tab }
}

/** Un tab con un lavoro annullabile in sicurezza alla chiusura della finestra. */
fun interface SafeCanceller {
    fun cancelSafely()
}

/**
 * Metadati letti una volta per revisione della cartella e condivisi tra Rinomina (ordine per
 * data di acquisizione) e Datare (anteprima). Le richieste concorrenti attendono la stessa lettura.
 */
class MediaDetailsCache(private val readDetails: ReadMediaDetails) {
    private val mutex = Mutex()
    private var key: Pair<Long, Long>? = null
    private var pending: CompletableDeferred<Map<Path, MetadataSnapshot>?>? = null

    suspend fun get(snapshot: FolderSnapshot): Map<Path, MetadataSnapshot> {
        val k = snapshot.sessionId to snapshot.revision
        while (true) {
            val mine = CompletableDeferred<Map<Path, MetadataSnapshot>?>()
            val running = mutex.withLock {
                if (key == k) pending else { key = k; pending = mine; null }
            }
            if (running == null) return read(snapshot, k, mine)
            // null: chi stava leggendo è stato annullato, si riprova.
            running.await()?.let { return it }
        }
    }

    private suspend fun read(snapshot: FolderSnapshot, k: Pair<Long, Long>, mine: CompletableDeferred<Map<Path, MetadataSnapshot>?>): Map<Path, MetadataSnapshot> {
        try {
            val result = try { readDetails(snapshot) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyMap() }
            mine.complete(result)
            return result
        } catch (e: CancellationException) {
            withContext(NonCancellable) { mutex.withLock { if (key == k) key = null } }
            throw e
        } finally {
            mine.complete(null) // senza effetto se la lettura è riuscita
        }
    }

    fun peek(snapshot: FolderSnapshot): Map<Path, MetadataSnapshot>? {
        val p = pending ?: return null
        return if (key == (snapshot.sessionId to snapshot.revision) && p.isCompleted) p.getCompleted() else null
    }
}

/**
 * Formattazione con unità decimali coerenti in tutta l'app. Le date restano AAAA/MM/GG in ogni
 * lingua, perché sono anche il formato di inserimento; cambia solo il separatore decimale.
 */
object Format {
    private val it = Locale.ITALY
    val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu/MM/dd", it)
    val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", it)
    private val dateInput = DateTimeFormatter.ofPattern("uuuu/M/d", it).withResolverStyle(ResolverStyle.STRICT)
    private val timeInput = DateTimeFormatter.ofPattern("H:mm", it).withResolverStyle(ResolverStyle.STRICT)

    fun dateTime(value: LocalDateTime): String = "${value.format(DATE)}  ${value.format(TIME)}"

    /** AAAA/MM/GG con validazione del calendario reale (29 febbraio incluso). */
    fun parseDate(text: String): ParseResult<LocalDate> {
        val t = text.trim()
        if (t.isEmpty()) return ParseResult.Empty
        return runCatching { ParseResult.Value(LocalDate.parse(t, dateInput)) }.getOrElse { ParseResult.Invalid }
    }

    /** HH:mm a 24 ore. */
    fun parseTime(text: String): ParseResult<LocalTime> {
        val t = text.trim()
        if (t.isEmpty()) return ParseResult.Empty
        return runCatching { ParseResult.Value(LocalTime.parse(t, timeInput)) }.getOrElse { ParseResult.Invalid }
    }

    /** Estremi: solo cifre, niente segni, decimali o espressioni. */
    fun parseBound(text: String): ParseResult<Long> {
        val t = text.trim()
        if (t.isEmpty()) return ParseResult.Empty
        if (!t.all { c -> c in '0'..'9' } || t.trimStart('0').length > 10) return ParseResult.Invalid
        return ParseResult.Value(t.toLong())
    }

    /** Byte in unità decimali: 1,20 GB · 432 MB · 15,3 MB · 820 kB. */
    fun bytes(value: Long): Localized = Localized.of { bytes(value, if (it == Language.IT) Locale.ITALY else Locale.UK) }

    private fun bytes(value: Long, locale: Locale): String {
        val v = value.toDouble()
        return when {
            value < 1_000 -> "$value B"
            value < 1_000_000 -> "${(v / 1_000).toInt()} kB"
            value < 100_000_000 -> String.format(locale, "%.1f MB", v / 1_000_000)
            value < 1_000_000_000 -> String.format(locale, "%.0f MB", v / 1_000_000)
            else -> String.format(locale, "%.2f GB", v / 1_000_000_000)
        }
    }

    /** HH:mm:ss con ore oltre 24 senza ricominciare da zero. */
    fun duration(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0)
        return String.format(it, "%02d:%02d:%02d", total / 3600, (total % 3600) / 60, total % 60)
    }

    fun percent(value: Double): String = String.format(it, "%.0f%%", value)

    fun files(n: Int): Localized = if (n == 1) Res.string.files_one.text() else Res.string.files_other.text(n)

    fun mediaSummary(photos: Int, videos: Int): Localized {
        val photoCount = if (photos == 1) Res.string.photos_one.text() else Res.string.photos_other.text(photos)
        val videoCount = if (videos == 1) Res.string.videos_one.text() else Res.string.videos_other.text(videos)
        return Res.string.joined_with_and.text(photoCount, videoCount)
    }
}

sealed interface ParseResult<out T> {
    data object Empty : ParseResult<Nothing>
    data object Invalid : ParseResult<Nothing>
    data class Value<T>(val value: T) : ParseResult<T>

    fun valueOrNull(): T? = (this as? Value<T>)?.value
}
