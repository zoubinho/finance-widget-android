package dev.marketwidget.app

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Drag-to-reorder for watchlist rows inside a LazyColumn that also holds other items. No library:
 * the dragged row follows the finger via [offset]; when its centre passes over another row,
 * [onMove] swaps them in the (on-screen) order and [offset] is corrected so the row stays under
 * the finger. Near the top or bottom edge the list scrolls by itself.
 *
 * Rows are recognised by their LazyColumn key: [rowKey].
 */
class ReorderState(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val edgePx: Float,
    private val onMove: (symbol: String, target: String) -> Unit,
) {
    var dragging by mutableStateOf<String?>(null)
        private set

    /** How far the dragged row is drawn from its slot, in px. */
    var offset by mutableFloatStateOf(0f)
        private set

    private var autoScroll: Job? = null

    fun start(symbol: String) {
        dragging = symbol
        offset = 0f
        autoScroll?.cancel()
        autoScroll = scope.launch { autoScrollWhileDragging() }
    }

    fun drag(dy: Float) {
        if (dragging == null) return
        offset += dy
        swapIfNeeded()
    }

    fun stop() {
        dragging = null
        offset = 0f
        autoScroll?.cancel()
    }

    private fun rowInfo(symbol: String): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey(symbol) }

    private fun swapIfNeeded() {
        val symbol = dragging ?: return
        val current = rowInfo(symbol) ?: return
        val centre = current.offset + offset + current.size / 2f
        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            info.key != current.key && symbolOf(info.key) != null &&
                centre > info.offset && centre < info.offset + info.size
        } ?: return
        onMove(symbol, symbolOf(target.key)!!)
        // Where the row's slot will be after the move; keep it drawn where it is now.
        val newSlot = if (target.index > current.index) target.offset + target.size - current.size else target.offset
        offset += current.offset - newSlot
        // LazyColumn keeps its first visible item fixed; moving that item would jump the list.
        val first = listState.firstVisibleItemIndex
        if (current.index == first || target.index == first) {
            val firstOffset = listState.firstVisibleItemScrollOffset
            scope.launch { listState.scrollToItem(first, firstOffset) }
        }
    }

    private suspend fun autoScrollWhileDragging() {
        while (true) {
            val symbol = dragging ?: return
            val current = rowInfo(symbol)
            val speed = if (current == null) 0f else {
                val info = listState.layoutInfo
                val top = current.offset + offset
                val bottom = top + current.size
                val start = info.viewportStartOffset.toFloat()
                val end = info.viewportEndOffset.toFloat()
                when {
                    top < start + edgePx -> -MAX_SPEED_PX * ((start + edgePx - top) / edgePx).coerceAtMost(1f)
                    bottom > end - edgePx -> MAX_SPEED_PX * ((bottom - end + edgePx) / edgePx).coerceAtMost(1f)
                    else -> 0f
                }
            }
            if (speed != 0f) {
                val moved = listState.scrollBy(speed)
                // The content moved under the finger; the row must not.
                offset += moved
                swapIfNeeded()
            }
            withFrameNanos { }
        }
    }

    companion object {
        private const val ROW_PREFIX = "row:"
        private const val MAX_SPEED_PX = 24f

        fun rowKey(symbol: String) = ROW_PREFIX + symbol

        fun symbolOf(key: Any): String? = (key as? String)?.takeIf { it.startsWith(ROW_PREFIX) }?.removePrefix(ROW_PREFIX)
    }
}
