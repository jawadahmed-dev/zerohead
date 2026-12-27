package app.zerohead.mobile.contract

import app.zerohead.mobile.model.ActivityEntry
import app.zerohead.mobile.model.EnvironmentCheck
import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.ProjectGit
import app.zerohead.mobile.model.Routine
import app.zerohead.mobile.model.RoutineSchedule
import app.zerohead.mobile.model.SavedLens
import app.zerohead.mobile.model.WorkSettings

class WorkContract : Contract(
    "Project" to Project.serializer(),
    "SavedLens" to SavedLens.serializer(),
    "ProjectsInspectGitResult" to ProjectGit.serializer(),
    "EnvironmentsCheckResult" to EnvironmentCheck.serializer(),
    "CompanySettings" to WorkSettings.serializer(),
    "Routine" to Routine.serializer(),
    "RoutineSchedule" to RoutineSchedule.serializer(),
    "Activity" to ActivityEntry.serializer(),
)
