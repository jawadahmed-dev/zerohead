package app.zerohead.mobile.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.parts.BackLink
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.platform.OverTheApp
import app.zerohead.mobile.platform.overTheApp
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.io.encoding.Base64

@Composable
internal fun PageBlock(here: Here, block: UiBlock, old: Boolean) {
    val title = block.payload.text("title") ?: "Page"
    val about = block.payload.text("about").orEmpty()
    val desktopLook = Zh.desk
    Label(title, top = if (desktopLook) 26.dp else 0.dp)
    Note(about)
    if (old || !here.levels.hasPageCards || block.companyId != here.company.id) return
    val media = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    val dark = Zh.look.dark
    val printed = Zh.look.printed
    val desktop = Zh.desk
    val maker = pageMaker(here.all.nameOf(block.agentId))
    val text = (15 * LocalDensity.current.fontScale).roundToInt().coerceIn(6, 75)
    var page by remember { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val load: suspend () -> String = {
        val bytes = media.page(block.id)
        withContext(Dispatchers.Default) { offlinePage(bytes, dark, printed, if (desktop) maker else "", text = text) }
    }
    OutlineButton(if (desktop) "Open in browser" else "Open", enabled = !work.busy) {
        work.run { if (desktop) browsePage(load()) else page = load() }
    }
    Trouble(work.error)
    PagePreview(here.key(block.id), dark, printed, text) { media.page(block.id) }
    page?.let { html ->
        Dialog({ page = null }, overTheApp()) {
            OverTheApp()
            Column(Modifier.fillMaxSize().background(Zh.colors.raised).windowInsetsPadding(WindowInsets.safeDrawing)) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    BackLink { page = null }
                    Note(maker)
                    Label(title)
                }
                PageView(html, Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

internal fun pageMaker(name: String): String {
    val clean = name.filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
        .replace(Regex("[\\s\\p{Z}]+"), " ").trim()
    if (clean.isEmpty() || clean == "An agent") return "Made by an agent"
    val short = if (clean.length <= 48) clean else clean.take(47).dropLastWhile { it.isHighSurrogate() } + "…"
    return "Made by your agent $short"
}

internal fun offlinePage(bytes: ByteArray, dark: Boolean, printed: Boolean, maker: String = "", width: Int = 0, text: Int = 15): String {
    require(bytes.size in 1..512 * 1024)
    return PAGE_VIEWER.replace("%THEME%", if (dark) "dark" else "light")
        .replace("%LOOK%", if (printed) "photocopy" else "ashfall")
        .replace("%WIDTH%", width.toString()).replace("%TEXT%", text.toString())
        .replace("%AUTHOR%", Base64.encode(maker.encodeToByteArray()))
        .replace("%SOURCE%", Base64.encode(bytes))
}

@Composable
internal expect fun PageView(html: String, modifier: Modifier)
internal expect suspend fun browsePage(html: String)

// loadData itself is a data URL. Android also asks the client about internal frames.
internal fun localPageResource(scheme: String?) = scheme == "data" || scheme == "about"

internal class PageRenderer {
    var gone by mutableStateOf(false)
        private set

    fun stopped(): Boolean {
        gone = true
        return true // Android must not terminate the app with the renderer.
    }
}
