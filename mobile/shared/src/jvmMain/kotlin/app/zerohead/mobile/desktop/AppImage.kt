package app.zerohead.mobile.desktop

import java.nio.file.Path

/**
 * The AppImage this app runs from, or null. Never read `APPIMAGE` anywhere else: a program that is an
 * AppImage itself, such as a browser that opens a `zerohead://` link, hands its own path on to what it
 * starts. So it counts only when our launcher really lies in `APPDIR`, where that AppImage is mounted.
 */
fun ownAppImage(launcher: String? = System.getProperty("jpackage.app-path"), env: (String) -> String? = System::getenv): Path? {
    fun path(name: String) = env(name)?.takeIf { it.startsWith("/") }?.let(Path::of)
    fun real(path: Path) = runCatching { path.toRealPath() }.getOrElse { path.toAbsolutePath().normalize() }
    val image = path("APPIMAGE") ?: return null
    val mounted = path("APPDIR")?.let(::real)?.takeIf { it.nameCount > 0 } ?: return null
    return image.takeIf { launcher != null && real(Path.of(launcher)).startsWith(mounted) }
}
