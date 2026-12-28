package app.zerohead.mobile.lib

internal const val MIB = 1024 * 1024
internal const val MEDIA_CHUNK = 512 * 1024
// The computer holds at most this many uploads open at once.
internal const val MEDIA_SELECTION_LIMIT = 16
internal const val MAX_MEDIA_BYTES = 50 * MIB
internal const val MAX_RECORDING_BYTES = 10 * MIB

private val images = setOf("png", "jpg", "jpeg", "webp", "gif")
private val videos = setOf("mp4", "webm", "mov")
private val audio = setOf("mp3", "wav", "ogg", "opus", "m4a", "flac")
internal val documentTypes = mapOf(
    "application/pdf" to "pdf",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
    "text/plain" to "txt", "text/markdown" to "md", "text/csv" to "csv",
)

internal fun documentLabel(mime: String?) = when (val ext = documentTypes[mime]) {
    "txt" -> "Text"
    "md" -> "Markdown"
    null -> "Document"
    else -> ext.uppercase()
}

/** The same media accepted by the web composer. The computer validates magic bytes separately. */
internal fun mediaKind(name: String, mime: String, bytes: Int, documents: Boolean = false): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    val type = mime.substringBefore(';').trim().lowercase()
    val unknown = type.isEmpty() || type == "application/octet-stream"
    require(type != "image/svg+xml" && extension !in setOf("svg", "svgz")) {
        "SVG files are not allowed; convert to PNG or WebP first."
    }
    require(bytes > 0) { "This file is empty." }
    return when {
        type in setOf("image/png", "image/jpeg", "image/webp", "image/gif") || (unknown && extension in images) -> {
            require(bytes <= 10 * MIB) { "Images must be 10 MiB or smaller." }
            "image"
        }
        type in setOf("video/mp4", "video/webm", "video/quicktime") || (unknown && extension in videos) -> {
            require(bytes <= MAX_MEDIA_BYTES) { "Videos must be 50 MiB or smaller." }
            "video"
        }
        type in setOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/ogg", "audio/opus", "audio/mp4",
            "audio/x-m4a", "audio/webm", "audio/flac", "audio/x-flac") || (unknown && extension in audio) -> {
            require(bytes <= 25 * MIB) { "Audio files must be 25 MiB or smaller." }
            "audio"
        }
        documents && (type in documentTypes || ((unknown || type in setOf("application/vnd.ms-excel", "text/x-markdown", "application/zip")) &&
            (extension in documentTypes.values || extension == "markdown"))) -> {
            require(bytes <= 25 * MIB) { "Documents must be 25 MiB or smaller." }
            "document"
        }
        documents -> error("Choose a picture, video, audio file, PDF, XLSX, CSV, TXT or Markdown file.")
        else -> error("Choose a PNG, JPEG, WebP, GIF, MP4, WebM, MOV, MP3, WAV, Ogg, Opus, M4A or FLAC file.")
    }
}

internal data class PhoneFile(val name: String, val mime: String, val bytes: ByteArray)

internal fun fileName(name: String, mime: String): String {
    val extension = when (mime) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "video/quicktime" -> "mov"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "audio/mpeg" -> "mp3"
        "audio/mp4", "audio/x-m4a" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/opus" -> "opus"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/flac", "audio/x-flac" -> "flac"
        "audio/webm" -> "webm"
        else -> documentTypes[mime] ?: "bin"
    }
    val safe = name.map { if (it.isLetterOrDigit() || it in " ._-") it else '_' }.joinToString("")
        .trim('.', ' ').take(110).ifBlank { "Attachment" }
    return if (safe.endsWith(".$extension", ignoreCase = true)) safe else "$safe.$extension"
}
