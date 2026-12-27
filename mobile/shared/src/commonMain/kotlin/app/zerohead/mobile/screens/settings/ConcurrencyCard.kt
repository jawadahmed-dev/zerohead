package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.shell.Here

@Composable
internal fun ConcurrencyCard(here: Here) = RunLimitCard(
    here,
    title = "Runs at once",
    icon = Lucide.Layers,
    label = "Maximum concurrent runs",
    note = "Lowering this does not stop running agents.",
    interval = "at once",
    field = "max_runs",
    flag = "--max-runs",
    variable = "ZEROHEAD_MAX_RUNS",
    read = { RunLimit(it.maxRuns, it.defaultMaxRuns, it.minMaxRuns, it.maxMaxRuns, it.maxRunsSource) },
)
