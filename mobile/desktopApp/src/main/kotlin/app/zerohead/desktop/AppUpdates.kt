package app.zerohead.desktop

import app.zerohead.mobile.desktop.DesktopHelpers
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.Os
import java.awt.Desktop
import java.awt.EventQueue
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JOptionPane
import kotlin.concurrent.thread

/** Follow the local service, including its off setting: only look when it is ahead. */
internal class AppUpdates {
    private var asked = false
    private var worker: Process? = null

    fun follow(service: String): Boolean {
        if (!DesktopProduct.shipping) return false
        val installed = System.getProperty("jpackage.app-path")?.let(Path::of) ?: return false
        val helper = DesktopHelpers.find("zerohead-app-update") ?: return false
        val server = numbers(service) ?: return false
        val app = numbers(version()) ?: return false
        val at = server.indices.firstOrNull { server[it] != app[it] } ?: return false
        if (server[at] < app[at]) {
            if (asked) return false
            asked = true
            return true
        }
        if (worker?.isAlive == true) return false
        val target = when (Os.now) {
            Os.WINDOWS -> installed.parent
            Os.MAC -> installed.parent.parent.parent
            Os.LINUX -> System.getenv("APPIMAGE")?.let(Path::of)
        }
        // The running helper must not keep the old bundle or the AppImage mount open.
        val child = runCatching {
            val home = DesktopProduct.folder()
            val copy = home.resolve("${version()}-${helper.fileName}")
            Files.copy(helper, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            check(copy.toFile().setExecutable(true))
            ProcessBuilder(listOfNotNull(copy.toString(), service, target?.toString()))
                .directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return false
        worker = child
        thread(isDaemon = true, name = "desktop update") {
            val result = child.inputStream.bufferedReader().readLine() ?: return@thread
            if (result.startsWith("ready ")) {
                Runtime.getRuntime().addShutdownHook(Thread {
                    child.outputStream.write("quit\n".toByteArray())
                    child.outputStream.flush()
                })
            } else if (result.startsWith("package ")) {
                val kind = if (Files.exists(Path.of("/etc/debian_version"))) "deb" else "rpm"
                EventQueue.invokeLater {
                    val open = JOptionPane.showConfirmDialog(null, "Install zerohead ${result.substringAfter(' ')} with your system’s software installer. Open the download?", "zerohead", JOptionPane.YES_NO_OPTION)
                    if (open == JOptionPane.YES_OPTION) Desktop.getDesktop().browse(URI("https://zerohead.app/download/desktop/linux-$kind"))
                }
            }
        }
        return false
    }

    private fun numbers(text: String): List<Int>? = text.split('.').takeIf { it.size == 3 }?.map { it.toIntOrNull() ?: return null }
}
