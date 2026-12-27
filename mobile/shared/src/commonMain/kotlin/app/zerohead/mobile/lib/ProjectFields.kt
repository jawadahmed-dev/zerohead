package app.zerohead.mobile.lib

import kotlinx.serialization.json.*

val sandboxWords = mapOf("local" to "This computer", "docker" to "Docker container", "ssh" to "SSH machine")
val workspaceWords = mapOf("worktree" to "Worktree", "in_place" to "In place")

fun projectBasename(path: String): String {
    val trimmed = path.trim()
    val parts = trimmed.split('/', '\\').filter(String::isNotEmpty)
    if (trimmed.startsWith("\\\\") && parts.size <= 2) return ""
    if (parts.size == 1 && Regex("[a-zA-Z]:").matches(parts.first())) return ""
    return parts.lastOrNull().orEmpty()
}

fun environmentConfig(
    mode: String, existing: JsonObject?, image: String, network: String, host: String, user: String, remotePath: String,
): JsonObject? = when (mode) {
    "docker" -> buildJsonObject {
        put("image", image.trim())
        put("network", network)
        listOf("memory_mb", "cpus", "pids_limit", "extra_mounts").forEach { key ->
            existing?.get(key)?.takeUnless { it == JsonNull }?.let { put(key, it) }
        }
    }
    "ssh" -> buildJsonObject {
        put("host", host.trim())
        if (user.isNotBlank()) put("user", user.trim())
        put("remote_path", remotePath.trim())
        listOf("port", "identity_file").forEach { key ->
            existing?.get(key)?.takeUnless { it == JsonNull }?.let { put(key, it) }
        }
    }
    else -> null
}
