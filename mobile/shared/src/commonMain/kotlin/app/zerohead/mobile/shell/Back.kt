package app.zerohead.mobile.shell

import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/** The phone's own way back, while [on]. */
@Composable
fun Back(on: Boolean = true, onBack: () -> Unit) =
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = on, onBackCompleted = onBack)
