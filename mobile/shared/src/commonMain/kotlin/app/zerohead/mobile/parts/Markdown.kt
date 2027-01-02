package app.zerohead.mobile.parts

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zerohead.mobile.theme.Zh
import com.mikepenz.markdown.compose.LocalBulletListHandler
import com.mikepenz.markdown.compose.LocalOrderedListHandler
import com.mikepenz.markdown.compose.Markdown
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownListItems
import com.mikepenz.markdown.compose.elements.listDepth
import com.mikepenz.markdown.model.DefaultMarkdownColors
import com.mikepenz.markdown.model.DefaultMarkdownTypography
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.model.markdownAnimations
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.parseMarkdown
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import org.intellij.markdown.MarkdownTokenTypes.Companion.LIST_BULLET
import org.intellij.markdown.MarkdownTokenTypes.Companion.LIST_NUMBER

/** Only these open. A page an agent wrote may name any other kind of address. */
internal fun safeAddress(raw: String): String? = raw.trim().takeIf { address ->
    address.none { it.isISOControl() } && Regex("^(https?://|mailto:)\\S+$", RegexOption.IGNORE_CASE).matches(address)
}

/**
 * What an agent or the owner wrote, as the web's `SafeMarkdown` draws it. A picture in it is not
 * fetched, because that would tell its server that it was read.
 */
@Composable
fun MarkdownText(
    text: String, modifier: Modifier = Modifier,
    /** Follows an address that is one of the app's own, and says whether it was. */
    onLink: ((String) -> Boolean)? = null,
    /** A page that is read, with titles of its own. */
    reads: Boolean = false,
    chat: Boolean = false,
) {
    val colors = Zh.colors
    val type = Zh.type
    val opens = LocalUriHandler.current
    val own by rememberUpdatedState(onLink)
    val safely = remember(opens) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (own?.invoke(uri) != true) safeAddress(uri)?.let(opens::openUri)
            }
        }
    }
    val body = type.body.copy(fontSize = if (reads) 15.sp else 14.sp, lineHeight = if (reads) 24.sp else 22.75.sp, color = colors.text)
    val head = (if (reads) type.label.copy(color = colors.text) else body.copy(fontWeight = FontWeight(600))).copy(lineHeight = 1.35.sp * 20)
    val code = type.code.copy(fontSize = 12.sp, lineHeight = 19.5.sp, color = colors.text)
    CompositionLocalProvider(LocalUriHandler provides safely) {
        Selectable(modifier) {
            val inks = DefaultMarkdownColors(
                text = colors.text, codeBackground = colors.hover, inlineCodeBackground = colors.hover, dividerColor = colors.line, tableBackground = colors.hover,
                highlightText = colors.text, highlightBackground = colors.current,
            )
            val sizes = DefaultMarkdownTypography(
                h1 = head.copy(fontSize = 20.sp), h2 = head.copy(fontSize = 18.sp), h3 = head.copy(fontSize = 16.sp, lineHeight = 24.sp),
                h4 = head.copy(fontSize = 14.sp, lineHeight = 20.sp), h5 = head.copy(fontSize = 14.sp, lineHeight = 20.sp), h6 = head.copy(fontSize = 14.sp, lineHeight = 20.sp),
                text = body, code = code, inlineCode = body.copy(fontFamily = type.code.fontFamily, fontSize = 12.sp), quote = body.copy(color = colors.textSecondary),
                paragraph = body, ordered = body, bullet = body, list = body, table = body,
                textLink = TextLinkStyles(SpanStyle(fontWeight = FontWeight(500), textDecoration = TextDecoration.Underline),
                    // Turned around while the keyboard is on it.
                    focusedStyle = SpanStyle(color = Zh.colors.page, background = Zh.colors.text)),
            )
            val room = markdownPadding(block = 5.dp, list = 2.dp, listItemTop = 2.dp, listItemBottom = 2.dp, codeBlock = PaddingValues(12.dp))
            // Parsed once and at once: a message that gets its height a moment later moves what is being read.
            val components = if (Zh.desk) markedLists() else markdownComponents()
            val drawing = if (chat) markdownComponents(table = { ChatTable(it) }, orderedList = components.orderedList, unorderedList = components.unorderedList) else components
            if (Zh.desk) Markdown(parsed(text), inks, sizes, padding = room, animations = markdownAnimations { this }, components = drawing)
            else Markdown(text, colors = inks, typography = sizes, padding = room, components = drawing)
        }
    }
}

/** The dots and numbers of a list are not selected with it: copied, each would stand on a line of its own. */
@Composable
private fun markedLists() = markdownComponents(
    orderedList = { list ->
        val mark = LocalOrderedListHandler.current
        MarkdownListItems(list.content, list.node, list.listDepth) { index, number, child ->
            DisableSelection { Text(mark.transform(LIST_NUMBER, child?.getUnescapedTextInNode(list.content), index, number, list.listDepth), style = list.typography.ordered) }
        }
    },
    unorderedList = { list ->
        val mark = LocalBulletListHandler.current
        MarkdownListItems(list.content, list.node, list.listDepth) { index, number, child ->
            DisableSelection { Text(mark.transform(LIST_BULLET, child?.getUnescapedTextInNode(list.content), index, number, list.listDepth), style = list.typography.bullet) }
        }
    },
)

private const val KEPT = 400
private val kept = LinkedHashMap<String, State>()

/** Only from the main thread. The oldest goes first, so a long chat does not keep all of itself. */
private fun parsed(text: String): State {
    kept.remove(text)?.let {
        kept[text] = it
        return it
    }
    if (kept.size >= KEPT) kept.remove(kept.keys.first())
    return parseMarkdown(text).also { kept[text] = it }
}
