package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import app.zerohead.mobile.shell.Here

/**
 * The microphone of a field (`VoiceDictateButton.tsx`): records, has the computer write it down and
 * gives the words to [onText]. Not built yet, so it draws nothing.
 */
@Composable
fun DictateButton(here: Here, enabled: Boolean = true, onText: (String) -> Unit) = Unit
