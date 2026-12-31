package app.zerohead.mobile.shared

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.lib.DiffKind
import app.zerohead.mobile.lib.DiffLine
import app.zerohead.mobile.lib.diffLines
import app.zerohead.mobile.lib.diffParts
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.memory.DiffText
import app.zerohead.mobile.theme.Zh

/** A change to say yes to, and how far it was read. A long one comes in parts, so that all of it can be. */
@Stable
internal class Reading private constructor(val parts: List<List<DiffLine>>) {
    constructor(diff: String) : this(diffParts(diffLines(diff)))

    companion object {
        fun plain(text: String) = Reading(diffParts(text.lineSequence().map { DiffLine(DiffKind.SAME, it) }.toList()))
    }

    var part by mutableIntStateOf(0)

    /** The end was on the screen. Until then nobody may say yes. */
    var done by mutableStateOf(parts.size <= 1)
}

@Composable
internal fun WholeChange(reading: Reading, modifier: Modifier = Modifier, plain: Boolean = false) {
    val parts = reading.parts
    val part = reading.part
    if (parts.size <= 1) {
        if (plain) Exact(parts.firstOrNull().orEmpty().joinToString("\n") { it.text }, modifier)
        else DiffText(parts.firstOrNull().orEmpty(), modifier)
        return
    }
    val top = remember { BringIntoViewRequester() }
    // The next part begins where the last one ended, so its end can be seen before its start is there.
    var begun by remember(reading) { mutableIntStateOf(part) }
    var end by remember(reading, part) { mutableStateOf(false) }
    LaunchedEffect(reading, part) {
        if (begun == part) return@LaunchedEffect
        withFrameNanos {}
        top.bringIntoView()
        withFrameNanos {}
        begun = part
    }
    LaunchedEffect(reading, part, begun, end) { if (end && begun == part) reading.done = true }
    Column(modifier.fillMaxWidth()) {
        Note("This is long, so it comes in parts. You can use it once you have read to the end.", Modifier.bringIntoViewRequester(top))
        Text("Part ${part + 1} of ${parts.size}", Modifier.padding(vertical = 8.dp), Zh.type.strong)
        if (plain) Exact(parts[part].joinToString("\n") { it.text }) else DiffText(parts[part])
        if (part == parts.lastIndex) Note("This is the end.", Modifier.padding(top = 8.dp).onGloballyPositioned { end = !it.boundsInWindow().isEmpty })
        Actions {
            if (part > 0) PlainButton("The part before") { reading.part-- }
            if (part < parts.lastIndex) OutlineButton("Go on reading") { reading.part++ }
        }
    }
}

/** The computer left out a text that was too long to send with the other one. This asks for it alone. */
@Composable
internal fun RestOfFile(hash: String?, load: suspend () -> Unit) {
    val work = rememberWork()
    var asked by remember(hash) { mutableStateOf(false) }
    fun ask() = work.run {
        load()
        asked = true
    }
    LaunchedEffect(hash) { ask() }
    when {
        work.error != null -> Failed("All of it could not be loaded.", onRetry = { ask() })
        asked -> Note("The zerohead on the computer is too old to send all of this text. Update it, then decide here.")
        else -> Loading("Loading all of it…")
    }
}
