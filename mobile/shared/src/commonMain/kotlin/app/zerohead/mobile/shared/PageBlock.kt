package app.zerohead.mobile.shared

import androidx.compose.foundation.Image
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
import app.zerohead.mobile.data.ChatMediaApi
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.UiBlock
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

@Composable
internal fun PageBlock(here: Here, block: UiBlock, old: Boolean) {
    val title = block.payload.text("title") ?: "Page"
    val about = block.payload.text("about").orEmpty()
    Label(title)
    Note(about)
    if (old || !here.levels.hasPageCards || block.companyId != here.company.id) return
    val media = remember(here.computer, here.company.id) { ChatMediaApi(here.api) }
    val dark = Zh.look.dark
    val pictures = block.payload["pictures"] as? JsonArray
    if (!pictures.isNullOrEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (maxWidth < 520.dp) 360 else 728
        val picture = pictures.filterIsInstance<JsonObject>().firstOrNull {
            it["width"].toString() == width.toString() && it["dark"].toString() == dark.toString()
        }
        val height = picture?.get("height").toString().toIntOrNull()?.takeIf { it in 1..4000 }
        if (height != null) key(media, block.id, width, dark, height) {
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
                            val bytes = media.page(block.id, width, dark)
                            image = withContext(Dispatchers.Default) {
                                require(bytes.size >= 24 && bytes.take(8) == listOf<Byte>(-119,80,78,71,13,10,26,10))
                                require(bytes.dimension(16) == width && bytes.dimension(20) == height)
                                bytes.decodeToImageBitmap()
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // The description and Open remain available independently.
                        }
                    }
                    image?.let { Image(it, null, Modifier.fillMaxSize()) }
                }
            }
        }
    }
}

private fun ByteArray.dimension(start: Int) = (start until start + 4).fold(0) { n, i -> n * 256 + (this[i].toInt() and 255) }
