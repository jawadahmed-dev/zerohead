package app.zerohead.mobile.data

import androidx.compose.runtime.Composable
import app.zerohead.mobile.model.UiBlock
import app.zerohead.mobile.rpc.ServerEvent
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

val CompanyApi.uiBlocks: UiBlocksApi get() = UiBlocksApi(this)

class UiBlocksApi internal constructor(private val company: CompanyApi) {
    suspend fun list(task: String? = null): List<UiBlock> = company.read("ui_blocks.list") {
        task?.let { put("task_id", it) }
    }.whole()

    suspend fun resolve(id: String, action: String, answers: JsonObject? = null, selected: List<Int>? = null, force: Boolean = false): JsonObject =
        company.change("ui_blocks.resolve") {
            put("block_id", id)
            put("action", action)
            answers?.let { put("answers", it) }
            selected?.let { put("selected_op_indices", JsonArray(it.map(::JsonPrimitive))) }
            if (force) put("force_on_drift", true)
        }.whole()

    suspend fun toggle(id: String, index: Int, checked: Boolean): UiBlock = company.change("ui_blocks.toggle_check") {
        put("block_id", id)
        put("item_index", index)
        put("checked", checked)
    }.whole()
}

object UiBlockChanges {
    fun list(event: ServerEvent): Boolean = event.name.startsWith("ui_block.")
}

@Composable
fun rememberUiBlocks(here: Here, task: String? = null, ask: Boolean = true): Live<List<UiBlock>> =
    rememberLive(here.computer, here.key("ui-blocks/${task.orEmpty()}"), UiBlockChanges::list, ask = ask) {
        here.api.uiBlocks.list(task)
    }
