package app.zerohead.mobile.parts

import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.channels.Channel

/** How many things of a list the first picture has, how many each next one adds, and when all may come. */
private const val FIRST = 3
private const val MORE = 2
private const val ENOUGH = 14

/**
 * A window shows many rows at once, and drawn all in one picture they hold it for a tenth of a second when a
 * screen opens. So they come over a few pictures, from where the list begins, and nothing that is there
 * moves. Only while something is held back is another picture asked for.
 */
@Stable
internal class Arriving(at: Int) {
    private var most by mutableIntStateOf(at)
    private val cut = Channel<Unit>(Channel.CONFLATED)

    /** All of [count] things are there. */
    fun has(count: Int) = count <= most

    /** [content] as far as it has come. */
    fun some(scope: LazyListScope, content: LazyListScope.() -> Unit) {
        val most = most
        if (most == Int.MAX_VALUE) return scope.content()
        val part = Part(scope, most)
        part.content()
        if (part.isCut) cut.trySend(Unit)
    }

    /** All of it may come now. */
    fun finish() {
        most = Int.MAX_VALUE
    }

    suspend fun run() {
        for (one in cut) {
            withFrameNanos {}
            if (most >= ENOUGH) finish() else most += MORE
        }
    }

    private class Part(private val whole: LazyListScope, private var left: Int) : LazyListScope {
        var isCut = false
            private set

        private fun take(count: Int): Int {
            val now = minOf(count, left)
            left -= now
            if (now < count) isCut = true
            return now
        }

        override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
            if (take(1) == 1) whole.item(key, contentType, content)
        }

        override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
            val now = take(count)
            if (now > 0) whole.items(now, key, contentType, itemContent)
        }
    }
}

/** [whole]: all of it at once, because it does not open where it begins. A phone never waits. */
@Composable
internal fun rememberArriving(list: LazyListState, key: Any? = null, whole: Boolean = false): Arriving {
    val desk = Zh.desk
    val arriving = remember(list, key) { Arriving(if (!desk || whole || list.firstVisibleItemIndex > 0) Int.MAX_VALUE else FIRST) }
    LaunchedEffect(arriving) { arriving.run() }
    return arriving
}
