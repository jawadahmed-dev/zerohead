package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import app.zerohead.mobile.lib.PhoneFile

/** What a test gives as the picked file and the recording. There is no picker or microphone here. */
internal object DesktopMedia {
    var picked: PhoneFile? = null
    var recorded: PhoneFile? = null
}

@Composable
internal actual fun rememberPhonePicker(onFile: (Result<PhoneFile>) -> Unit): PhonePicker? =
    PhonePicker({ DesktopMedia.picked?.let { onFile(Result.success(it)) } }, { DesktopMedia.picked?.let { onFile(Result.success(it)) } })

@Composable
internal actual fun rememberPhoneMicrophone(): PhoneMicrophone? = object : PhoneMicrophone {
    override suspend fun start() = object : PhoneRecording {
        override suspend fun stop(): PhoneFile = checkNotNull(DesktopMedia.recorded) { "Nothing was recorded." }
        override fun cancel() = Unit
    }
}

@Composable
internal actual fun rememberPhoneFileViewer(): PhoneFileViewer? = null

internal actual suspend fun thumbnail(file: PhoneFile): androidx.compose.ui.graphics.ImageBitmap? = null
