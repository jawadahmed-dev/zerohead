package app.zerohead.mobile.data

import app.zerohead.mobile.model.FsDirEntry
import app.zerohead.mobile.model.FsListDirsResult
import kotlinx.serialization.json.put

val Computer.folders get() = FolderApi(this)

class FolderApi internal constructor(private val computer: Computer) {
    suspend fun list(path: String?, hidden: Boolean, query: String?): FsListDirsResult =
        computer.read("fs.list_dirs") {
            path?.let { put("path", it) }
            put("show_hidden", hidden)
            query?.let { put("query", it) }
        }.whole()

    suspend fun create(parent: String, name: String): FsDirEntry =
        computer.change("fs.create_dir") {
            put("parent", parent)
            put("name", name)
        }.field("entry")
}
