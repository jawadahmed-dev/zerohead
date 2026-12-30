package app.zerohead.mobile.data

import app.zerohead.mobile.lib.MAX_MEDIA_BYTES
import app.zerohead.mobile.lib.MAX_RECORDING_BYTES
import app.zerohead.mobile.lib.MEDIA_CHUNK
import app.zerohead.mobile.lib.PhoneFile
import app.zerohead.mobile.lib.fileName
import app.zerohead.mobile.lib.mediaKind
import app.zerohead.mobile.model.Attachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonElement
import kotlin.coroutines.coroutineContext
import kotlin.io.encoding.Base64

internal class ChatMediaApi(private val company: CompanyApi) {
    internal val computer get() = company.computer

    /** Adds a file to a task that exists already. It wakes nobody. */
    suspend fun attach(file: PhoneFile, task: String, progress: (Int) -> Unit) {
        val id = stage(file, task, progress)
        try {
            computer.change("attachments.upload_finish") { put("upload_id", id) }
        } catch (problem: Throwable) {
            abortAttachment(id)
            throw problem
        }
    }

    suspend fun stage(file: PhoneFile, task: String? = null, progress: (Int) -> Unit): String {
        val kind = mediaKind(file.name, file.mime, file.bytes.size, Levels(computer.server?.apiLevel ?: 0).hasDocumentAttachments)
        val start = company.change("attachments.upload_start") {
            put("kind", kind)
            task?.let { put("task_id", it) }
            put("file_name", file.name)
            put("total_bytes", file.bytes.size)
        }
        val id = start.field<String>("upload_id")
        try {
            upload(file.bytes, start.field("chunk_size"), progress) { offset, data ->
                computer.change("attachments.upload_chunk") {
                    put("upload_id", id)
                    put("offset", offset)
                    put("data_base64", data)
                }.field("received_bytes")
            }
            return id
        } catch (problem: Throwable) {
            abortAttachment(id)
            throw problem
        }
    }

    suspend fun abortAttachment(id: String) = discard {
        computer.change("attachments.upload_abort") { put("upload_id", id) }
    }

    suspend fun attachment(file: Attachment): PhoneFile = download(file.title, MAX_MEDIA_BYTES) { offset ->
        computer.read("attachments.read") {
            val chat = file.chatId
            if (chat == null) put("company_id", company.id) else put("chat_id", chat)
            put("attachment_id", file.id)
            put("offset", offset)
            put("limit", MEDIA_CHUNK)
        }
    }

    suspend fun page(id: String, width: Int, dark: Boolean, photocopy: Boolean): ByteArray {
        val file = download("Page", if (width == 0) MEDIA_CHUNK else 12 * 1024 * 1024) { offset ->
            company.read("ui_blocks.read_page") {
                put("block_id", id)
                put("width", width)
                put("dark", dark)
                put("photocopy", photocopy)
                put("offset", offset)
            }
        }
        require(file.mime == if (width == 0) "application/octet-stream" else "image/png") { "Unexpected page file." }
        return file.bytes
    }

    private suspend fun download(title: String, limit: Int, read: suspend (Int) -> JsonElement): PhoneFile {
        var offset = 0
        var bytes: ByteArray? = null
        var mime = ""
        do {
            val part = read(offset)
            val total = part.field<Int>("total_bytes")
            require(total in 1..limit) { "This file is too large to open." }
            val all = bytes ?: ByteArray(total).also {
                bytes = it
                mime = part.field("mime_type")
            }
            val start = part.field<Int>("offset")
            val count = part.field<Int>("bytes_read")
            val done = part.field<Boolean>("done")
            require(start == offset && count in 1..minOf(MEDIA_CHUNK, total - offset) && total == all.size &&
                done == (offset + count == total)) { "Incomplete attachment." }
            val encoded = part.field<String>("data_base64")
            val chunk = withContext(Dispatchers.Default) { Base64.decode(encoded) }
            require(chunk.size == count) { "Incomplete attachment." }
            chunk.copyInto(all, offset)
            offset += count
        } while (!done)
        return PhoneFile(fileName(title, mime), mime, checkNotNull(bytes))
    }

    suspend fun voiceReady(): Boolean = computer.read("voice.status").field("ready")

    suspend fun transcribe(file: PhoneFile, seconds: Int, progress: (Int) -> Unit): String {
        require(file.bytes.isNotEmpty()) { "The recording was empty. Try recording again." }
        require(file.bytes.size <= MAX_RECORDING_BYTES) { "Recordings must be 10 MiB or smaller." }
        val start = company.change("capture.audio_start") {
            put("file_name", file.name)
            put("mime_type", file.mime)
            put("duration_s", seconds)
            put("total_bytes", file.bytes.size)
        }
        val id = start.field<String>("upload_id")
        try {
            upload(file.bytes, start.field("chunk_size"), progress) { offset, data ->
                computer.change("capture.audio_chunk") {
                    put("upload_id", id)
                    put("offset", offset)
                    put("data_base64", data)
                }.field("received_bytes")
            }
            return company.change("capture.audio_finish") { put("upload_id", id) }.field<String>("transcript").trim()
        } catch (problem: Throwable) {
            discard { computer.change("capture.audio_abort") { put("upload_id", id) } }
            throw problem
        }
    }

    private suspend fun upload(bytes: ByteArray, size: Int, progress: (Int) -> Unit, send: suspend (Int, String) -> Int) {
        require(size > 0) { "Invalid upload chunk size." }
        val step = minOf(size, MEDIA_CHUNK)
        for (offset in bytes.indices step step) {
            coroutineContext.ensureActive()
            val end = minOf(offset + step, bytes.size)
            val data = withContext(Dispatchers.Default) { Base64.encode(bytes, offset, end) }
            require(send(offset, data) == end) { "Incomplete upload chunk." }
            progress((end * 100L / bytes.size).toInt())
        }
    }

    private suspend inline fun discard(crossinline abort: suspend () -> Unit) {
        withContext(NonCancellable) { withTimeoutOrNull(5_000) { runCatching { abort() } } }
    }
}
