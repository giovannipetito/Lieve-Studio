package com.petito.lievestudio.application.folder

import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.FolderProblem
import com.petito.lievestudio.application.port.FolderScanResult
import com.petito.lievestudio.application.port.FolderWatcher
import com.petito.lievestudio.application.port.MediaCatalog
import com.petito.lievestudio.application.port.PathPolicy
import com.petito.lievestudio.domain.model.FolderSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** Stato condiviso della cartella: una sola sessione per finestra, osservata dai tre tab. */
sealed interface FolderState {
    data object None : FolderState
    data class Scanning(val folder: Path, val previous: FolderSnapshot?) : FolderState
    data class Ready(val ready: FolderSnapshot) : FolderState
    data class Failed(val folder: Path, val problem: FolderProblem, val detail: String?) : FolderState

    val snapshot: FolderSnapshot?
        get() = when (this) {
            is Ready -> ready
            is Scanning -> previous
            else -> null
        }
}

/**
 * Sessione di cartella della finestra. Ogni scansione incrementa la revisione; il watcher
 * accorpa gli eventi e, se è in corso una scrittura, rimanda la scansione alla sua fine.
 */
@OptIn(FlowPreview::class)
class FolderSession(
    private val catalog: MediaCatalog,
    private val watcher: FolderWatcher,
    private val pathPolicy: PathPolicy,
    private val coordinator: OperationCoordinator,
    private val dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<FolderState>(FolderState.None)
    val state: StateFlow<FolderState> = _state.asStateFlow()

    private val scanMutex = Mutex()
    private var sessionId = 0L
    private var revision = 0L
    private var watchJob: Job? = null

    val currentSnapshot: FolderSnapshot? get() = _state.value.snapshot

    /** Apre una nuova cartella. Restituisce false se il percorso non è una cartella accettabile. */
    suspend fun open(folder: Path): Boolean {
        val canonical = withContext(dispatchers.io) { pathPolicy.canonicalFolder(folder) }
        if (canonical == null) {
            _state.value = FolderState.Failed(folder, FolderProblem.NOT_A_DIRECTORY, null)
            return false
        }
        scanMutex.withLock {
            sessionId += 1
            revision = 0
            watchJob?.cancel()
            _state.value = FolderState.Scanning(canonical, previous = null)
            scanLocked(canonical, previous = null, renamed = emptyMap())
        }
        startWatching(canonical)
        return _state.value is FolderState.Ready
    }

    /** Nuova scansione della stessa cartella: verifica definitiva dopo ogni scrittura. */
    suspend fun refresh(renamed: Map<String, String> = emptyMap()): FolderSnapshot? {
        val folder = when (val s = _state.value) {
            is FolderState.Ready -> s.ready.folder
            is FolderState.Scanning -> s.folder
            is FolderState.Failed -> s.folder
            FolderState.None -> return null
        }
        return scanMutex.withLock {
            val previous = _state.value.snapshot
            scanLocked(folder, previous, renamed)
            _state.value.snapshot
        }
    }

    private suspend fun scanLocked(folder: Path, previous: FolderSnapshot?, renamed: Map<String, String>) {
        revision += 1
        val result = withContext(dispatchers.io) {
            catalog.scan(folder, sessionId, revision, previous, renamed)
        }
        _state.value = when (result) {
            is FolderScanResult.Success -> FolderState.Ready(result.snapshot)
            is FolderScanResult.Failure -> FolderState.Failed(result.folder, result.problem, result.detail)
        }
    }

    private fun startWatching(folder: Path) {
        watchJob = scope.launch {
            watcher.watch(folder).debounce(700).collect {
                // Le scritture dell'app producono eventi: si aspetta la fine del lavoro, poi una scansione finale.
                if (coordinator.isBusy) coordinator.active.first { it == null }
                refresh()
            }
        }
    }

    fun close() {
        watchJob?.cancel()
    }
}
