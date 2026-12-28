package app.zerohead.mobile.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.icons.Icon
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Finger
import app.zerohead.mobile.parts.IconButton
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Menu
import app.zerohead.mobile.parts.MenuItem
import app.zerohead.mobile.parts.MenuLabel
import app.zerohead.mobile.parts.MenuLine
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Sheet
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.press
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.search.CaptureRoute
import app.zerohead.mobile.screens.search.SearchRoute
import app.zerohead.mobile.screens.start.NewCompanyRoute
import app.zerohead.mobile.screens.tasks.NewTaskRoute
import app.zerohead.mobile.theme.Zh

/** Words in the bars stay in their row. Everything under them grows as far as the owner set it. */
@Composable
internal fun BarScale(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f)), content = content)
}

/** The top of the app or of a conversation, up to the edge of the phone (`.side`). */
@Composable
fun TopSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(Zh.colors.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
    content = content,
)

/** The mark: two peaks holding a dot. The dot is water while any agent runs. */
@Composable
fun Mark(running: Boolean, modifier: Modifier = Modifier) {
    val colors = Zh.colors
    val dot by animateColorAsState(if (running) colors.water else colors.textMuted)
    val ink = colors.text
    Canvas(modifier.size(22.dp)) {
        scale(size.width / 24, Offset.Zero) {
            val peaks = Path().apply {
                moveTo(2f, 19f)
                lineTo(8.5f, 7.5f)
                lineTo(12f, 13.5f)
                lineTo(15.5f, 6f)
                lineTo(22f, 19f)
            }
            drawPath(peaks, ink, style = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(dot, 1.7f, Offset(12f, 7.2f))
        }
    }
}

/** The company, search, a note, a new task, and everything that is not at the bottom. */
@Composable
internal fun TopOfApp(here: Here) = TopSurface {
    BarScale {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(0.dp), Alignment.CenterVertically) {
            CompanyButton(here, Modifier.weight(1f))
            val ink = Zh.colors.textSecondary
            IconButton(Lucide.Search, "Search workspace", color = ink, size = 20.dp) { here.go(SearchRoute) }
            IconButton(Lucide.NotebookPen, "Capture", color = ink, size = 20.dp) { here.go(CaptureRoute) }
            IconButton(Lucide.Plus, "New task", color = ink, size = 20.dp) { here.go(NewTaskRoute()) }
            MoreButton(here)
        }
    }
}

/** "AR" for "Acme Robotics", "A" for "Acme". */
internal fun companyInitials(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "?" }

@Composable
fun CompanyButton(here: Here, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val colors = Zh.colors
    Box(modifier, Alignment.CenterStart) {
        Row(
            Modifier.press { open = true }.semantics(mergeDescendants = true) { contentDescription = "Switch company, now ${here.company.name}" }
                .heightIn(min = Finger).padding(horizontal = 6.dp),
            Arrangement.spacedBy(8.dp),
            Alignment.CenterVertically,
        ) {
            Box(Modifier.size(26.dp).background(colors.action, RoundedCornerShape(8.dp)), Alignment.Center) {
                Text(companyInitials(here.company.name), Modifier.semantics { hideFromAccessibility() }, Zh.type.small.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight(700)), colors.actionText)
            }
            Text(
                here.company.name, Modifier.weight(1f, fill = false).semantics { hideFromAccessibility() },
                Zh.type.cardTitle, maxLines = 1,
            )
            Icon(Lucide.ChevronsUpDown, size = 14.dp, color = colors.textMuted)
        }
        if (open) {
            Menu("Companies", { open = false }, end = false, minWidth = 220.dp) {
                CompanyItems(here, { renaming = true }) { open = false }
            }
        }
    }
    if (renaming) RenameCompany(here) { renaming = false }
}

/** The companies of the computer and what can be done with this one, for a [Menu]. */
@Composable
fun ColumnScope.CompanyItems(here: Here, onRename: () -> Unit, onClose: () -> Unit) {
    MenuLabel("Companies")
    for (company in here.companies) {
        val on = company.id == here.company.id
        MenuItem(company.name, { onClose(); if (!on) here.choose(company.id) }, current = on, check = true)
    }
    MenuLine()
    MenuItem("Rename company", { onClose(); onRename() }, Lucide.Pencil)
    MenuItem("New company", { onClose(); here.go(NewCompanyRoute) }, Lucide.Plus)
}

@Composable
fun RenameCompany(here: Here, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(here.company.name) }
    val work = rememberWork()
    Sheet(
        "Rename company", onClose, busy = work.busy, error = work.error,
        out = { PlainButton("Cancel", enabled = !work.busy, onClick = onClose) },
        main = {
            MainButton(if (work.busy) "Saving…" else "Save name", enabled = !work.busy && name.isNotBlank()) {
                work.run {
                    here.api.rename(name.trim())
                    onClose()
                }
            }
        },
    ) {
        Field("Company name", error = if (name.isBlank()) "Company name is required." else null) { Input(name, { name = it }, "Company name", enabled = !work.busy) }
    }
}
