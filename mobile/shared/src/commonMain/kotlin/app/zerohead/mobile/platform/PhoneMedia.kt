package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.zerohead.mobile.lib.PhoneFile

internal data class PhonePicker(val photos: () -> Unit, val documents: (includeDocuments: Boolean) -> Unit, val texts: () -> Unit)

internal val replyFileEndings = listOf("txt", "md", "markdown")

@Composable
internal expect fun rememberPhonePicker(
    onTexts: ((Result<List<PhoneFile>>) -> Unit)? = null,
    onFile: (Result<PhoneFile>) -> Unit = {},
): PhonePicker?

internal interface PhoneRecording {
    suspend fun stop(): PhoneFile
    fun cancel()
}

internal interface PhoneMicrophone {
    suspend fun start(): PhoneRecording
}

@Composable
internal expect fun rememberPhoneMicrophone(): PhoneMicrophone?

@Composable
internal expect fun rememberPhoneFileViewer(): PhoneFileViewer?

internal interface PhoneFileViewer {
    suspend fun view(file: PhoneFile)
    suspend fun share(file: PhoneFile)
}

internal expect suspend fun thumbnail(file: PhoneFile): ImageBitmap?
