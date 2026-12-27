package app.zerohead.mobile.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.compose.rememberNavController
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Levels
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.parts.ON_THE_COMPUTER
import app.zerohead.mobile.parts.Text
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.shared.FolderSheet
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.shell.Section
import app.zerohead.mobile.shell.Sections
import app.zerohead.mobile.shell.rememberOverview
import app.zerohead.mobile.theme.Appearance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.swing.Swing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val listing = """{"current":"/home/studio","parent":"/home","home":"/home/studio","roots":["/"],"current_is_git_repo":false,"entries":[{"name":"projects","path":"/home/studio/projects","is_git_repo":true,"has_children":true}],"truncated":false}"""

class FolderSettingsTest {
    private fun picker(
        look: TestLook = TestLook.CLASSIC_DARK,
        width: Int = 390,
        scale: Float = 1f,
        level: Int = 80,
        test: TestPhone.() -> Unit,
    ) {
        val computer = TableComputer(SETTINGS_ANSWERS + mapOf(
            "fs.list_dirs" to listing,
            "fs.create_dir" to """{"entry":{"name":"Build","path":"/home/studio/Build"}}""",
            "projects.list" to """{"projects":[{"id":"pr1","name":"Workshop","path":"/workshop"}]}""",
        ))
        val scope = CoroutineScope(Dispatchers.Swing + Job())
        val rpc = RpcClient { computer }
        rpc.start(scope)
        val instance = Computer(rpc)
        val account = MemoryPlatform()
        val phone = Phone(
            Account(account, scope), Stage.Open(SignIn("fixture"), ConnectComputer("station", "Studio"), instance),
            account.appVersion, Appearance(account.settings),
        )
        val company = Company("c1", "Acme Robotics")
        val companyApi = instance.company(company.id)
        try {
            onPhone(look, width, fontScale = scale, computer = computer, content = {
                Themed(look) {
                    val nav = rememberNavController()
                    val all = rememberOverview(companyApi)
                    val sections = remember { Sections(mutableStateOf(Section.HOME), mutableStateOf(Section.HOME)) }
                    val here = remember(all, nav) { Here(phone, company, listOf(company), companyApi, Levels(level), all, sections, nav) {} }
                    var open by remember { mutableStateOf(true) }
                    var selected by remember { mutableStateOf<String?>(null) }
                    if (open) FolderSheet(here, "Choose a folder", null, { open = false }, { selected = it })
                    else selected?.let { Text("Selected folder $it") }
                }
            }, test = test)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun chooseFolderInEveryLook() {
        TestLook.entries.forEach { look ->
            picker(look) {
                see("projects")
                see("Workshop")
                see("Select this folder")
                picture("settings-folder-${look.file}")
                check("folder in ${look.file}")
            }
        }
        for (width in listOf(360, 412)) for (scale in listOf(1f, 1.6f)) picker(width = width, scale = scale) {
            see("Select this folder")
            check("folder at $width dp, letters × $scale")
        }
    }

    @Test
    fun createsThenSelectsTheReturnedFolder() = picker {
        see("projects")
        press("New folder")
        type("New folder name", "Build")
        computer.answers["fs.list_dirs"] = listing.replace("\"current\":\"/home/studio\"", "\"current\":\"/home/studio/Build\"")
        press("Create")
        val payload = sent("fs.create_dir")
        assertEquals("/home/studio", payload.word("parent"))
        assertEquals("Build", payload.word("name"))
        waitFor("new folder to be listed") { computer.params("fs.list_dirs").any { it.word("path") == "/home/studio/Build" } }
        see("/home/studio/Build")
        press("Select this folder")
        see("Selected folder /home/studio/Build")
    }

    @Test
    fun olderComputerSaysWhereToChooseAFolder() = picker(level = 79) {
        see(ON_THE_COMPUTER)
        assertTrue(computer.params("fs.list_dirs").isEmpty())
    }
}
