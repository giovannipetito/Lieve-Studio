package com.petito.lievestudio.application.operation

import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.strings.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicLong

enum class OperationKind(val label: Localized) {
    RENAME(Res.string.operation_rename.text()),
    UNDO_RENAME(Res.string.operation_rename_undo.text()),
    RECOVERY(Res.string.operation_rename_recovery.text()),
    DATES(Res.string.operation_dates.text()),
    CONVERSION(Res.string.operation_convert.text()),
    COMPRESSION(Res.string.operation_compress.text()),
}

data class ActiveOperation(val id: Long, val kind: OperationKind)

class OperationBusyException(val active: ActiveOperation?) :
    IllegalStateException("Un'altra operazione di scrittura è in corso: ${active?.kind}")

/**
 * Coordinatore unico delle scritture: impedisce due lavori simultanei e rilascia il blocco
 * anche in caso di eccezione o annullamento.
 */
class OperationCoordinator {
    private val mutex = Mutex()
    private val ids = AtomicLong(0)
    private val _active = MutableStateFlow<ActiveOperation?>(null)
    val active: StateFlow<ActiveOperation?> = _active.asStateFlow()

    val isBusy: Boolean get() = _active.value != null

    suspend fun <T> runExclusive(kind: OperationKind, block: suspend (ActiveOperation) -> T): T {
        if (!mutex.tryLock()) throw OperationBusyException(_active.value)
        val op = ActiveOperation(ids.incrementAndGet(), kind)
        _active.value = op
        try {
            return block(op)
        } finally {
            _active.value = null
            mutex.unlock()
        }
    }
}
