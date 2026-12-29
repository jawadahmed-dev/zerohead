package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

/* The desktop app has no notifications yet, so only the tests ask. */

@Composable
actual fun rememberAskToNotify(): suspend () -> Boolean = { true }
