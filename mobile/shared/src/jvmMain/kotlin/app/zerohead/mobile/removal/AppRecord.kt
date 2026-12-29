package app.zerohead.mobile.removal

import app.zerohead.mobile.desktop.Os
import app.zerohead.mobile.desktop.dataFolder
import app.zerohead.mobile.desktop.ownAppImage
import app.zerohead.mobile.desktop.privateFile
import app.zerohead.mobile.platform.SettingsStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path

/** Where the app is, for the service: when it is gone, the service removes itself (`plan/61-build-plan.md` §2). */
@Serializable
internal data class AppPlace(val version: Int, val kind: String, val path: String)

/**
 * `<data dir>/app.json`, written at each start, and only where this app set up the service itself.
 * Whoever makes the app do that calls [setUpHere] once it worked. Without that nothing is written,
 * because the service of somebody who installed it by command must not go with the app.
 */
object AppRecord {
    private const val SET_UP = "zerohead.set_up_service"
    private const val FILE = "app.json"
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    /** Other programs have a file of this name too, and the data may be in the folder of a project. */
    private fun mayTouch(file: Path): Boolean = Files.notExists(file) || runCatching { json.decodeFromString<AppPlace>(Files.readString(file)) }.isSuccess

    fun setUpHere(settings: SettingsStore) {
        settings.set(SET_UP, "yes")
        atStart(settings)
    }

    fun atStart(settings: SettingsStore) {
        if (settings.get(SET_UP) != null) write(dataFolder(), find())
    }

    /** It is gone, so the next start says nothing about it. */
    internal fun forget(settings: SettingsStore, home: Path?) {
        settings.set(SET_UP, null)
        if (home != null) {
            val _ = runCatching { home.resolve(FILE).let { if (mayTouch(it)) Files.deleteIfExists(it) } }
        }
    }

    internal fun write(home: Path?, place: AppPlace?) {
        // The service makes the folder. Without one there is nobody to tell.
        if (home == null || place == null || !Files.isDirectory(home)) return
        val _ = runCatching { home.resolve(FILE).let { if (mayTouch(it)) privateFile(it, json.encodeToString(place)) } }
    }

    /**
     * This app as it is installed. Null for a run from source, for Windows, which has an uninstaller,
     * and for a Mac app that was opened where it was downloaded: that place is gone the next day.
     */
    internal fun find(
        os: Os = Os.now,
        env: (String) -> String? = System::getenv,
        launcher: String? = System.getProperty("jpackage.app-path"),
        debian: Boolean = Files.exists(Path.of("/etc/debian_version")),
    ): AppPlace? = when (os) {
        Os.WINDOWS -> null
        Os.MAC -> launcher?.substringBefore(".app/Contents/", "")?.takeIf { it.isNotEmpty() && "/AppTranslocation/" !in it }?.let { AppPlace(1, "mac_app", "$it.app") }
        Os.LINUX -> {
            val image = ownAppImage(launcher, env)
            when {
                image != null -> AppPlace(1, "appimage", image.toString())
                launcher != null && (launcher.startsWith("/opt/") || launcher.startsWith("/usr/")) -> AppPlace(1, if (debian) "deb" else "rpm", launcher)
                else -> null
            }
        }
    }
}
