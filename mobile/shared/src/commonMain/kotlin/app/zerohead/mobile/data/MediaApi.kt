package app.zerohead.mobile.data

import app.zerohead.mobile.model.Attachment
import app.zerohead.mobile.model.LibraryAttachment
import app.zerohead.mobile.model.MediaPageResult
import app.zerohead.mobile.rpc.ServerEvent
import kotlinx.serialization.json.put

val CompanyApi.media get() = MediaApi(this)

data class MediaFilter(val type: String, val source: String, val uploader: String, val query: String, val from: Long?)

class MediaApi internal constructor(private val company: CompanyApi) {
    suspend fun list(filter: MediaFilter, cursor: String? = null): MediaPageResult =
        company.read("attachments.list_company") {
            if (filter.type in listOf("image", "video", "audio") ||
                (filter.type == "document" && Levels(company.computer.server?.apiLevel ?: 0).hasDocumentAttachments)) put("kind", filter.type)
            else put("media_only", filter.type == "all")
            if (filter.source.isNotEmpty()) put("source", filter.source)
            if (filter.uploader == "owner") put("owner_only", true)
            else if (filter.uploader.isNotEmpty()) put("agent_id", filter.uploader)
            if (filter.query.isNotEmpty()) put("query", filter.query)
            filter.from?.let { put("from_ts", it) }
            cursor?.let { put("cursor", it) }
        }.whole()

    suspend fun delete(id: String, chat: String?) {
        if (chat == null) company.change("attachments.delete") { put("attachment_id", id) }
        else company.computer.change("attachments.delete") {
            put("chat_id", chat)
            put("attachment_id", id)
        }
    }
}

object MediaChanges {
    fun list(event: ServerEvent) = event.name.startsWith("attachment.") ||
        event.name == "standalone_chat.attachment_created" || event.name == "standalone_chat.attachment_deleted"
}

/** Pass the library file's metadata on as the shared gallery's attachment model. */
internal fun LibraryAttachment.forGallery(): Attachment =
    WireJson.encodeToJsonElement(LibraryAttachment.serializer(), this).whole()
