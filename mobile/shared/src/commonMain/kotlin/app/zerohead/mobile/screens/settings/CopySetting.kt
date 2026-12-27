package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Trouble
import kotlinx.coroutines.delay

@Composable
@Suppress("DEPRECATION")
internal fun CopySetting(label: String, value: String, enabled: Boolean = true) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(value) { mutableStateOf(false) }
    var failed by remember(value) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(2000); copied = false }
    }
    Button(if (copied) "Copied" else label, enabled = enabled, icon = Lucide.Copy) {
        failed = false
        try {
            clipboard.setText(AnnotatedString(value))
            copied = true
        } catch (_: Exception) {
            failed = true
        }
    }
    if (failed) Trouble("Could not copy to clipboard.")
}
