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
 * Drag-to-reorder for watchlist rows inside a LazyColumn that also holds other items. No library.
 *
 * The dragged row's on-screen top ([top], viewport coordinates) follows the finger and nothing
 * else; it is drawn at that position by translating it from wherever its slot currently is
 * ([offset], read at draw time). When its centre passes over another row, [onMove] moves it there
 * in the on-screen order. Further moves wait until the list has been laid out with the last one:
 * pointer events arrive faster than frames, and measuring against a stale layout would swap back.
 * Near the top or bottom edge the list scrolls by itself; the row stays under the finger.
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

    private var startTop = 0f
    private var dragged by mutableFloatStateOf(0f)

    /** LazyColumn index the dragged row moves to with the last [onMove], until layout shows it there. */
    private var awaitIndex: Int? = null
    private var autoScroll: Job? = null

    private val top: Float get() = startTop + dragged

    /** Translation that draws the dragged row at [top]. Reads layout state: call it at draw time. */
    val offset: Float
        get() {
            val symbol = dragging ?: return 0f
            val slot = rowInfo(symbol) ?: return 0f
            return top - slot.offset
        }

    fun start(symbol: String) {
        val info = rowInfo(symbol) ?: return
        dragging = symbol
        startTop = info.offset.toFloat()
        dragged = 0f
        awaitIndex = null
        autoScroll?.cancel()
        autoScroll = scope.launch { autoScrollWhileDragging() }
    }

    fun drag(dy: Float) {
        if (dragging == null) return
        dragged += dy
        moveIfNeeded()
    }

    fun stop() {
        dragging = null
        dragged = 0f
        awaitIndex = null
        autoScroll?.cancel()
    }

    private fun rowInfo(symbol: String): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey(symbol) }

    private fun moveIfNeeded() {
        val symbol = dragging ?: return
        val current = rowInfo(symbol) ?: return
        awaitIndex?.let { if (current.index != it) return else awaitIndex = null }
        val centre = top + current.size / 2f
        val target = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
            info.key != current.key && symbolOf(info.key) != null &&
                centre > info.offset && centre < info.offset + info.size
        } ?: return
        // LazyColumn keeps its first visible item fixed; moving that item would jump the list.
        val first = listState.firstVisibleItemIndex
        val keepScroll = current.index == first || target.index == first
        val firstOffset = listState.firstVisibleItemScrollOffset
        onMove(symbol, symbolOf(target.key)!!)
        awaitIndex = target.index
        if (keepScroll) scope.launch { listState.scrollToItem(first, firstOffset) }
    }

    private suspend fun autoScrollWhileDragging() {
        while (true) {
            val symbol = dragging ?: return
            val size = rowInfo(symbol)?.size
            val speed = if (size == null) 0f else {
                val info = listState.layoutInfo
                val start = info.viewportStartOffset.toFloat()
                val end = info.viewportEndOffset.toFloat()
                when {
                    top < start + edgePx -> -MAX_SPEED_PX * ((start + edgePx - top) / edgePx).coerceAtMost(1f)
                    top + size > end - edgePx -> MAX_SPEED_PX * ((top + size - end + edgePx) / edgePx).coerceAtMost(1f)
                    else -> 0f
                }
            }
            // The row keeps its place on screen (under the finger) while the content moves.
            if (speed != 0f && listState.scrollBy(speed) != 0f) moveIfNeeded()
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
