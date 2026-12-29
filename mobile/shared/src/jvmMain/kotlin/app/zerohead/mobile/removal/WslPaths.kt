package app.zerohead.mobile.removal

import kotlin.time.Duration.Companion.seconds

/**
 * A file that was chosen in a dialog of Windows, by the name it has inside the Linux where zerohead
 * runs. That Linux sees the disks of Windows, and its own files stand in Windows under its name.
 */
internal class WslPaths(private val distribution: String, private val runner: Runner) {
    /** Fails in words for a place that this Linux cannot reach. */
    suspend fun inside(path: String): String {
        val plain = path.replace('\\', '/')
        for (host in listOf("//wsl.localhost/", "//wsl$/")) {
            if (!plain.startsWith(host, ignoreCase = true)) continue
            val rest = plain.drop(host.length)
            require(rest.substringBefore('/').equals(distribution, ignoreCase = true)) { unreachable() }
            return "/" + rest.substringAfter('/', "")
        }
        require(Regex("[A-Za-z]:/.*").matches(plain)) { unreachable() }
        // The file itself may not be there yet, and wslpath wants what it is asked about to exist.
        val name = plain.substringAfterLast('/')
        val folder = plain.substringBeforeLast('/').let { if (it.endsWith(':')) "$it/" else it }
        val said = runner.run(listOf("wsl.exe", "-d", distribution, "-e", "wslpath", "-u", folder), 20.seconds)
        val there = said?.takeIf { it.code == 0 }?.out?.trim()?.takeIf { it.startsWith("/") && '\n' !in it }
        requireNotNull(there) { unreachable() }
        return there.trimEnd('/') + "/" + name
    }

    companion object {
        /** A path of that Linux as Windows shows it, which its Explorer opens. */
        fun outside(distribution: String, path: String): String = "\\\\wsl.localhost\\$distribution" + path.replace('/', '\\')
    }

    private fun unreachable() = "zerohead in $distribution cannot reach that place. Choose a folder on a disk of this computer."
}
