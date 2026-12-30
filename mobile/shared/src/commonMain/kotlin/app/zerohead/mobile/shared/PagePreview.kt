package app.zerohead.mobile.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.roundToInt

internal data class PageSize(val width: Int, val pixels: Int, val text: Int, val dark: Boolean, val printed: Boolean) {
    fun height(css: Int): Int {
        require(css in 1..4000)
        return ((css * pixels + width - 1) / width).also { require(it in 1..16000 && pixels * it <= MAX_PIXELS) }
    }
}

internal const val MAX_PAGE_PNG = 16 * 1024 * 1024
private const val MAX_PIXELS = 8 * 1024 * 1024
internal fun interface PagePainter {
    suspend fun draw(source: ByteArray, size: PageSize): ByteArray?
}

@Composable
internal expect fun pagePainter(): PagePainter?

internal val LocalPagePainter = compositionLocalOf<PagePainter?> { null }

// The helper has no authority over the allocation. Check the PNG header before decoding.
internal fun checkedPicture(bytes: ByteArray, size: PageSize): ImageBitmap {
    fun number(start: Int) = (start until start + 4).fold(0) { n, i -> n * 256 + (bytes[i].toInt() and 255) }
    require(bytes.size in 33..MAX_PAGE_PNG && number(0) == 0x89504e47.toInt() && number(4) == 0x0d0a1a0a)
    require(number(8) == 13 && number(12) == 0x49484452 && number(16) == size.pixels)
    val height = number(20)
    require(height in 1..minOf(16000, (4000 * size.pixels + size.width - 1) / size.width))
    require(height * size.pixels <= MAX_PIXELS)
    return bytes.decodeToImageBitmap().also { require(it.width == size.pixels && it.height == height) }
}

private data class Key(val opening: PageOpening, val id: String, val size: PageSize)
private val turn = Mutex()
private val cache = linkedMapOf<Key, ImageBitmap>()
private val localOpening = compositionLocalOf<PageOpening?> { null }

internal class PageOpening(val list: LazyListState? = null) {
    var middle = 0f
    private val heights = mutableMapOf<Pair<String, PageSize>, Int>()
    fun height(id: String, size: PageSize) = heights[id to size]
    fun close() { cache.keys.removeAll { it.opening === this } }

    // Access on the app thread. Only fetching and drawing suspend. Cancellation on scroll
    // is not a failure. A failed page gets another chance only in a new opening or size.
    suspend fun picture(id: String, size: PageSize, painter: PagePainter, source: suspend () -> ByteArray): ImageBitmap? = turn.withLock {
        val key = Key(this, id, size)
        if (height(id, size) == 0) return@withLock null
        val image = cache.remove(key) ?: try {
            withTimeoutOrNull(10_000) {
                val bytes = painter.draw(source(), size) ?: return@withTimeoutOrNull null
                withContext(Dispatchers.Default) { checkedPicture(bytes, size) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        heights[id to size] = image?.height ?: 0
        if (image != null) {
            cache[key] = image
            while (cache.values.sumOf { it.width * it.height * 4L } > 32L * 1024 * 1024) cache.remove(cache.keys.first())
        }
        image
    }
}

@Composable
private fun rememberOpening(list: LazyListState?): PageOpening {
    val opening = remember(list) { PageOpening(list) }
    DisposableEffect(opening) { onDispose { opening.close() } }
    return opening
}

@Composable
internal fun PageConversation(list: LazyListState, content: @Composable () -> Unit) {
    val opening = rememberOpening(list)
    Box(Modifier.fillMaxSize().onGloballyPositioned { opening.middle = it.boundsInWindow().center.y }) {
        CompositionLocalProvider(localOpening provides opening, content)
    }
}

@Composable
internal fun PagePreview(id: String, dark: Boolean, printed: Boolean, text: Int, source: suspend () -> ByteArray) {
    val painter = LocalPagePainter.current ?: pagePainter() ?: return
    val opening = localOpening.current ?: rememberOpening(null)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val size = PageSize(maxWidth.value.roundToInt(), constraints.maxWidth, text, dark, printed)
        if (size.width !in 1..4096 || size.pixels !in 1..4096) return@BoxWithConstraints
        var height by remember(opening, id, size) { mutableStateOf(opening.height(id, size)) }
        var visible by remember { mutableStateOf(false) }
        var top by remember { mutableStateOf(0f) }
        var image by remember(opening, id, size, visible) { mutableStateOf<ImageBitmap?>(null) }
        val space = height?.let { with(density) { it.toDp() } } ?: 1.dp
        Box(Modifier.fillMaxWidth().height(space).onGloballyPositioned {
            visible = !it.boundsInWindow().isEmpty
            top = it.positionInWindow().y
        }) {
            image?.let { Image(it, null, Modifier.fillMaxSize().testTag("page-picture")) }
        }
        if (visible && height != 0) LaunchedEffect(opening, id, size, lifecycle, painter) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val picture = opening.picture(id, size, painter, source)
                val next = picture?.height ?: 0
                val delta = next - (height ?: with(density) { 1.dp.roundToPx() })
                val list = opening.list
                // A reversed list pins its bottom row. If this preview grows below the
                // reader, add its growth to the offset in the very same remeasure.
                if (list != null && delta > 0 && top > opening.middle && (list.canScrollBackward || list.canScrollForward)) {
                    list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + delta)
                }
                height = next
                image = picture
            }
        }
    }
}
