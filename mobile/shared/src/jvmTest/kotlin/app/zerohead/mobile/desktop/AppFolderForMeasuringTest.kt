package app.zerohead.mobile.desktop

import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.account.Computers
import app.zerohead.mobile.account.Decision
import app.zerohead.mobile.account.EnterStep
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.StandInConnect
import app.zerohead.mobile.account.entering
import app.zerohead.mobile.account.request
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.platform.Platform
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Path
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Makes what the desktop app keeps after somebody signed in, so that `scripts/desktop-start.py` can
 * measure how long a normal start takes. The phone that says yes and the service are stand-ins, and
 * nobody has to press anything. Skipped unless the script asks for it.
 */
class AppFolderForMeasuringTest {
    @Test
    fun signedInFolder() {
        val folder = System.getenv("ZEROHEAD_MEASURE_FOLDER")
        assumeTrue(folder != null)
        val address = System.getenv("ZEROHEAD_MEASURE_CONNECT")
        val server = System.getenv("ZEROHEAD_MEASURE_SERVER_ID")
        val service = StandInConnect { System.currentTimeMillis() }
        val scope = CoroutineScope(Dispatchers.Swing + Job())
        val computers = Computers(service)
        fun account(platform: Platform) = Account(platform, scope, computers, 5.milliseconds, { service.now() }, opens = false)
        fun does(work: suspend () -> Unit) = runBlocking { scope.launch { work() }.join() }
        DesktopPlatform(privateFolder(Path.of(folder)), "0.0.0").use { real ->
            val desktop = object : Platform by real {
                override val serviceUrl = address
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
            val joiner = (app.entering().step.value as EnterStep.Approve).joiner
            scope.launch { joiner.run() }
            does {
                phone.look(phone.member!!)
                phone.openRequest()
                phone.request(RequestStep.COMPARE)
                joiner.theyMatch()
                phone.approver!!.theyMatch(Decision())
                phone.request(RequestStep.DONE)
                withTimeout(20.seconds) { while (app.member == null || app.stage is Stage.Entering) delay(20) }
            }
            // "Not now" to adding this computer: its server is a real one and knows nothing of the stand-in.
            real.settings.set("zerohead.add_computer_later", server)
        }
        scope.cancel()
    }
}
