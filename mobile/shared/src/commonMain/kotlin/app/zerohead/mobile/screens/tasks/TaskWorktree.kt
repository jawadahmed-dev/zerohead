package app.zerohead.mobile.screens.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.data.TaskChanges
import app.zerohead.mobile.data.rememberLive
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.desktop.HoldRestart
import app.zerohead.mobile.lib.capitalize
import app.zerohead.mobile.lib.text
import app.zerohead.mobile.model.Task
import app.zerohead.mobile.parts.Actions
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.ConfirmSheet
import app.zerohead.mobile.parts.Exact
import app.zerohead.mobile.parts.Fact
import app.zerohead.mobile.parts.Facts
import app.zerohead.mobile.parts.Field
import app.zerohead.mobile.parts.Input
import app.zerohead.mobile.parts.Label
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.MainButton
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.Option
import app.zerohead.mobile.parts.OutlineButton
import app.zerohead.mobile.parts.PlainButton
import app.zerohead.mobile.parts.Raised
import app.zerohead.mobile.parts.Select
import app.zerohead.mobile.parts.TextLink
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.screens.settings.CopySetting
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun TaskWorktreePanel(here: Here, task: Task, refresh: () -> Unit) {
    val tree = task.worktree ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    var file by rememberSaveable { mutableStateOf<String?>(null) }
    var showPatch by rememberSaveable { mutableStateOf(false) }
    var merging by rememberSaveable { mutableStateOf(false) }
    var confirmingDiscard by remember { mutableStateOf(false) }
    var strategy by rememberSaveable { mutableStateOf("squash") }
    var message by rememberSaveable { mutableStateOf("Task #${task.number}: ${task.title}") }
    var cleanup by rememberSaveable { mutableStateOf(true) }
    var conflicts by remember { mutableStateOf<List<String>>(emptyList()) }
    var pr by rememberSaveable { mutableStateOf<String?>(null) }
    val work = rememberWork()
    val uri = LocalUriHandler.current
    val diff = rememberLive(here.computer, here.key("worktree/${task.id}"), { TaskChanges.one(it, task.id) }) {
        here.api.tasks.worktreeDiff(task.id)
    }
    val fileDiff = rememberLive(here.computer, here.key("worktree/${task.id}/file/${file.orEmpty()}"), { TaskChanges.one(it, task.id) }, ask = file != null) {
        here.api.tasks.fileDiff(task.id, checkNotNull(file))
    }
    val canMutate = tree.status == "active" && here.levels.hasRemoteSettings
    val summary = diff.value?.get("diff") as? JsonObject
    fun updated() { diff.refresh(); refresh() }
    HoldRestart { merging && message != "Task #${task.number}: ${task.title}" }
    Raised {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Worktree changes")
            Facts(listOf(Fact("Branch", tree.branch), Fact("Base", tree.baseBranch), Fact("Status", capitalize(tree.status))))
            if (summary != null) {
                Note("${summary.text("ahead") ?: "0"} ahead · ${summary.text("behind") ?: "0"} behind · ${summary.text("dirty_count") ?: "0"} uncommitted")
            }
            Actions {
                CopySetting("Copy branch", tree.branch)
                tree.path?.let { CopySetting("Copy path", it) }
                PlainButton(if (expanded) "Hide changes" else "Show changes") { expanded = !expanded }
                if (canMutate) {
                    OutlineButton("Merge into ${tree.baseBranch}", enabled = !work.busy) { merging = !merging }
                    OutlineButton("Open PR", enabled = !work.busy) {
                        work.run {
                            val result = here.api.tasks.openPullRequest(task.id)
                            pr = result.text("pr_url") ?: result.text("compare_url")
                            updated()
                        }
                    }
                    OutlineButton("Discard", enabled = !work.busy) { confirmingDiscard = true }
                }
            }
            if (tree.status == "active" && !canMutate) Note(ON_THE_COMPUTER)
            externalHttpUrl(tree.prUrl ?: pr)?.let { link ->
                TextLink(if (tree.prUrl == null) "Compare and open pull request" else "Open pull request") { uri.openUri(link) }
            }
            if (merging && canMutate) {
                Select("Strategy", listOf(Option("squash", "Squash & merge"), Option("merge_commit", "Merge commit"), Option("fast_forward", "Fast-forward only")),
                    strategy, { strategy = it }, enabled = !work.busy)
                Check("Clean up worktree", cleanup, { cleanup = it }, enabled = !work.busy)
                if (strategy != "fast_forward") {
                    Field("Commit message") { Input(message, { message = it }, "Commit message", enabled = !work.busy) }
                }
                Actions {
                    MainButton("Confirm merge into ${tree.baseBranch}", enabled = !work.busy) {
                        work.run {
                            val result = here.api.tasks.merge(task.id, strategy,
                                message.trim().takeIf { it.isNotEmpty() && strategy != "fast_forward" }, cleanup)
                            conflicts = (result["conflicts"] as? JsonArray).orEmpty().filterIsInstance<JsonPrimitive>().map { it.content }
                            if (result.text("merged") == "true") merging = false
                            updated()
                        }
                    }
                    PlainButton("Cancel", enabled = !work.busy) { merging = false }
                }
            }
            if (conflicts.isNotEmpty()) {
                Note("Merge aborted cleanly because these files conflict with ${tree.baseBranch}:")
                for (path in conflicts) Exact(path)
            }
            Trouble(work.error)
            if (expanded) Loaded(diff, "Loading worktree changes…") { value ->
                val detail = value["diff"] as? JsonObject
                val entries = (detail?.get("files") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                if (entries.isEmpty()) Note("No changed files.")
                for (entry in entries) {
                    val path = entry.text("path") ?: continue
                    TextLink("$path · +${entry.text("insertions") ?: "0"} −${entry.text("deletions") ?: "0"}") {
                        file = if (file == path) null else path
                    }
                    if (file == path) Loaded(fileDiff, "Loading file diff…") { patch ->
                        if (patch.text("truncated") == "true") Note("Diff was shortened.")
                        Exact(patch.text("patch")?.takeIf(String::isNotBlank)
                            ?: if (patch.text("binary") == "true") "Binary file changed." else "No diff output.")
                    }
                }
                if (detail?.text("files_truncated") == "true") Note("The changed-file list was shortened.")
                val committed = detail?.text("patch")
                val uncommitted = detail?.text("working_tree_patch")
                if (!committed.isNullOrBlank() || !uncommitted.isNullOrBlank()) {
                    PlainButton(if (showPatch) "Hide full diff" else "Show full diff") { showPatch = !showPatch }
                    if (showPatch) {
                        if (!committed.isNullOrBlank()) { Label("Committed changes"); Exact(committed) }
                        if (!uncommitted.isNullOrBlank()) { Label("Uncommitted changes"); Exact(uncommitted) }
                        if (detail.text("patch_truncated") == "true") Note("Diff was shortened.")
                    }
                }
            }
        }
    }
    if (confirmingDiscard && canMutate) {
        val dirty = summary?.text("dirty_count") ?: "unknown"
        val ahead = summary?.text("ahead") ?: "unknown"
        ConfirmSheet("Discard this worktree?", "Uncommitted files ($dirty) and unmerged commits ($ahead) can be lost.", "Discard",
            { confirmingDiscard = false }, calm = true) {
            here.api.tasks.discard(task.id, force = true)
            confirmingDiscard = false
            updated()
        }
    }
}
