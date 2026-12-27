package app.zerohead.mobile.shared

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.shell.Here

/** Photos, videos and sound picked for something that is not sent yet (`MediaUploads.tsx`). */
@Stable
class Files {
    /** What `staged_upload_ids` takes: only files that are on the computer completely. */
    val ids: List<String> get() = emptyList()

    /** One is still on its way, so nothing may be sent yet. */
    val busy: Boolean get() = false

    val empty: Boolean get() = true

    /** After it was sent. */
    fun clear() = Unit
}

/** [key] names what is being written, so that a switch never shows the files of something else. */
@Composable
fun rememberFiles(here: Here, key: String): Files = remember(here, key) { Files() }

/** Opens the phone's own picker. Not built yet, so it draws nothing. */
@Composable
fun AddFilesButton(files: Files, enabled: Boolean = true) = Unit

/** The picked files, each with its state and a way to take it back. */
@Composable
fun PickedFiles(files: Files) = Unit

/** Files that were sent, which open in full (`AttachmentGallery.tsx`, `AttachmentLightbox.tsx`). */
@Composable
fun Gallery(here: Here, files: List<Attachment>) = Unit
