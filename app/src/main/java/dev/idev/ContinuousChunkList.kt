package dev.idev

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect

internal data class ScrollChunk<T>(val items: List<T>, val more: Boolean)

private const val RETAIN_NEIGHBORS = 2

/**
 * A lazy list of a chunked, stable source. The UI never exposes page controls.
 * Only visible/prefetched and nearby chunks are kept; returning to evicted rows reloads them.
 * Supply a bounded list height, a key for each query/version, and a loader that doesn't block Main.
 */
@Composable
internal fun <T> ContinuousChunkList(
    sourceKey: Any?,
    chunkSize: Int,
    modifier: Modifier,
    state: LazyListState? = null,
    emptyText: String = "No items",
    load: suspend (page: Int) -> ScrollChunk<T>,
    row: @Composable (T) -> Unit,
) {
    require(chunkSize in 1..512)
    val scroll = state ?: key(sourceKey) { rememberLazyListState() }
    val fetch by rememberUpdatedState(load)
    val pages = remember(sourceKey, chunkSize, scroll) { mutableStateMapOf<Int, List<T>>() }
    val failures = remember(sourceKey, chunkSize, scroll) { mutableStateMapOf<Int, Boolean>() }
    val restoreIndex = remember(sourceKey, scroll) { scroll.firstVisibleItemIndex }
    val maxPage = (Int.MAX_VALUE - chunkSize - 1) / chunkSize
    var ceiling by remember(sourceKey, chunkSize, scroll) {
        mutableIntStateOf(
            if (restoreIndex == 0) 0 else (restoreIndex / chunkSize + 1).coerceAtMost(maxPage) * chunkSize
        )
    }
    var end by remember(sourceKey, chunkSize, scroll) { mutableStateOf<Int?>(null) }
    var retry by remember(sourceKey, scroll) { mutableIntStateOf(0) }
    var triedRestore by remember(sourceKey, chunkSize, scroll) { mutableStateOf(false) }

    LaunchedEffect(sourceKey, chunkSize, scroll) {
        snapshotFlow {
            // Read both bounds from one layout snapshot. During a jump the requested
            // scroll index can update ahead of the visible-items layout.
            val visible = scroll.layoutInfo.visibleItemsInfo
            val first = visible.firstOrNull()?.index ?: scroll.firstVisibleItemIndex
            val last = visible.lastOrNull()?.index ?: first
            val highest = end?.let { ((it - 1).coerceAtLeast(0) / chunkSize) }
                ?: (ceiling / chunkSize).coerceAtMost(maxPage)
            val front = (first / chunkSize).coerceAtMost(highest)
            val near = (last.toLong() + minOf(6, chunkSize / 2)) / chunkSize
            (front..minOf(highest.toLong(), near).toInt().coerceAtLeast(front)) to retry
        }.collect { (wanted, _) ->
            val retainFrom = (wanted.first - RETAIN_NEIGHBORS).coerceAtLeast(0)
            val retainThrough = wanted.last + RETAIN_NEIGHBORS
            pages.keys.filter { it !in retainFrom..retainThrough }.forEach { pages.remove(it) }
            failures.keys.filter { it !in retainFrom..retainThrough }.forEach { failures.remove(it) }
            for (page in wanted) {
                val start = page * chunkSize
                if (page in pages || page in failures || end?.let { start >= it } == true) continue
                try {
                    val result = fetch(page)
                    currentCoroutineContext().ensureActive()
                    check(result.items.size <= chunkSize && (!result.more || result.items.size == chunkSize))
                    if (!triedRestore && restoreIndex > 0 && start > 0 && result.items.isEmpty() && pages.isEmpty()) {
                        // The source shrank while we were away. Recover to its first available row.
                        triedRestore = true
                        ceiling = 0
                        scroll.scrollToItem(0)
                        break
                    }
                    triedRestore = true
                    pages[page] = result.items
                    val next = start + result.items.size
                    if (!result.more) end = next
                    ceiling = maxOf(ceiling, next)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failures[page] = true
                }
            }
        }
    }

    val dataCount = end ?: ceiling
    fun retryPage(page: Int) {
        failures.remove(page)
        retry++
    }
    LazyColumn(
        modifier.testTag("continuous.list"),
        state = scroll,
    ) {
        items(dataCount, key = { it }) { index ->
            val page = index / chunkSize
            val item = pages[page]?.getOrNull(index % chunkSize)
            if (item != null) {
                row(item)
            } else if (page in failures &&
                (index % chunkSize == 0 || index == scroll.firstVisibleItemIndex)) {
                ScrollLoadStatus("Couldn't load items.") { retryPage(page) }
            } else {
                Spacer(Modifier.fillMaxWidth().height(48.dp))
            }
        }
        // The footer becomes a real row on append. Keeping its index as the key
        // prevents LazyColumn from trying to hold the viewport at a moving footer.
        item(key = dataCount) {
            val knownEnd = end
            val page = dataCount / chunkSize
            when {
                knownEnd != null -> ScrollLoadStatus(if (knownEnd == 0) emptyText else "End of list")
                page in failures -> ScrollLoadStatus("Couldn't load items.") { retryPage(page) }
                else -> ScrollLoadStatus("Loading…")
            }
        }
    }
}

@Composable
private fun ScrollLoadStatus(status: String, retry: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            status,
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (retry != null) TextButton(retry, Modifier.testTag("continuous.retry")) { Text("Retry") }
    }
}
