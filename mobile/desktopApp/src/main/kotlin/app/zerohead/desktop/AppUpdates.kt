package app.zerohead.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.zerohead.mobile.desktop.AppUpdate
import app.zerohead.mobile.desktop.DesktopHelpers
import app.zerohead.mobile.desktop.DesktopPlatform
import app.zerohead.mobile.desktop.DesktopProduct
import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.UpdateAttempts
import app.zerohead.mobile.desktop.ownAppImage
import java.awt.Desktop
import java.awt.EventQueue
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

internal class AppUpdates(private val platform: DesktopPlatform, private val quit: () -> Unit) {
    var notice by mutableStateOf<AppUpdate?>(null)
        private set
    private val attempts = UpdateAttempts(platform.settings)
    private val asked = mutableSetOf<String>()
    private var worker: Process? = null
    @Volatile private var answer = "quit\n"
    private val installed = System.getProperty("jpackage.app-path")?.let(Path::of)
    private val helper = DesktopHelpers.find("zerohead-app-update")
    private val target = when (Os.now) {
        Os.WINDOWS -> installed?.parent
        Os.MAC -> installed?.parent?.parent?.parent
        Os.LINUX -> ownAppImage()
    }
    private val home = DesktopProduct.folder()

    init {
        if (DesktopProduct.shipping && installed != null && helper != null) {
            thread(isDaemon = true, name = "clean desktop updates") {
                val _ = runCatching {
                    ProcessBuilder(listOfNotNull(helper.toString(), "--clean", target?.toString())).directory(home.toFile()).start().waitFor()
                }
            }
        }
    }

    fun cancel() { answer = "" }

    fun follow(service: String, automatic: Boolean): Boolean {
        val program = helper ?: return false
        if (!DesktopProduct.shipping || installed == null || answer.isEmpty()) return false
        val server = numbers(service) ?: return false
        val app = numbers(version()) ?: return false
        if (notice is AppUpdate.Service) notice = null
        val at = server.indices.firstOrNull { server[it] != app[it] } ?: return false
        if (server[at] < app[at]) {
            if (!automatic) notice = AppUpdate.Service(version())
            return automatic && asked.add(service)
        }
        if (worker?.isAlive == true || !attempts.begin(service, System.currentTimeMillis())) return false
        // A private copy can finish after the bundle or AppImage mount goes away.
        val child = runCatching {
            val copy = home.resolve("${version()}-${program.fileName}")
            Files.copy(program, copy, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            check(copy.toFile().setExecutable(true))
            ProcessBuilder(listOfNotNull(copy.toString(), service, target?.toString()))
                .directory(home.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return false
        worker = child
        thread(isDaemon = true, name = "desktop update") {
            val result = child.inputStream.bufferedReader().readLine() ?: return@thread
            val release = result.substringAfter(' ')
            if (numbers(release) == null) return@thread
            EventQueue.invokeLater {
                if (worker !== child || answer.isEmpty()) return@invokeLater
                if (result.startsWith("ready ") && child.isAlive) {
                    Runtime.getRuntime().addShutdownHook(Thread {
                        if (child.isAlive) {
                            val _ = runCatching {
                                child.outputStream.write(answer.toByteArray())
                                child.outputStream.flush()
                            }
                        }
                    })
                    notice = AppUpdate.Ready {
                        if (child.isAlive && answer == "quit\n" && platform.saveBeforeRestart()) {
                            answer = "restart\n"
                            quit()
                        }
                    }
                    child.onExit().thenRun { EventQueue.invokeLater { if (worker === child) notice = null } }
                } else if (result.startsWith("package ") && attempts.offer(service, release)) {
                    val kind = if (Files.exists(Path.of("/etc/debian_version"))) "deb" else "rpm"
                    notice = AppUpdate.Package(release, download = {
                        val _ = runCatching { Desktop.getDesktop().browse(URI("https://zerohead.app/download/desktop/linux-$kind")) }
                    }, later = {
                        attempts.later(release)
                        notice = null
                    })
                }
            }
        }
        return false
    }

    private fun numbers(text: String): List<Int>? = text.split('.').takeIf { it.size == 3 }?.map { it.toIntOrNull() ?: return null }
}
