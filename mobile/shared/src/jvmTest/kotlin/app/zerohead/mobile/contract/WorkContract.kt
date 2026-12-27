package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class WorkContract : Contract(
    "Project" to Project.serializer(),
    "SavedLens" to SavedLens.serializer(),
    "LensSection" to LensPart.serializer(),
    "UiBlockPayload" to ViewResult.serializer(),
    "EntityRef" to ViewEntity.serializer(),
    "Attachment" to LibraryAttachment.serializer(),
    "MediaLibraryItem" to MediaItem.serializer(),
    "AttachmentsListCompanyResult" to MediaPageResult.serializer(),
)
