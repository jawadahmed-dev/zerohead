package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class WorkContract : Contract(
    "Project" to Project.serializer(),
    "SavedLens" to SavedLens.serializer(),
    "ProjectsInspectGitResult" to ProjectGit.serializer(),
    "EnvironmentsCheckResult" to EnvironmentCheck.serializer(),
    "CompanySettings" to WorkSettings.serializer(),
    "Routine" to Routine.serializer(),
    "NextStep" to NextStep.serializer(),
    "Occasion" to Occasion.serializer(),
    "OccasionStep" to OccasionStep.serializer(),
    "StepsOfTaskResult" to StepsOfTask.serializer(),
    "RoutineSchedule" to RoutineSchedule.serializer(),
    "Activity" to ActivityEntry.serializer(),
    "LensSection" to LensPart.serializer(),
    "UiBlockPayload" to ViewResult.serializer(),
    "EntityRef" to ViewEntity.serializer(),
    "Attachment" to LibraryAttachment.serializer(),
    "MediaLibraryItem" to MediaItem.serializer(),
    "AttachmentsListCompanyResult" to MediaPageResult.serializer(),
)
