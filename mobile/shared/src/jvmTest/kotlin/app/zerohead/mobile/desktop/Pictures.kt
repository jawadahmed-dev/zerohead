package app.zerohead.mobile.desktop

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
