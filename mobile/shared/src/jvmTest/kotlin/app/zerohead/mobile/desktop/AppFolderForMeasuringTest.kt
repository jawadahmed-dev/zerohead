package app.zerohead.mobile.desktop

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.MemorySigningKeys
import app.zerohead.mobile.account.Computers
import app.zerohead.mobile.account.Decision
import app.zerohead.mobile.account.EnterStep
import app.zerohead.mobile.account.JoinStep
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.StandInConnect
import app.zerohead.mobile.account.entering
import app.zerohead.mobile.account.request
import app.zerohead.mobile.account.until
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.platform.AccountKeys
import app.zerohead.mobile.platform.Platform
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Makes what the desktop app keeps after somebody signed in, so that `scripts/desktop-start.py` can
 * measure how long a normal start takes. The phone that says yes and the service are stand-ins, and
 * nobody has to press anything. Without the script it goes into a temporary folder.
 */
class AppFolderForMeasuringTest {
    @Test
    fun signedInFolder() {
        val folder = System.getenv("ZEROHEAD_MEASURE_FOLDER")?.let(Path::of) ?: Files.createTempDirectory("measure")
        val address = System.getenv("ZEROHEAD_MEASURE_CONNECT") ?: "https://127.0.0.1:9"
        val server = System.getenv("ZEROHEAD_MEASURE_SERVER_ID") ?: "server"
        val service = StandInConnect { System.currentTimeMillis() }
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        val computers = Computers(service)
        fun account(platform: Platform) = Account(platform, scope, computers, 5.milliseconds, { service.now() }, opens = false)
        fun does(work: suspend () -> Unit) = runBlocking { scope.async { work() }.await() }
        DesktopPlatform(privateFolder(folder), "0.0.0").use { real ->
            val desktop = object : Platform by real {
                override val serviceUrl = address

                // The real ones ask a person. The app uses its key only to approve something.
                override val signingKeys = MemorySigningKeys()
                override val spareKeys = AccountKeys(real.spareKeys.agree, MemorySigningKeys())
                override fun httpClient(configure: HttpClientConfig<*>.() -> Unit) = HttpClient(service.engine) { configure() }
            }
            val phone = account(MemoryPlatform(address, service = service.engine, deviceName = "Pixel 9"))
            val app = account(desktop)
            does {
                phone.start()
                phone.signUp("jo@acme.example", "correct horse")
                phone.entering().confirmEmail("123456")
                phone.newCode = null
                app.start()
                app.signIn("jo@acme.example", "correct horse")
            }
            does {
                val joiner = (app.entering().step.value as EnterStep.Approve).joiner
                scope.launch { joiner.run() }
                joiner.until(JoinStep.WAITING)
                phone.look(phone.member!!)
                phone.openRequest()
                joiner.until(JoinStep.COMPARE)
                phone.request(RequestStep.COMPARE)
                joiner.theyMatch()
                phone.approver!!.theyMatch(Decision())
                phone.request(RequestStep.DONE)
                withTimeout(20.seconds) { while (app.member == null || app.stage is Stage.Entering) delay(20) }
            }
            // "Not now" to adding this computer: its server is a real one and knows nothing of the stand-in.
            real.settings.set("zerohead.add_computer_later", server)
        }
        // What a start does first: it is signed in from the files alone.
        DesktopPlatform(folder, "0.0.0").use { real ->
            val again = account(object : Platform by real { override val serviceUrl = address })
            does { again.start() }
            assertNotNull(again.member)
        }
        scope.cancel()
    }
}
