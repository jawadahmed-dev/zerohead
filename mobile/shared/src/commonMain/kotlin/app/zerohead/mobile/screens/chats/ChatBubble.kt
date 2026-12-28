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
import app.zerohead.mobile.parts.CardShape
import app.zerohead.mobile.theme.Zh

@Composable
internal fun ChatBubble(owner: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val colors = Zh.colors
    val background = if (owner) colors.text.copy(alpha = 0.15f).compositeOver(colors.page) else colors.raised
    Column(
        modifier.background(background, CardShape).padding(horizontal = 13.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}
