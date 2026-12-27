package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberShareFile(): suspend (String, ByteArray) -> Unit =
    { _, _ -> error("Sharing files requires the Android or iPhone app.") }
