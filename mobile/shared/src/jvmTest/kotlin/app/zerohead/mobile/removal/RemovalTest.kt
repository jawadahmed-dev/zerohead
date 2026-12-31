package app.zerohead.mobile.removal

import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.ownAppImage
import app.zerohead.mobile.desktop.privateFolder
import app.zerohead.mobile.screens.data.RemoveFailed
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** Everything around the window. No command here is ever started: a [Runner] of the test answers. */
class RemovalTest {
    private val folder: Path = privateFolder(Files.createTempDirectory("removal-test"))
    private val asked = mutableListOf<List<String>>()

    @AfterTest
    fun clean() {
        val _ = folder.toFile().deleteRecursively()
    }

    private fun answers(code: Int, out: String?) = Runner { command, _ ->
        asked += command
        out?.let { Said(code, it) }
    }

    @Test
    fun theAnswerIsTheLastLine() = runBlocking {
        val removed = Service(listOf("/app/zerohead"), null, answers(0, "Removed the service.\n{\"ok\":true,\"home\":\"/data\",\"left\":[\"mine.txt\"]}\n")).uninstall(true, "/data", 1.seconds)
        assertEquals("/data", removed.home)
        assertEquals(listOf("mine.txt"), removed.left)
        assertEquals(listOf("/app/zerohead", "service", "uninstall", "--from-app", "--delete-data", "--json", "--home", "/data"), asked.single())
        asked.clear()
        assertTrue(Service(listOf("/app/zerohead"), null, answers(0, "{\"ok\":true,\"home\":\"/data\"}")).uninstall(false, null, 1.seconds).left.isEmpty())
        assertFalse("--delete-data" in asked.single() || "--home" in asked.single())
    }

    @Test
    fun onlyAYesIsAYes() = runBlocking {
        suspend fun why(data: Boolean, code: Int, out: String?) = assertFailsWith<RemoveFailed> { Service(listOf("zerohead"), null, answers(code, out)).uninstall(data, "/data", 1.seconds) }.message
        assertEquals("The service could not be stopped.", why(false, 1, "{\"ok\":false,\"error\":\"The service could not be stopped.\"}"))
        assertEquals("zerohead could not be removed. Try again.", why(false, 0, "Something else"))
        assertEquals("zerohead could not be removed. Try again.", why(false, 1, "{\"ok\":true,\"home\":\"/data\"}"))
        assertTrue(why(false, 0, null).orEmpty().startsWith("zerohead did not say"))
        // A program from before knows no --delete-data, and has done nothing.
        assertTrue("nothing was removed" in why(true, 2, "").orEmpty())
    }

    @Test
    fun oneInLinuxIsRemovedByItsOwnProgram() = runBlocking {
        val _ = Service(emptyList(), "Ubuntu", answers(0, "{\"ok\":true,\"home\":\"/home/jo/.local/share/zerohead\"}")).uninstall(false, "/home/jo/.local/share/zerohead", 1.seconds)
        val command = asked.single()
        assertEquals(listOf("wsl.exe", "-d", "Ubuntu", "-e", "sh", "-lc"), command.dropLast(1))
        assertTrue(command.last().endsWith("exec ~/.local/bin/zerohead service uninstall --from-app --json --home /home/jo/.local/share/zerohead"))
        assertFalse('$' in command.last() || '"' in command.last() || '\'' in command.last())
    }

    /** The companies go only from the folder that was shown, and never when that cannot be said. */
    @Test
    fun theFolderThatWasShownIsPassedOn() = runBlocking {
        suspend fun why(wsl: String?, home: String?) = assertFailsWith<RemoveFailed> { Service(listOf("zerohead"), wsl, answers(0, "{\"ok\":true}")).uninstall(true, home, 1.seconds) }.message.orEmpty()
        assertTrue("did not say in which folder" in why(null, null))
        for (name in listOf("/home/jo/my data", "/home/jo/$(id)", "/home/jo/a;b", "/home/jo/it's")) assertTrue("cannot pass on to Linux" in why("Ubuntu", name), name)
        assertTrue(asked.isEmpty(), "nothing was started")
        // Without them nothing is lost, so it goes without the name.
        val _ = Service(emptyList(), "Ubuntu", answers(0, "{\"ok\":true,\"home\":\"/data\"}")).uninstall(false, "/home/jo/my data", 1.seconds)
        assertTrue(asked.single().last().endsWith("uninstall --from-app --json"))
        asked.clear()
        // This system has no shell in between.
        val _ = Service(listOf("zerohead"), null, answers(0, "{\"ok\":true,\"home\":\"/data\"}")).uninstall(true, "/home/jo/my data", 1.seconds)
        assertEquals(listOf("--home", "/home/jo/my data"), asked.single().takeLast(2))
    }

    @Test
    fun aFileOfWindowsHasAnotherNameInLinux() = runBlocking {
        val paths = WslPaths("Ubuntu", answers(0, "/mnt/d/Backups\n"))
        assertEquals("/mnt/d/Backups/zerohead 1.zerohead", paths.inside("D:\\Backups\\zerohead 1.zerohead"))
        assertEquals(listOf("wsl.exe", "-d", "Ubuntu", "-e", "wslpath", "-u", "D:/Backups"), asked.single())
        assertEquals("/home/jo/a.zerohead", paths.inside("\\\\wsl.localhost\\Ubuntu\\home\\jo\\a.zerohead"))
        assertEquals("/home/jo/a.zerohead", paths.inside("\\\\wsl$\\ubuntu\\home\\jo\\a.zerohead"))
        assertEquals(1, asked.size)
        for (far in listOf("\\\\nas\\share\\a.zerohead", "\\\\wsl.localhost\\Debian\\home\\a.zerohead")) {
            assertTrue("zerohead in Ubuntu cannot reach that place" in assertFailsWith<IllegalArgumentException> { paths.inside(far) }.message.orEmpty())
        }
        asked.clear()
        assertEquals("/mnt/c/a.zerohead", WslPaths("Ubuntu", answers(0, "/mnt/c/\n")).inside("C:\\a.zerohead"))
        assertEquals("C:/", asked.single().last())
        assertFailsWith<IllegalArgumentException> { WslPaths("Ubuntu", answers(1, "")).inside("X:\\a.zerohead") }
        Unit
    }

    @Test
    fun aChosenFileSaysItsRoomAndWhetherItIsThere() = runBlocking {
        DesktopPlatform(folder, "0.42.0").use { platform ->
            val computer = DesktopComputer(platform, answers(0, ""), Os.LINUX) {}
            val file = Files.writeString(folder.resolve("a.zerohead"), "x")
            val chosen = computer.chosenFile("here", file)
            assertTrue(chosen.there && (chosen.free ?: 0) > 0)
            assertEquals(file.toString(), chosen.path)
            assertFalse(computer.chosenFile("here", folder.resolve("b.zerohead")).there)
            val windows = DesktopComputer(platform, answers(0, "{\"ok\":true,\"home\":\"/home/jo/data\"}"), Os.WINDOWS) {}
            assertEquals("\\\\wsl.localhost\\Ubuntu\\home\\jo\\data", windows.home("wsl/Ubuntu"))
            assertEquals("\\\\wsl.localhost\\Ubuntu\\home\\jo\\data", windows.remove("wsl/Ubuntu", false, null).home)
            asked.clear()
            val _ = windows.remove("wsl/Ubuntu", true, windows.home("wsl/Ubuntu"))
            assertTrue(asked.last().last().endsWith("--delete-data --json --home /home/jo/data"), "it is named as that Linux knows it")
        }
    }

    @Test
    fun anotherComputerIsNeverTakenForThisOne() = runBlocking {
        DesktopPlatform(folder, "0.42.0").use { platform ->
            platform.settings.set("kept", "yes")
            val computer = DesktopComputer(platform, answers(0, "{\"ok\":true,\"home\":\"/data\"}"), Os.LINUX) {}
            for (away in listOf("computer-of-the-account", "", "Here")) {
                assertFailsWith<IllegalArgumentException> { computer.remove(away, true, "/data") }
                assertFailsWith<IllegalArgumentException> { computer.home(away) }
                assertFailsWith<IllegalArgumentException> { computer.target(away, "a.zerohead") }
                assertFailsWith<IllegalArgumentException> { computer.source(away) }
                assertFailsWith<IllegalArgumentException> { computer.forget(away, true, true) }
            }
            assertTrue(asked.isEmpty())
            assertEquals("yes", platform.settings.get("kept"))
        }
    }

    @Test
    fun forgettingUnsentFilesNeverEntersAnotherFolder() = runBlocking {
        DesktopPlatform(folder, "0.42.0").use { platform ->
            val other = Files.createDirectory(folder.resolve("other"))
            val mine = Files.writeString(other.resolve(app.zerohead.mobile.data.newKey()), "keep")
            Files.createDirectory(platform.waiting)
            Files.createSymbolicLink(platform.waiting.resolve("link"), other)
            platform.forget(keys = false)
            assertEquals("keep", Files.readString(mine))
            Files.deleteIfExists(platform.waiting.resolve("link"))
            Files.deleteIfExists(platform.waiting)
            Files.createSymbolicLink(platform.waiting, other)
            try {
                app.zerohead.mobile.desktop.OnDisk(platform.waiting).clear()
                assertEquals("keep", Files.readString(mine))
            } finally {
                Files.deleteIfExists(platform.waiting)
            }
        }
    }

    @Test
    fun deletingTheDataForgetsWhatWasWritten() = runBlocking {
        DesktopPlatform(folder, "0.42.0").use { platform ->
            platform.settings.set("zerohead.draft.c1/chat", "Half a thought")
            platform.secrets.set("token", "secret")
            val key = platform.accountKeys.loadOrCreate().publicKey
            platform.forget(keys = false)
            assertNull(platform.settings.get("zerohead.draft.c1/chat"))
            assertEquals("secret", platform.secrets.get("token"))
            assertTrue(platform.accountKeys.loadOrCreate().publicKey.contentEquals(key))
            platform.forget(keys = true)
            assertNull(platform.secrets.get("token"))
            assertFalse(platform.accountKeys.loadOrCreate().publicKey.contentEquals(key))
        }
        assertTrue(Files.list(folder).use { all -> all.noneMatch { Files.isRegularFile(it) && "Half a thought" in Files.readString(it) } })
    }

    @Test
    fun whereTheAppIs() {
        fun find(os: Os, launcher: String?, image: String? = null, debian: Boolean = true) = AppRecord.find(os, { mapOf("APPIMAGE" to image, "APPDIR" to image?.let { "/tmp/.mount_x" })[it] }, launcher, debian)
        assertEquals(AppPlace(1, "mac_app", "/Applications/zerohead.app"), find(Os.MAC, "/Applications/zerohead.app/Contents/MacOS/zerohead"))
        assertNull(find(Os.MAC, "/private/var/folders/x/AppTranslocation/1/d/zerohead.app/Contents/MacOS/zerohead"))
        assertEquals(AppPlace(1, "deb", "/opt/zerohead/bin/zerohead-desktop"), find(Os.LINUX, "/opt/zerohead/bin/zerohead-desktop"))
        assertEquals("rpm", find(Os.LINUX, "/opt/zerohead/bin/zerohead-desktop", debian = false)?.kind)
        assertEquals(AppPlace(1, "appimage", "/home/jo/zerohead.AppImage"), find(Os.LINUX, "/tmp/.mount_x/usr/bin/zerohead", "/home/jo/zerohead.AppImage"))
        assertNull(find(Os.LINUX, null))
        assertNull(find(Os.LINUX, "/home/jo/build/zerohead"))
        assertNull(find(Os.WINDOWS, "C:\\Users\\jo\\AppData\\Local\\Programs\\zerohead-desktop\\zerohead-desktop.exe"))
    }

    /** A browser that is an AppImage starts the installed app for a `zerohead://` link, and leaves its own path in `APPIMAGE`. */
    @Test
    fun anotherProgramsAppImageIsNotThisApp() {
        val place = AppRecord.find(Os.LINUX, { if (it == "APPIMAGE") "/home/jo/Browser.AppImage" else null }, "/opt/zerohead/bin/zerohead", debian = true)
        assertEquals(AppPlace(1, "deb", "/opt/zerohead/bin/zerohead"), place)
        fun own(launcher: String?, mounted: String?) = ownAppImage(launcher) { mapOf("APPIMAGE" to "/home/jo/Browser.AppImage", "APPDIR" to mounted)[it] }
        for (mounted in listOf(null, "", "/", "/tmp/.mount_browser", "/opt/zero")) assertNull(own("/opt/zerohead/bin/zerohead", mounted), mounted)
        assertNull(own(null, "/tmp/.mount_x"))
        assertEquals("/home/jo/Browser.AppImage", own("/tmp/.mount_x/bin/zerohead", "/tmp/.mount_x").toString())
    }

    /** What counts is where the launcher really is, whatever the name it was started by. */
    @Test
    fun aLinkIntoAnotherAppImageDoesNotMakeItOurs() {
        if (Os.now == Os.WINDOWS) return
        val mounted = Files.createDirectories(folder.resolve("mount"))
        val installed = Files.createDirectories(folder.resolve("opt"))
        Files.writeString(installed.resolve("zerohead"), "")
        Files.createSymbolicLink(mounted.resolve("zerohead"), installed.resolve("zerohead"))
        Files.createSymbolicLink(folder.resolve("other name"), mounted)
        Files.writeString(mounted.resolve("packed"), "")
        fun own(name: String, dir: String) = ownAppImage(folder.resolve(name).toString()) { if (it == "APPIMAGE") "/home/jo/a.AppImage" else folder.resolve(dir).toString() }
        assertNull(own("mount/zerohead", "mount"))
        assertEquals("/home/jo/a.AppImage", own("mount/packed", "other name").toString())
    }

    @Test
    fun theRecordIsWrittenOnlyWhereThereIsDataAndOnlyForItsUser() {
        AppRecord.write(folder.resolve("not there"), AppPlace(1, "deb", "/opt/zerohead/bin/zerohead"))
        assertFalse(Files.exists(folder.resolve("not there")))
        AppRecord.write(folder, null)
        assertFalse(Files.exists(folder.resolve("app.json")))
        AppRecord.write(folder, AppPlace(1, "mac_app", "/Applications/zerohead.app"))
        assertEquals("""{"version":1,"kind":"mac_app","path":"/Applications/zerohead.app"}""", Files.readString(folder.resolve("app.json")))
        if (Os.now != Os.WINDOWS) assertEquals(setOf("OWNER_READ", "OWNER_WRITE"), Files.getPosixFilePermissions(folder.resolve("app.json")).map { it.name }.toSet())
    }

    /** A project of the person's can have an `app.json` of its own, and the data can be in its folder. */
    @Test
    fun aFileOfTheSameNameIsNotTouched() = runBlocking {
        DesktopPlatform(privateFolder(folder.resolve("app")), "0.42.0").use { platform ->
            val file = folder.resolve("app.json")
            val theirs = """{"expo":{"name":"Shop"}}"""
            Files.writeString(file, theirs)
            AppRecord.write(folder, AppPlace(1, "deb", "/opt/zerohead/bin/zerohead"))
            AppRecord.forget(platform.settings, folder)
            assertEquals(theirs, Files.readString(file))
            Files.writeString(file, """{"version":2,"kind":"deb","path":"/opt/a","since":1}""")
            AppRecord.write(folder, AppPlace(1, "deb", "/opt/b"))
            assertTrue("/opt/b" in Files.readString(file))
            AppRecord.forget(platform.settings, folder)
            assertFalse(Files.exists(file))
        }
    }

    @Test
    fun whatWasLeftIsLookedForAndItsFolderIsShown() = runBlocking {
        DesktopPlatform(privateFolder(folder.resolve("app")), "0.42.0").use { platform ->
            val shown = mutableListOf<Path>()
            var shows = true
            val computer = DesktopComputer(platform, answers(0, ""), Os.LINUX, { shown.add(it) && shows }) {}
            val home = Files.createDirectories(folder.resolve("data"))
            Files.createDirectories(home.resolve("companies/c1"))
            for (name in listOf("chats", "companies/c1/mine.txt")) Files.writeString(home.resolve(name), "x")
            val names = listOf("chats", "skills", "companies/c1/mine.txt", "odd \uFFFD")
            assertEquals(names - "skills", computer.stillThere(home.toString(), names))
            // zerohead is there again, so these are its own.
            Files.writeString(home.resolve("instance.sqlite"), "x")
            assertEquals(emptyList(), computer.stillThere(home.toString(), names))
            assertEquals(listOf("instance.sqlite"), computer.stillThere(home.toString(), listOf("instance.sqlite")), "one that was left itself")
            assertEquals(emptyList(), computer.stillThere(folder.resolve("deleted").toString(), names))
            assertNull(computer.stillThere(folder.resolve("no disk/data").toString(), names))

            computer.openFolder(home.toString())
            assertEquals(listOf(home), shown)
            assertTrue("not there any more" in assertFailsWith<IllegalStateException> { computer.openFolder(home.resolve("chats").toString()) }.message.orEmpty(), "a file is never started")
            shows = false
            assertTrue(home.toString() in assertFailsWith<IllegalStateException> { computer.openFolder(home.toString()) }.message.orEmpty())
            assertEquals(2, shown.size)
        }
    }

    @Test
    fun theUninstallerWaitsUntilTheAppIsClosed() {
        var turns = 0
        RemoveCall.answer(folder, true)
        assertEquals(RemoveCall.REMOVED, RemoveCall.wait(folder, { turns++ < 3 }) {})
        assertEquals(4, turns)
        RemoveCall.answer(folder, false)
        assertEquals(RemoveCall.KEPT, RemoveCall.wait(folder, { true }) {})
        // It ended and said nothing, as when it was quit in the middle of the question.
        assertEquals(RemoveCall.KEPT, RemoveCall.wait(folder, { false }) {})
        RemoveCall.answer(folder, true)
        RemoveCall.clear(folder)
        assertEquals(RemoveCall.KEPT, RemoveCall.wait(folder, { false }) {})
        assertFalse(RemoveCall.WORD.startsWith("/"), "no link can say it")
    }
}
