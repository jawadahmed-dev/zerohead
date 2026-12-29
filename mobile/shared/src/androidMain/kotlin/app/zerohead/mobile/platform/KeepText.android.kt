package app.zerohead.mobile.platform

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.net.Uri

@Composable
actual fun rememberKeepText(): KeepText {
    val context = LocalContext.current
    val picked = remember { Picked() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { picked.waiting?.complete(it) }
    return remember(context, launcher) {
        KeepText(
            save = { name, text ->
                val place = CompletableDeferred<Uri?>()
                picked.waiting = place
                launcher.launch(name)
                val uri = place.await()
                if (uri != null) withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri)) { "The file could not be written." }.use { it.write(text.encodeToByteArray()) }
                }
                uri != null
            },
            share = { text ->
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                true
            },
            shareWarns = "The app you choose can read the code and may keep it, and some send it on to other devices. Take only one that you trust with it, such as your password manager. Saving it as a file or writing it down is safer.",
        )
    }
}

private class Picked {
    var waiting: CompletableDeferred<Uri?>? = null
}
