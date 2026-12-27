package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.shell.Here

/** A model with its level of effort. Null is the tool's default. */
data class ModelChoice(val model: String? = null, val effort: String? = null)

/**
 * A line that shows the model and its effort, and opens the picker (`UnifiedModelSelector.tsx`).
 * One press saves both together through [onPick]. [adapter] is the tool's wire name.
 */
@Composable
fun ModelRow(here: Here, label: String, adapter: String, value: ModelChoice, enabled: Boolean = true, onPick: (ModelChoice) -> Unit) {
    // Not built yet: it says what is set and offers nothing.
    Facts(listOf(Fact(label, listOfNotNull(value.model ?: "Default", value.effort).joinToString(", "))))
}
