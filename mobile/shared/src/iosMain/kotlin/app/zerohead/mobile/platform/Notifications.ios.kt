package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable

/* An iPhone gets no notifications yet: they need an Apple push key (plan/53). */

@Composable
actual fun rememberAskToNotify(): suspend () -> Boolean = { true }
