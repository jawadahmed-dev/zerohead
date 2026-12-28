package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.lib.SubscriptionLeft
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingLines
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh

/** What is left of each subscription. Only of a tool that reports it: the others have no line, because nobody knows. */
@Composable
internal fun SubscriptionsCard(here: Here, tools: List<SubscriptionLeft>) = SettingLines {
    for (tool in tools) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tool.name, style = Zh.type.strong)
        for (part in tool.windows) {
            val words = "${if (part.left > 0) "${part.left}% left" else "Used up"} until ${part.until}"
            Note(words, color = Zh.colors.textSecondary)
            BudgetBar(part.left, "${tool.name}, $words")
        }
    }
    Beside {
        Note("As each tool last said it.")
        TextLink("All of it") { here.go(UsageRoute) }
    }
}
