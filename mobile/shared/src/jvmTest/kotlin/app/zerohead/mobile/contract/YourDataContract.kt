package app.zerohead.mobile.contract

import app.zerohead.mobile.model.AgentsHold
import app.zerohead.mobile.model.AgentsHoldStatus
import app.zerohead.mobile.model.BackupPart
import app.zerohead.mobile.model.BackupPlan
import app.zerohead.mobile.model.BackupRename
import app.zerohead.mobile.model.BackupStatus
import app.zerohead.mobile.model.OutsideFolder
import app.zerohead.mobile.model.RestoreCheck
import app.zerohead.mobile.model.RestoreChecklist
import app.zerohead.mobile.model.SuggestedPassword
import app.zerohead.mobile.model.TaskPatchFile

class YourDataContract : Contract(
    "OutsideFolder" to OutsideFolder.serializer(), "BackupPart" to BackupPart.serializer(), "BackupRename" to BackupRename.serializer(),
    "TaskPatchFile" to TaskPatchFile.serializer(), "BackupPlan" to BackupPlan.serializer(), "RestoreCheck" to RestoreCheck.serializer(),
    "BackupStatus" to BackupStatus.serializer(), "RestoreChecklist" to RestoreChecklist.serializer(), "AgentsHold" to AgentsHold.serializer(),
    "AgentsHoldStatus" to AgentsHoldStatus.serializer(), "SuggestedPassword" to SuggestedPassword.serializer(),
)
