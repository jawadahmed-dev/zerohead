package app.zerohead.mobile.screens.start

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.zerohead.mobile.data.CompanyBundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.io.encoding.Base64

@Composable
internal actual fun rememberBundlePicker(onPicked: (Result<CompanyBundle.Archive>) -> Unit): () -> Unit {
    val callback = rememberUpdatedState(onPicked)
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val bundle = withContext(Dispatchers.IO) {
                runCatching {
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
                        if (row.moveToFirst()) row.getString(0) else null
                    } ?: "Company bundle"
                    val bytes = resolver.openInputStream(uri)?.use { it.readBundle() }
                        ?: error("Could not read archive file.")
                    require(bytes.size <= BUNDLE_MAX_BYTES) { "The archive is larger than 1.4 MB." }
                    CompanyBundle.Archive(name, Base64.Default.encode(bytes))
                }
            }
            callback.value(bundle)
        }
    }
    return { picker.launch(arrayOf("application/gzip", "application/x-gzip", "application/x-compressed-tar", "application/octet-stream")) }
}

private fun InputStream.readBundle(): ByteArray {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val size = read(buffer)
        if (size < 0) return bytes.toByteArray()
        require(bytes.size() <= BUNDLE_MAX_BYTES - size) { "The archive is larger than 1.4 MB." }
        bytes.write(buffer, 0, size)
    }
}
