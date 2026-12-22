package com.petito.lievestudio.presentation.window

import com.petito.lievestudio.application.folder.ClassifyFolderDrop
import com.petito.lievestudio.application.folder.FolderDropResult
import com.petito.lievestudio.application.folder.FolderSession
import com.petito.lievestudio.application.folder.FolderState
import com.petito.lievestudio.application.folder.PickFolder
import com.petito.lievestudio.application.numbering.RecoverInterruptedRename
import com.petito.lievestudio.application.numbering.RenameHistory
import com.petito.lievestudio.application.operation.OperationCoordinator
import com.petito.lievestudio.application.port.AppDispatchers
import com.petito.lievestudio.application.port.ExternalTool
import com.petito.lievestudio.application.port.FolderProblem
import com.petito.lievestudio.application.port.JournalState
import com.petito.lievestudio.application.port.ThemePreference
import com.petito.lievestudio.application.port.ToolInventory
import com.petito.lievestudio.application.preferences.ThemeSettings
import com.petito.lievestudio.presentation.common.Format
import com.petito.lievestudio.presentation.common.FolderChangeGuard
import com.petito.lievestudio.presentation.common.MessageCenter
import com.petito.lievestudio.presentation.common.MessageKind
import com.petito.lievestudio.presentation.common.Navigation
import com.petito.lievestudio.presentation.common.SafeCanceller
import com.petito.lievestudio.presentation.common.Tab
import com.petito.lievestudio.presentation.common.UiMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.nio.file.Path

enum class FolderStatus { NONE, SCANNING, READY, EMPTY, NO_MEDIA, FAILED }

data class FolderUi(
    val status: FolderStatus = FolderStatus.NONE,
    val name: String? = null,
    val path: String? = null,
    val totalFiles: Int = 0,
    val photos: Int = 0,
    val videos: Int = 0,
    val excluded: Int = 0,
    val readOnly: Boolean = false,
    val problem: String? = null,
) {
    val summary: String
        get() = when (status) {
            FolderStatus.NONE -> "Nessuna cartella selezionata"
            FolderStatus.SCANNING -> "Analisi della cartella…"
            FolderStatus.EMPTY -> "La cartella è vuota"
            FolderStatus.NO_MEDIA -> "Nessun formato riconosciuto" + if (excluded > 0) " · ${Format.files(excluded)} esclusi" else ""
            FolderStatus.FAILED -> problem ?: "Cartella non disponibile"
            FolderStatus.READY -> "${Format.files(totalFiles)}  •  ${Format.mediaSummary(photos, videos)}" +
                if (readOnly) "  •  sola lettura" else ""
        }
}

data class RecoveryUi(val records: List<JournalState>, val running: Boolean = false) {
    val lines: List<String>
        get() = records.flatMap { s ->
            s.record.entries.map { e -> "${s.record.folder}: ${e.tempName} / ${e.targetName} → ${e.originalName}" }
        }
}

data class PendingFolderChange(val path: Path, val warnings: List<String>)

data class CloseRequest(val operationLabel: String, val cancellable: Boolean, val closing: Boolean = false)

data class WindowUiState(
    val tab: Tab = Tab.NUMBERING,
    /** null = tema di sistema, nessuna scelta esplicita salvata. */
    val theme: ThemePreference? = null,
    val folder: FolderUi = FolderUi(),
    val activeOperation: String? = null,
    val message: UiMessage? = null,
    val pendingFolderChange: PendingFolderChange? = null,
    val closeRequest: CloseRequest? = null,
    val exitNow: Boolean = false,
    val recovery: RecoveryUi? = null,
    val missingTools: List<String> = emptyList(),
)

/**
 * Controller della finestra: cartella condivisa, tab, tema, operazione globale e messaggi.
 * I controller dei tab osservano la stessa sessione: nessuna copia indipendente dell'inventario.
 */
class WindowController(
    private val session: FolderSession,
    private val coordinator: OperationCoordinator,
    private val themeSettings: ThemeSettings,
    private val pickFolder: PickFolder,
    private val classifyDrop: ClassifyFolderDrop,
    private val history: RenameHistory,
    private val recovery: RecoverInterruptedRename,
    private val tools: ToolInventory,
    private val navigation: Navigation,
    private val messages: MessageCenter,
    private val guards: List<FolderChangeGuard>,
    private val cancellers: List<SafeCanceller>,
    dispatchers: AppDispatchers,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val _state = MutableStateFlow(WindowUiState(theme = themeSettings.theme.value))
    val state: StateFlow<WindowUiState> = _state.asStateFlow()

    init {
        scope.launch {
            combine(session.state, coordinator.active, navigation.tab, messages.message, themeSettings.theme) { folder, op, tab, msg, theme ->
                Triple(folderUi(folder), op?.kind?.label, Triple(tab, msg, theme))
            }.collect { (folder, op, rest) ->
                _state.update { it.copy(folder = folder, activeOperation = op, tab = rest.first, message = rest.second, theme = rest.third) }
                // Chiusura richiesta durante un lavoro: si esce appena il lavoro termina.
                val close = _state.value.closeRequest
                if (op == null && close?.closing == true) _state.update { it.copy(exitNow = true) }
            }
        }
        scope.launch {
            val pending = runCatching { recovery.pending() }.getOrDefault(emptyList())
            if (pending.isNotEmpty()) _state.update { it.copy(recovery = RecoveryUi(pending)) }
        }
        scope.launch {
            val missing = ExternalTool.entries.filter { !tools.status(it).available }.map { it.displayName }
            _state.update { it.copy(missingTools = missing) }
        }
    }

    fun selectTab(tab: Tab) = navigation.select(tab)

    fun setTheme(theme: ThemePreference) {
        themeSettings.set(theme).onFailure {
            messages.show("Non è stato possibile salvare il tema. La scelta vale per questa sessione.", MessageKind.WARNING)
        }
    }

    fun dismissMessage(id: Long) = messages.dismiss(id)

    fun browse() {
        if (!canChangeFolder()) return
        scope.launch {
            val current = session.currentSnapshot?.folder
            val picked = pickFolder(current) ?: return@launch // annullare lascia la cartella precedente
            requestFolder(picked)
        }
    }

    /** Rilascio sulla testata: una sola cartella cambia contesto. */
    fun dropOnHeader(paths: List<Path>) {
        when (val r = classifyDrop(paths)) {
            is FolderDropResult.Folder -> if (canChangeFolder()) requestFolder(r.path)
            FolderDropResult.NotAFolder -> messages.show("Trascina una cartella, non un singolo file.", MessageKind.WARNING)
            FolderDropResult.Ambiguous -> messages.show("Rilascia una sola cartella alla volta.", MessageKind.WARNING)
        }
    }

    private fun canChangeFolder(): Boolean {
        if (coordinator.isBusy) {
            messages.show("Attendi la fine dell'operazione in corso prima di cambiare cartella.", MessageKind.WARNING)
            return false
        }
        return true
    }

    private fun requestFolder(path: Path) {
        val same = session.currentSnapshot?.folder == path
        val warnings = if (same) emptyList() else guards.mapNotNull { it.folderChangeWarning() }
        if (warnings.isNotEmpty()) {
            _state.update { it.copy(pendingFolderChange = PendingFolderChange(path, warnings)) }
        } else {
            open(path)
        }
    }

    fun confirmFolderChange() {
        val pending = _state.value.pendingFolderChange ?: return
        _state.update { it.copy(pendingFolderChange = null) }
        open(pending.path)
    }

    fun cancelFolderChange() = _state.update { it.copy(pendingFolderChange = null) }

    private fun open(path: Path) {
        scope.launch {
            history.clear()
            session.open(path)
        }
    }

    fun refresh() {
        scope.launch { session.refresh() }
    }

    // ------------------------------------------------------------ Chiusura

    /** true se la finestra può chiudersi subito. */
    fun requestClose(): Boolean {
        val op = coordinator.active.value ?: return true
        val cancellable = op.kind.name == "COMPRESSION" || op.kind.name == "DATES"
        _state.update { it.copy(closeRequest = CloseRequest(op.kind.label, cancellable)) }
        return false
    }

    fun keepWaiting() = _state.update { it.copy(closeRequest = null) }

    /** Annulla in modo sicuro (FFmpeg terminato, date fermate tra un file e l'altro) poi chiude. */
    fun cancelAndClose() {
        _state.update { it.copy(closeRequest = it.closeRequest?.copy(closing = true)) }
        cancellers.forEach { it.cancelSafely() }
        scope.launch {
            coordinator.active.first { it == null }
            _state.update { it.copy(exitNow = true) }
        }
    }

    /** Per la rinomina: attendere il completamento, poi chiudere. */
    fun closeWhenDone() {
        _state.update { it.copy(closeRequest = it.closeRequest?.copy(closing = true)) }
        scope.launch {
            coordinator.active.first { it == null }
            _state.update { it.copy(exitNow = true) }
        }
    }

    // ------------------------------------------------------------ Recupero rinomina interrotta

    fun recoverAll() {
        val rec = _state.value.recovery ?: return
        _state.update { it.copy(recovery = rec.copy(running = true)) }
        scope.launch {
            val residual = rec.records.flatMap { recovery.recover(it).residual }
            _state.update { it.copy(recovery = null) }
            if (residual.isEmpty()) {
                messages.show("Nomi originali ripristinati.", MessageKind.SUCCESS)
            } else {
                messages.show(
                    "Ripristino incompleto. Alcuni file hanno ancora nomi temporanei: " +
                        residual.joinToString { "${it.currentName} → ${it.originalName}" },
                    MessageKind.ERROR,
                )
            }
            session.refresh()
        }
    }

    /** Il registro resta: il recupero verrà riproposto al prossimo avvio. */
    fun postponeRecovery() = _state.update { it.copy(recovery = null) }

    fun close() {
        session.close()
        scope.cancel()
    }

    private fun folderUi(state: FolderState): FolderUi = when (state) {
        FolderState.None -> FolderUi()
        is FolderState.Scanning -> state.previous?.let { snapshotUi(it).copy(status = FolderStatus.SCANNING) }
            ?: FolderUi(FolderStatus.SCANNING, state.folder.fileName?.toString(), state.folder.toString())
        is FolderState.Failed -> FolderUi(
            status = FolderStatus.FAILED,
            name = state.folder.fileName?.toString(),
            path = state.folder.toString(),
            problem = when (state.problem) {
                FolderProblem.PERMISSION_DENIED -> "Permesso negato: non posso leggere questa cartella."
                FolderProblem.DISCONNECTED -> "Unità disconnessa o cartella non raggiungibile."
                FolderProblem.NOT_FOUND -> "La cartella non esiste più."
                FolderProblem.NOT_A_DIRECTORY -> "Il percorso non è una cartella."
                FolderProblem.UNKNOWN -> "Cartella non leggibile" + (state.detail?.let { ": $it" } ?: ".")
            },
        )
        is FolderState.Ready -> snapshotUi(state.ready)
    }

    private fun snapshotUi(s: com.petito.lievestudio.domain.model.FolderSnapshot): FolderUi {
        val status = when {
            s.items.isEmpty() && s.excluded.none { it.reason != com.petito.lievestudio.domain.model.ExclusionReason.HIDDEN } -> FolderStatus.EMPTY
            s.items.isEmpty() -> FolderStatus.NO_MEDIA
            else -> FolderStatus.READY
        }
        return FolderUi(
            status = status,
            name = s.folderName,
            path = s.folder.toString(),
            totalFiles = s.items.size,
            photos = s.photoCount,
            videos = s.videoCount,
            excluded = s.excluded.count { it.reason != com.petito.lievestudio.domain.model.ExclusionReason.HIDDEN },
            readOnly = !s.writable,
        )
    }
}
