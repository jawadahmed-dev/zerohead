package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.screens.data.DataAccount

/** The [Place] whose zerohead runs on the same system as this app, so both name a folder alike. */
internal const val THIS_SYSTEM = "here"

/**
 * A zerohead that this app can show: the one on this computer, one in Linux on Windows, or another
 * computer of the account. [note] says which of them it is where a name does not.
 */
class Place(
    /** The same one after a restart of the app. */
    val id: String,
    val name: String,
    val note: String? = null,
    /** On this computer, so nothing of it goes through the internet. */
    val here: Boolean = true,
    /** Opens a connection, again and again: [RpcClient] asks for the next one when this one ended. */
    val open: suspend () -> MessageChannel,
)

/**
 * Who is signed in on this app, and what stands before it until somebody is. The sign-in screens
 * implement it, and `main` of the desktop app hands it to [DesktopApp]. Nothing else has to change
 * for them.
 */
@Stable
interface AccountGate {
    /**
     * The account's other computers, for the switcher, where they stand under this one. The computer
     * the app runs on is not among them. State of Compose, so a change is drawn.
     */
    val others: List<Place>

    /**
     * Draws [app] when nobody has to sign in, and its own screens over the whole window until then.
     * [here] is the zerohead on this computer, once it is found: a sign-in attaches it to the account.
     */
    @Composable
    fun Gate(here: Place?, app: @Composable () -> Unit)

    /** Opens "Account and devices", for the last line of the switcher. Null while there is none. */
    val manage: (() -> Unit)? get() = null

    /** What the account has to do when data comes from a file or zerohead is removed. Null while there is none. */
    val data: DataAccount? get() = null
}

/** Until there are accounts: only what is on this computer. */
object NoAccountYet : AccountGate {
    override val others: List<Place> = emptyList()

    @Composable
    override fun Gate(here: Place?, app: @Composable () -> Unit) = app()
}
