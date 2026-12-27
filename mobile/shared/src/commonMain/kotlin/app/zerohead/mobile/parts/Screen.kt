package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.theme.Zh

/** The room on both sides of a screen (`.home-body` on a phone). */
val Sides = 16.dp

/**
 * One screen: a list that scrolls, and a [dock] that stays under it. [onBack] draws the way back
 * over it, as the pages for one thing have it (`.back-link`), with [backTo] as its words.
 */
@Composable
fun Screen(
    onBack: (() -> Unit)? = null,
    backTo: String = "Back",
    state: LazyListState = rememberLazyListState(),
    dock: (@Composable ColumnScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state,
            PaddingValues(Sides, if (onBack != null) 6.dp else 20.dp, Sides, if (dock != null) 14.dp else 32.dp),
        ) {
            if (onBack != null) item(key = "back") { BackLink(backTo, onBack) }
            content()
        }
        dock?.invoke(this)
    }
}

@Composable
fun BackLink(text: String = "Back", onBack: () -> Unit) {
    val muted = Zh.colors.textMuted
    CenterLine(Modifier.press(onClick = onBack)) {
        Icon(Lucide.ArrowLeft, size = 15.dp, color = muted)
        Text(text, style = Zh.type.button.copy(fontWeight = Zh.type.body.fontWeight), color = muted)
    }
}
