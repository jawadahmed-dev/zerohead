package app.zerohead.mobile.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.io.encoding.Base64

@Composable
internal fun PageBlock(here: Here, block: UiBlock, old: Boolean) {
    val title = block.payload.text("title") ?: "Page"
    val about = block.payload.text("about").orEmpty()
    Label(title)
    Note(about)
    if (old || !here.levels.hasPageCards || block.companyId != here.company.id) return
    val media = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    val dark = Zh.look.dark
    val printed = Zh.look.printed
    val desktop = Zh.desk
    val maker = pageMaker(here.all.nameOf(block.agentId))
    val pictures = block.payload["pictures"] as? JsonArray
    if (!pictures.isNullOrEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (maxWidth < 520.dp) 360 else 728
        val choices = remember(pictures, width, dark, printed) {
            pictures.filterIsInstance<JsonObject>().mapNotNull {
                if (it["width"].toString() != width.toString() || it["dark"].toString() != dark.toString()) return@mapNotNull null
                val height = it["height"].toString().toIntOrNull()?.takeIf { h -> h in 1..4000 } ?: return@mapNotNull null
                (it["photocopy"].toString() == "true") to height
            }.distinctBy { it.first }.sortedBy { it.first != printed }
        }
        // Only remember failed reads in this opening. Try the other look, then give the
        // space back to the conversation. Reopening starts with the best match again.
        var attempt by remember(media, block.id, width, dark, choices) { mutableStateOf(0) }
        val (photocopy, height) = choices.getOrNull(attempt) ?: return@BoxWithConstraints
        key(media, block.id, width, dark, photocopy, height) {
            var visible by remember { mutableStateOf(false) }
            // Reserve the complete layout before the first read. Leaving the viewport cancels
            // that read and releases the decoded image even in a long, non-lazy conversation.
            Box(Modifier.fillMaxWidth().height(maxWidth * (height.toFloat() / width)).onGloballyPositioned {
                visible = !it.boundsInWindow().isEmpty
            }) {
                if (visible) {
                    var image by remember { mutableStateOf<ImageBitmap?>(null) }
                    LaunchedEffect(Unit) {
                        try {
                            val bytes = media.page(block.id, width, dark, photocopy)
                            image = withContext(Dispatchers.Default) {
                                require(bytes.size >= 24 && bytes.take(8) == listOf<Byte>(-119,80,78,71,13,10,26,10))
                                require(bytes.dimension(16) == width && bytes.dimension(20) == height)
                                bytes.decodeToImageBitmap()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            attempt++
                        }
                    }
                    image?.let { Image(it, null, Modifier.fillMaxSize()) }
                }
            }
        }
    }
    var page by remember { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val load: suspend () -> String = {
        val bytes = media.page(block.id, 0, dark, printed)
        withContext(Dispatchers.Default) { offlinePage(bytes, dark, printed, if (desktop) maker else "") }
    }
    OutlineButton(if (desktop) "Open in browser" else "Open", enabled = !work.busy) {
        work.run { if (desktop) browsePage(load()) else page = load() }
    }
    Trouble(work.error)
    page?.let { html ->
        Dialog({ page = null }, overTheApp()) {
            OverTheApp()
            Column(Modifier.fillMaxSize().background(Zh.colors.raised).windowInsetsPadding(WindowInsets.safeDrawing)) {
                BackLink { page = null }
                Note(maker)
                Label(title)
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

internal fun offlinePage(bytes: ByteArray, dark: Boolean, printed: Boolean, maker: String = ""): String {
    require(bytes.size in 1..512 * 1024)
    return PAGE_VIEWER.replace("%THEME%", if (dark) "dark" else "light")
        .replace("%LOOK%", if (printed) "photocopy" else "ashfall")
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

private fun ByteArray.dimension(start: Int) = (start until start + 4).fold(0) { n, i -> n * 256 + (this[i].toInt() and 255) }
