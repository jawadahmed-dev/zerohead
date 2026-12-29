package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberShareFile(): suspend (String, ByteArray) -> Unit = { name, bytes -> saveAs(name, bytes) }
