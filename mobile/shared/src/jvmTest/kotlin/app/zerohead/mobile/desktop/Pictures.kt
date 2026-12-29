@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.zerohead.mobile.screens.TestLook
import app.zerohead.mobile.screens.TestPhone

/** Opens a screen in every look and window it has to be right in, checks it and keeps a picture of each. */
internal fun everyWindow(name: String, answers: Map<String, String>, open: TestPhone.(TestDesk) -> Unit) {
    fun one(width: Int, height: Int, look: TestLook, printed: Boolean) = openDesk(answers, look, width, height, if (printed) mapOf("zerohead.design" to "photocopy") else emptyMap()) { at ->
        open(at)
        val words = "$name-$width-${if (printed) "photocopy" else "ashfall"}-${look.file}"
        picture(words)
        check(words)
    }
    for (look in TestLook.entries) for (printed in listOf(false, true)) one(1280, 800, look, printed)
    one(1000, 700, TestLook.LIGHT, false)
    one(1920, 1080, TestLook.DARK, true)
}

/** What stands beside a list, or beside the sections, is the last thing that scrolls. */
internal fun TestPhone.scrollLast(text: String) = waitFor("“$text” in the page") {
    if (has(text)) return@waitFor true
    val lists = ui.onAllNodes(hasScrollToNodeAction())
    try {
        lists[lists.fetchSemanticsNodes().lastIndex].performScroll(text)
        has(text)
    } catch (_: AssertionError) {
        false
    }
}

/** Moves the page until [text], which it has already drawn somewhere below, can be read. */
internal fun TestPhone.bring(text: String) {
    ui.onNode(hasText(text, substring = true)).performScrollTo()
    ui.waitForIdle()
}

private fun SemanticsNodeInteraction.performScroll(text: String) {
    val _ = performScrollToNode(hasText(text, substring = true))
}
