package app.zerohead.mobile.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.Wide
import app.zerohead.mobile.parts.deskSides
import app.zerohead.mobile.theme.Zh

private val GAP = 16.dp

/** Room over buttons or a field that follow words, in a window. A phone keeps its own. */
@Composable
internal fun Modifier.apart(by: Dp = 12.dp): Modifier = if (Zh.desk) padding(top = by) else this

/** Says how many tiles, each at least [least] wide, stand beside each other in a wide `Screen` here. */
@Composable
internal fun Tiled(modifier: Modifier = Modifier.fillMaxSize(), least: Dp = 232.dp, content: @Composable (columns: Int) -> Unit) = BoxWithConstraints(modifier) {
    content(columnsIn(maxWidth - deskSides(maxWidth, Wide.LIST) * 2, least))
}

internal fun columnsIn(room: Dp, least: Dp) = ((room + GAP) / (least + GAP)).toInt().coerceAtLeast(1)

/** [all] as rows of [columns] tiles of the same width, each as high as it is. */
internal fun <T> LazyListScope.tiles(all: List<T>, columns: Int, key: (T) -> String, tile: @Composable (T) -> Unit) =
    items(all.chunked(columns), { row -> "tiles/${key(row.first())}" }) { row ->
        Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(GAP)) {
            for (one in row) key(key(one)) { Box(Modifier.weight(1f)) { tile(one) } }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
