package app.zerohead.mobile.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipInputStream

/** No default locations, even if this Mac already runs zerohead or has shell overrides. */
internal class MacTrial(home: Path, private val service: String) {
    val root = home.resolve("Library/Application Support/zerohead-devices-trial")
    val data = root.resolve("data")
    val bin = root.resolve("bin")
    val user = root.resolve("home")
    val choices = root.resolve("choices")

    fun checkFolders() {
        for (path in listOf(root, data, bin, user, choices, user.resolve("Library"), user.resolve("Library/LaunchAgents"),
            data.resolve("access.json"), bin.resolve("zerohead"))) {
            check(!Files.isSymbolicLink(path)) { "The trial needs its own folders." }
        }
    }

    fun prepare(builder: ProcessBuilder) {
        checkFolders()
        privateFolder(user)
        val env = builder.environment()
        env.keys.removeIf { it.startsWith("ZEROHEAD_") || it.startsWith("XDG_") || it == "SHELL" }
        env.putAll(mapOf(
            "HOME" to user.toString(), "ZEROHEAD_HOME" to data.toString(), "ZEROHEAD_INSTALL_DIR" to bin.toString(),
            "ZEROHEAD_SERVICE_NAME" to "zerohead-trial-devices", "ZEROHEAD_SERVICE_RUNTIME" to "1",
            "ZEROHEAD_PORT" to PORT.toString(), "ZEROHEAD_BIND" to "127.0.0.1", "ZEROHEAD_CONNECT_URL" to service,
            "ZEROHEAD_TELEMETRY" to "0", "PATH" to "/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin:/usr/local/bin",
        ))
        builder.directory(user.toFile())
    }

    /** The signed bundle contains an ordinary paused company. Never replace existing data. */
    fun sample() {
        checkFolders()
        if (!Files.notExists(data)) return
        val example = DesktopHelpers.find("sample.zip") ?: throw SetUpFailed("The trial is missing its example. Download it again.")
        val next = Files.createTempDirectory(root, "new-")
        try {
            ZipInputStream(Files.newInputStream(example)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val to = next.resolve(entry.name).normalize()
                    check(to.startsWith(next) && !entry.isDirectory)
                    Files.createDirectories(to.parent)
                    Files.copy(zip, to)
                }
            }
            check(Files.isRegularFile(next.resolve("instance.sqlite")))
            Files.move(next, data, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            if (Files.exists(next)) next.toFile().deleteRecursively()
        }
    }

    companion object {
        const val PORT = 47937
        val here: MacTrial? by lazy {
            if (DesktopProduct.portable && Os.now == Os.MAC) MacTrial(Path.of(System.getProperty("user.home")), CONNECT) else null
        }
    }
}
