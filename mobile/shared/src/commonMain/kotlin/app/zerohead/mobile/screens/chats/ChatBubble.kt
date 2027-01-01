package app.zerohead.mobile.screens.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.parts.corner
import app.zerohead.mobile.theme.Zh

/** The owner's words in a soft bubble. A bot's words stand open on the page. */
@Composable
internal fun ChatBubble(owner: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = Zh.colors
    Column(
        if (owner) modifier.background(colors.text.copy(alpha = 0.11f).compositeOver(colors.page), corner(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp)
        else modifier.padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(if (owner) 2.dp else 6.dp),
        content = content,
    )
}
