package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import app.zerohead.mobile.lib.PhoneFile

@Composable
internal actual fun rememberPhonePicker(onFile: (Result<PhoneFile>) -> Unit): PhonePicker? = null

@Composable
internal actual fun rememberPhoneMicrophone(): PhoneMicrophone? = null

@Composable
internal actual fun rememberPhoneFileViewer(): PhoneFileViewer? = null

internal actual suspend fun thumbnail(file: PhoneFile): androidx.compose.ui.graphics.ImageBitmap? = null
