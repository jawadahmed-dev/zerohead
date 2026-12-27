package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

@Composable
internal expect fun rememberShareFile(): suspend (String, ByteArray) -> Unit
