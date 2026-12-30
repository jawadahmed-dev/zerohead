package app.zerohead.mobile.desktop

import app.zerohead.mobile.crypto.AgreementKey
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.agreementKey
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.newAgreementSecret
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.AccountKeys
import app.zerohead.mobile.platform.BrowserSignIn
import app.zerohead.mobile.platform.DeviceKeyStore
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SecretStore
import app.zerohead.mobile.platform.SettingsStore
import app.zerohead.mobile.platform.SigningKeyStore
import app.zerohead.mobile.platform.TrialNumbers
import app.zerohead.mobile.presence.DesktopSigningKeys
import app.zerohead.mobile.presence.PresenceHelper
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * What this app is called to the system. It stands beside the app of `desktop/` while it is tried, so
 * nothing of the two may be the same: not the name, not the ID and not the folder.
 */
object DesktopProduct {
    val shipping = java.lang.Boolean.getBoolean("zerohead.shipping")
    val portable = !shipping && DesktopPlatform::class.java.getResource("/test-connect") != null
    val macTrial get() = portable && Os.now == Os.MAC
    val NAME = if (shipping) "zerohead" else "zerohead trial"
    val ID = if (shipping) "app.zerohead.desktop" else "app.zerohead.trial"

    /** What a link into the app starts with. */
    val SCHEME = if (shipping) "zerohead" else "zerohead-trial"
    internal val FOLDER = if (shipping) "zerohead-desktop" else "zerohead-trial"

    /** Where the app keeps its own choices. zerohead's data is somewhere else and is never opened. */
    fun folder(os: Os = Os.now, env: (String) -> String? = System::getenv): Path {
        MacTrial.here?.let { trial ->
            trial.checkFolders()
            privateFolder(trial.root)
            return privateFolder(trial.choices)
        }
        val home = Path.of(System.getProperty("user.home"))
        val parent = env("ZEROHEAD_APP_HOME")?.let(Path::of) ?: when (os) {
            Os.WINDOWS -> env("LOCALAPPDATA")?.let(Path::of) ?: home.resolve("AppData/Local")
            Os.MAC -> home.resolve("Library/Application Support")
            Os.LINUX -> env("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") }?.let(Path::of) ?: home.resolve(".config")
        }
        return privateFolder(parent.resolve(FOLDER))
    }
}

private val posix = Files.getFileStore(Path.of(System.getProperty("java.io.tmpdir"))).supportsFileAttributeView("posix")

/** For this user only. On Windows a folder in the user's own place already is. */
internal fun privateFolder(path: Path): Path {
    Files.createDirectories(path)
    if (posix) Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"))
    return path
}

/** Writes a file that only this user can read. It replaces the one that is there or changes nothing. */
internal fun privateFile(path: Path, text: String) {
    val next = if (posix) Files.createTempFile(path.parent, "new-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
    else Files.createTempFile(path.parent, "new-", ".tmp")
    try {
        Files.writeString(next, text)
        Files.move(next, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        Files.deleteIfExists(next)
    }
}

/** Words by name in one file that only this user can read. A write replaces the file or changes nothing. */
internal class WordsFile(private val path: Path) {
    fun read(): Map<String, String> {
        if (!Files.exists(path)) return emptyMap()
        return json.decodeFromString(Files.readString(path))
    }

    fun write(words: Map<String, String>) = privateFile(path, json.encodeToString(words))

    private companion object {
        val json = Json { prettyPrint = true }
    }
}

/**
 * Zerohead Connect. A package that is made to be tried or measured carries a file with the address of a
 * service on this computer instead (`-PdesktopTestConnect`). No release has it: `scripts/desktop-common.sh` looks.
 */
internal val CONNECT: String = DesktopPlatform::class.java.getResource("/test-connect")?.readText()?.trim()
    ?.also { require(Regex("https?://127\\.0\\.0\\.1:\\d+").matches(it) ||
        (DesktopProduct.macTrial && Regex("https://[a-z0-9.-]+").matches(it) && !it.endsWith("zerohead.app"))) }
    ?: "https://connect.zerohead.app"

/** The computer the desktop app runs on. [folder] is the app's own. */
class DesktopPlatform(private val folder: Path, override val appVersion: String) : Platform, AutoCloseable {
    override val serviceUrl = CONNECT
    override val deviceName: String by lazy { runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.substringBefore('.')?.takeIf { it.isNotBlank() } ?: "This computer" }

    private val kept = KeptSettings(WordsFile(folder.resolve("settings.json")))
    override val settings: SettingsStore get() = kept
    override val trialNumbers = if (DesktopProduct.macTrial) TrialNumbers(settings, {
        java.lang.management.ManagementFactory.getRuntimeMXBean().uptime
    }) {
        withContext(Dispatchers.IO) {
            runCatching {
                val memory = ProcessBuilder("/bin/ps", "-o", "rss=", "-p", ProcessHandle.current().pid().toString()).start()
                memory.inputStream.bufferedReader().use { "${it.readText().trim().toLong() / 1024} MiB (RSS)" }
            }.getOrDefault("unavailable")
        }
    } else null

    /** The files of messages that were not sent yet. */
    val waiting: Path = folder.resolve("waiting")

    override val system: String = when (Os.now) {
        Os.WINDOWS -> "windows"
        Os.MAC -> "macos"
        Os.LINUX -> "linux"
    }
    override val accountKeys: DeviceKeyStore = FileKeys(FileSecrets(WordsFile(folder.resolve("account-key.json"))))

    /** Asks with Windows Hello, Touch ID or an approval password before it signs. */
    override val signingKeys: SigningKeyStore = DesktopSigningKeys(folder.resolve("approval-key.json"), PresenceHelper(DesktopHelpers.find("zerohead-presence")), DesktopWindow::handle)
    override val spareKeys = AccountKeys(
        FileKeys(FileSecrets(WordsFile(folder.resolve("account-key-2.json")))),
        DesktopSigningKeys(folder.resolve("approval-key-2.json"), PresenceHelper(DesktopHelpers.find("zerohead-presence")), DesktopWindow::handle, checkNotNull(signingKeys.password)),
    )
    override val browser: BrowserSignIn = LoopbackSignIn()

    override val secrets: SecretStore = FileSecrets(WordsFile(folder.resolve("secrets.json")))
    override val deviceKeys: DeviceKeyStore = FileKeys(FileSecrets(WordsFile(folder.resolve("device-key.json"))))

    override fun httpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient = HttpClient(OkHttp) { configure() }

    /** Writes what is not written yet. */
    override fun close() = kept.close()

    fun saveBeforeRestart(): Boolean = kept.flush()

    /** Choices and unsent words, and with [keys] also who this app is. For who deletes zerohead's data too. */
    fun forget(keys: Boolean) {
        kept.forget()
        val files = OnDisk(waiting)
        files.clearFiles()
        if (files.ownFolder()) {
            val _ = runCatching { Files.deleteIfExists(waiting) }
        }
        val names = if (keys) listOf("settings.json", "secrets.json", "device-key.json", "account-key.json", "approval-key.json", "account-key-2.json", "approval-key-2.json") else listOf("settings.json")
        for (name in names) Files.deleteIfExists(folder.resolve(name))
    }
}

/** Read once, and written a moment after a change, because a draft changes with every key. */
private class KeptSettings(private val file: WordsFile) : SettingsStore, AutoCloseable {
    // A file that cannot be read is replaced by the next choice. Nothing in it is worth stopping for.
    private val words = runCatching { file.read() }.getOrDefault(emptyMap()).toMutableMap()
    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "settings").apply { isDaemon = true } }
    private var waiting: ScheduledFuture<*>? = null

    @Synchronized
    override fun get(name: String): String? = words[name]

    @Synchronized
    override fun set(name: String, value: String?) {
        if (words[name] == value) return
        if (value == null) words.remove(name) else words[name] = value
        if (waiting?.isDone != false) waiting = writer.schedule(::write, 400, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    override fun forget(prefix: String) = words.keys.filter { it.startsWith(prefix) }.forEach { set(it, null) }

    @Synchronized
    private fun write() {
        waiting = null
        flush()
    }

    @Synchronized
    fun flush(): Boolean = runCatching { file.write(words.toMap()) }.isSuccess

    @Synchronized
    fun forget() {
        waiting?.cancel(false)
        waiting = null
        words.clear()
    }

    override fun close() {
        writer.shutdownNow()
        val _ = writer.awaitTermination(2, TimeUnit.SECONDS)
        if (waiting != null) write()
    }
}

private class FileSecrets(private val file: WordsFile) : SecretStore {
    private val lock = Mutex()

    override suspend fun get(name: String): String? = lock.withLock { withContext(Dispatchers.IO) { file.read()[name] } }

    override suspend fun set(name: String, value: String?) = lock.withLock {
        withContext(Dispatchers.IO) { file.write(file.read().let { if (value == null) it - name else it + (name to value) }) }
    }

    override suspend fun clear() = lock.withLock { withContext(Dispatchers.IO) { file.write(emptyMap()) } }
}

/** A computer has no place for a key that every system shares, so it lies in a file of this user's. */
private class FileKeys(private val store: SecretStore) : DeviceKeyStore {
    override suspend fun loadOrCreate(): AgreementKey {
        store.get(NAME)?.let { return Crypto.agreementKey(it.fromBase64Url()) }
        val secret = Crypto.newAgreementSecret()
        store.set(NAME, secret.toBase64Url())
        return Crypto.agreementKey(secret)
    }

    override suspend fun delete() = store.set(NAME, null)

    private companion object {
        const val NAME = "agreement"
    }
}
