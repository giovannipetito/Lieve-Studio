package com.petito.lievestudio.ui.numbering

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.petito.lievestudio.domain.model.MediaId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Movimento minimo prima che una pressione sulla riga diventi un trascinamento. */
private val DragThreshold = 4.dp

/** Oltre metà riga lo scambio avviene; il margine evita che due righe si alternino sul confine. */
private const val SWAP_FRACTION = 0.55f

/** Velocità massima dello scorrimento automatico, in righe al secondo. */
private const val MAX_ROWS_PER_SECOND = 18f
private const val SETTLE_MS = 140

/**
 * Riordino delle righe durante il trascinamento. La riga presa è disegnata sopra la lista a [top];
 * nella lista resta il suo posto vuoto, che si sposta non appena la riga ne copre un altro.
 * Il rilascio non cambia l'ordine: porta solo la riga sul posto già assegnato.
 */
internal class RowReorder(
    private val list: LazyListState,
    private val order: () -> List<MediaId>,
    private val move: (MediaId, Int) -> Unit,
    private val scope: CoroutineScope,
) {
    /** Riga staccata dalla lista: resta impostata anche durante l'assestamento finale. */
    var liftedId by mutableStateOf<MediaId?>(null)
        private set

    /** Vero solo finché il pulsante è premuto. */
    var dragging by mutableStateOf(false)
        private set

    /** Bordo superiore della riga staccata, in pixel dall'inizio dell'area visibile. */
    var top by mutableFloatStateOf(0f)
        private set

    private var grabOffset = 0f
    private var pointerY = 0f
    private var settling: Job? = null

    private val rowPx: Int get() = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
    private val viewportPx: Int get() = list.layoutInfo.viewportSize.height
    private val scrollPx: Int get() = list.firstVisibleItemIndex * rowPx + list.firstVisibleItemScrollOffset

    fun start(downY: Float): Boolean {
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { downY >= it.offset && downY < it.offset + it.size } ?: return false
        val id = order().getOrNull(item.index) ?: return false
        settling?.cancel()
        grabOffset = downY - item.offset
        pointerY = downY
        top = item.offset.toFloat()
        liftedId = id
        dragging = true
        return true
    }

    fun dragTo(y: Float) {
        pointerY = y
        update()
    }

    fun end() {
        if (!dragging) return
        dragging = false
        settling = scope.launch {
            val index = order().indexOf(liftedId)
            if (index >= 0) animate(top, (index * rowPx - scrollPx).toFloat(), animationSpec = tween(SETTLE_MS)) { v, _ -> top = v }
            liftedId = null
        }
    }

    /** Con la riga spinta oltre un bordo la lista scorre, tanto più in fretta quanto più è oltre. */
    suspend fun autoScroll() {
        var last = withFrameNanos { it }
        while (dragging) {
            withFrameNanos { now ->
                val seconds = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                last = now
                val wanted = pointerY - grabOffset
                val beyond = when {
                    wanted < 0f -> wanted
                    wanted + rowPx > viewportPx -> wanted + rowPx - viewportPx
                    else -> 0f
                }
                if (dragging && beyond != 0f && rowPx > 0) {
                    list.dispatchRawDelta((beyond / rowPx).coerceIn(-1f, 1f) * MAX_ROWS_PER_SECOND * rowPx * seconds)
                }
                // Anche a cursore fermo: la lista può scorrere (automaticamente o con la rotella).
                if (dragging) update()
            }
        }
    }

    private fun update() {
        val id = liftedId ?: return
        val row = rowPx
        val ids = order()
        val current = ids.indexOf(id)
        if (row == 0 || current < 0) return
        val lastSlotTop = ids.lastIndex * row - scrollPx
        top = (pointerY - grabOffset).coerceIn(0f, minOf(viewportPx - row, lastSlotTop).coerceAtLeast(0).toFloat())
        val center = top + scrollPx + row / 2f
        if (abs(center - (current + 0.5f) * row) < row * SWAP_FRACTION) return
        val target = (center / row).toInt().coerceIn(0, ids.lastIndex)
        if (target != current) move(id, target)
    }
}

/** Il trascinamento parte da qualunque punto della riga, solo con il pulsante principale. */
internal fun Modifier.reorderRows(reorder: RowReorder, enabled: Boolean): Modifier = pointerInput(reorder, enabled) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = true)
        if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        var started = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (!started) {
                    if (abs(change.position.y - down.position.y) < DragThreshold.toPx()) continue
                    if (!reorder.start(down.position.y)) break
                    started = true
                }
                reorder.dragTo(change.position.y)
                change.consume()
            }
        } finally {
            if (started) reorder.end()
        }
    }
}
