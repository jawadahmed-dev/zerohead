package app.zerohead.mobile.desktop

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.nio.file.Path

/** Looks for zerohead in this user's data [folder], and on Windows inside every Linux too. */
class LocalFinder internal constructor(private val folder: Path?, private val os: Os, private val programs: Programs) : Finder {
    constructor() : this(if (DesktopProduct.portable && Os.now == Os.WINDOWS) null else dataFolder(), Os.now, Programs.Real)

    private val http by lazy(::localHttp)
    private val own = folder?.let { path ->
        val file = FileAccess(path)
        if (!DesktopProduct.macTrial) file else AccessSource {
            MacTrial.here?.checkFolders()
            file.read()?.takeIf { it.url == "http://127.0.0.1:${MacTrial.PORT}" }
        }
    }

    override fun remembered(id: String): Place? = when {
        id == THIS_SYSTEM -> own?.let(::here)
        os == Os.WINDOWS && id.startsWith(WSL) && (!DesktopProduct.portable || id == WSL + WslTrial.here?.distribution) -> wsl(id.removePrefix(WSL))
        else -> null
    }

    override suspend fun look(found: (List<Place>) -> Unit) {
        val here = own?.takeIf { it.read() != null }?.let(::here)
        val first = listOfNotNull(here)
        found(first)
        if (os != Os.WINDOWS) return
        if (DesktopProduct.portable) return found(answering(listOfNotNull(WslTrial.here?.distribution)).map(::wsl))
        val running = WslAccess.running(programs)
        var inside = answering(running)
        // Asking one that is switched off starts it, so only when there is nothing else.
        if (first.isEmpty() && inside.isEmpty()) inside = answering(WslAccess.all(programs) - running.toSet())
        found(first + inside.map(::wsl))
    }

    private suspend fun answering(names: List<String>): List<String> = coroutineScope {
        names.map { name -> async { name.takeIf { WslAccess(name, programs).read() != null } } }.awaitAll().filterNotNull()
    }

    private fun here(source: AccessSource) = Place(THIS_SYSTEM, "This computer", if (os == Os.WINDOWS) "Windows" else null) { openLocal(source, http) }

    private fun wsl(name: String): Place {
        val source = WslAccess(name, programs)
        return Place(WSL + name, name, "Linux on this computer") { openLocal(source, http) }
    }

    private companion object {
        const val WSL = "wsl/"
    }
}
