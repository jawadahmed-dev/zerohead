package app.zerohead.mobile.contract

import app.zerohead.mobile.model.HarnessInfo
import app.zerohead.mobile.model.NoticesStatus
import app.zerohead.mobile.model.OpenRouterKeyState
import app.zerohead.mobile.model.OpenRouterStatus
import app.zerohead.mobile.model.ReleaseNoteEntry
import app.zerohead.mobile.model.TelemetryStatus
import app.zerohead.mobile.model.UpdatePhase
import app.zerohead.mobile.model.UpdateStatus
import app.zerohead.mobile.model.WaitingRuns

class InstallContract : Contract(
    "HarnessInfo" to HarnessInfo.serializer(), "HarnessWaiting" to WaitingRuns.serializer(), "OpenRouterKeyState" to OpenRouterKeyState.serializer(),
    "OpenRouterStatus" to OpenRouterStatus.serializer(), "UpdatePhase" to UpdatePhase.serializer(), "ReleaseNoteEntry" to ReleaseNoteEntry.serializer(),
    "UpdateStatus" to UpdateStatus.serializer(), "NoticesStatus" to NoticesStatus.serializer(), "TelemetryStatus" to TelemetryStatus.serializer(),
)
