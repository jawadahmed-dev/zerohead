package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

/* The JVM only runs the tests. */

@Composable
actual fun rememberAskToNotify(): suspend () -> Boolean = { true }
