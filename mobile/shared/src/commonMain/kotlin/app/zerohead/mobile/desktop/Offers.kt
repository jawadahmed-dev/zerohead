package app.zerohead.mobile.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.ControlShape
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.theme.Zh

/** One thing offered over a box that is written in. */
internal class Offer(val title: String, val note: String?, val take: () -> Unit)

/** The list of them. On a computer the one [at] this place is marked, because Enter takes it. */
@Composable
internal fun Offers(offers: List<Offer>, at: Int, take: (Offer) -> Unit) {
    val desk = Zh.desk
    Column(Modifier.heightIn(max = if (desk) 280.dp else 156.dp).verticalScroll(rememberScrollState())) {
        offers.forEachIndexed { place, offer ->
            if (!desk) ListRow(offer.title, offer.note, { take(offer) }, noteLines = 2, line = false)
            else {
                val here = remember { BringIntoViewRequester() }
                if (place == at) LaunchedEffect(Unit) { here.bringIntoView() }
                val back = if (place == at) Modifier.background(Zh.colors.current, ControlShape) else Modifier
                Box(Modifier.fillMaxWidth().bringIntoViewRequester(here).then(back)) {
                    ListRow(offer.title, offer.note, { take(offer) }, noteLines = 1, line = false)
                }
            }
        }
    }
}

/** While there are [count] offers, the arrow keys, Enter, Tab and Esc are theirs and not the text's. */
@Composable
internal fun Modifier.offerKeys(count: Int, at: Int, move: (Int) -> Unit, take: () -> Unit, close: () -> Unit): Modifier {
    val keys = LocalDesk.current?.keys ?: return this
    if (count == 0) return this
    return onPreviewKeyEvent {
        when {
            keys.pressed(Shortcut.DOWN, it) -> true.also { move((at + 1) % count) }
            keys.pressed(Shortcut.UP, it) -> true.also { move((at - 1).mod(count)) }
            keys.pressed(Shortcut.PICK, it) -> true.also { take() }
            keys.pressed(Shortcut.CLOSE, it) -> true.also { close() }
            else -> false
        }
    }
}
