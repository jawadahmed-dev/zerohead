package app.zerohead.mobile.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.AgentFace
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.lib.Ring
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Alert
import app.zerohead.mobile.parts.AlertTone
import app.zerohead.mobile.parts.Badge
import app.zerohead.mobile.parts.BudgetBar
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.ButtonKind
import app.zerohead.mobile.parts.Card
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Chevron
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Dock
import app.zerohead.mobile.parts.Dot
import app.zerohead.mobile.parts.Empty
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Filter
import app.zerohead.mobile.parts.Filters
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.ListCard
import app.zerohead.mobile.parts.ListRow
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.MarkdownText
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PickRow
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.QuietButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Say
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Switch
import app.zerohead.mobile.parts.Tabs
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.TicketText
import app.zerohead.mobile.parts.Tone
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.WriteBox
import app.zerohead.mobile.parts.rememberWork
import kotlin.test.Test

/** Every part as `mobile/FOUNDATION.md` shows it. Change the two together. */
class PartsTest {
    private val tools = listOf(Option("claude", "Claude Code"), Option("codex", "Codex", note = "Not connected"))

    @Composable
    private fun Page(content: @Composable () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() }

    private fun everyWidth(name: String, height: Int, content: @Composable () -> Unit) {
        for (look in TestLook.entries) onPhone(look, height = height, content = { Themed(look, content) }) { picture("$name-${look.file}") }
        for (scale in listOf(1f, 1.6f)) onPhone(width = 360, height = height, fontScale = scale, content = { Themed(TestLook.CLASSIC_DARK, content) }) {
            picture("$name-360-x$scale")
            check("$name × $scale")
        }
    }

    @Test
    fun wordsAndLists() = everyWidth("parts-lists", 1500) {
        Page {
            Say("Two agents are at work.", "Ada is on the prices, and Bo waits for you.")
            Label("At work")
            ListCard {
                ListRow("Compare the prices", "Ada, 4 min", {}, leading = { AgentFace("a1", "Ada", ring = Ring.WORKING) }, trailing = { Chevron() })
                ListRow("Order the parts", "Waits for you", {}, line = false, leading = { Dot(Tone.YOU) })
            }
            Facts(listOf(Fact("Runs", "3"), Fact("Cost", "$0.42"), Fact("Folder", "/home/jo/projects/robot-arm", long = true)))
            Badge("In review", icon = Lucide.Clock)
            BudgetBar(82, "82% of $50.00 used", warnAt = 80)
            MarkdownText("Nordic is **cheapest**:\n\n- `12.40` each\n- three days")
            Exact("Dear Nordic Parts, we order 40 housings.")
            Note("A quiet line under something.")
            TextLink("See all") {}
        }
    }

    @Test
    fun controls() = everyWidth("parts-controls", 1700) {
        Page {
            MainButton("Approve") {}
            OutlineButton("Reject") {}
            PlainButton("Look first") {}
            QuietButton("Add details", icon = Lucide.Plus) {}
            Actions {
                Button("Save") {}
                Button("Cancel", kind = ButtonKind.GHOST) {}
            }
            IconButton(Lucide.Settings, "Settings") {}
            Field("Name", hint = "Shown in the sidebar.") { Input("Ada", {}, "Name") }
            Field("What it does", error = "Write what it does.") { Input("", {}, "What it does", placeholder = "Writes and answers", rows = 3) }
            Select("Tool", tools, "claude", {})
            Check("Tell me when it is done", true, {})
            Switch("Use every connector", false, {}, note = "This agent only.")
            Choice("Ask me first", "Every time.", picked = true) {}
            Filters(listOf(Filter("open", "Open", 4), Filter("you", "Waiting on you", 1, needsYou = true)), "open", {})
            Tabs(listOf(Option("words", "In words") to Lucide.BookOpen, Option("raw", "Raw") to null), "words", {})
        }
    }

    @Test
    fun statesAndCards() = everyWidth("parts-states", 1500) {
        Page {
            Loading("Reading the tasks…")
            Empty("No routines yet", "A routine gives an agent a task at a set time.") { OutlineButton("New routine") {} }
            Failed("The computer did not answer.", onRetry = {})
            Alert("Saved.", tone = AlertTone.SUCCESS)
            Trouble("The name is taken.")
            Raised { Text("Bo wants to send an order.") }
            Card { Text("A card with a line around it.") }
            SettingsCard("Run limits", Lucide.Gauge, actions = { Actions { Button("Save") {} } }) { SettingRow("At once", "2 runs") { Button("Change") {} } }
        }
    }

    @Test
    fun aDialogAMenuAndTheDock() {
        everyWidth("parts-sheet", 844) {
            var name by remember { mutableStateOf("Packing") }
            val work = rememberWork()
            Sheet(
                "New routine", {}, lead = "Ada gets this task again and again.", busy = work.busy, error = work.error,
                out = { PlainButton("Cancel") {} },
                main = { MainButton("Create", enabled = name.isNotBlank() && !work.busy) { work.run {} } },
            ) {
                TicketText("It starts one run each time.")
                Field("Name") { Input(name, { name = it }, "Name") }
                PickRow("Agent", tools, "claude", {})
            }
        }
        everyWidth("parts-confirm", 844) { ConfirmSheet("Delete this routine?", "Its tasks stay.", "Delete", {}, calm = true) {} }
        everyWidth("parts-menu", 844) {
            Column {
                Column(Modifier.weight(1f)) {
                    Box {
                        IconButton(Lucide.Ellipsis, "More") {}
                        Menu("More", {}, end = false) {
                            MenuItem("Rename", {}, icon = Lucide.Pencil)
                            MenuLine()
                            MenuItem("Archive", {}, icon = Lucide.Archive)
                        }
                    }
                }
                Dock { WriteBox("", {}, "Write to Ada", "Write to Ada", "Send") {} }
            }
        }
    }
}
