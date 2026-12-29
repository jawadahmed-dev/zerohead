package app.zerohead.mobile.desktop

import app.zerohead.mobile.account.AccountProblem

/**
 * Sets zerohead up on this computer with the program that is packed with the app. `CarriedServer` is the
 * real one, and a test gives its own, so that nothing real is ever installed.
 */
interface ServerSetUp {
    /**
     * Installs and starts the service, or puts it right when something is broken. One that is as it
     * should be is left alone. Fails with [SetUpFailed].
     */
    suspend fun install(): SetUp

    /**
     * Gets Git, or begins to. Gives words when the person goes on somewhere else, and null when it is
     * there. Null where there is no button for it, and [gitWords] says how.
     */
    val installGit: (suspend () -> String?)?

    val gitWords: String

    /** The zerohead that is on this computer already, when the app found none that it can talk to. Changes nothing. */
    suspend fun look(): Already? = null

    /**
     * Has the older one here update itself, which never cuts work short, and comes back when the new one
     * runs. Tells [said] what goes on. Fails with [SetUpFailed], and then everything is as it was.
     */
    suspend fun update(older: Already.Older, said: (UpdateStep) -> Unit): Unit = throw SetUpFailed("This app cannot update it.")

    /** Opens the page of the one at [Already.InLinux.address] in the person's own browser. */
    fun browse(address: String) = Unit

    /** Whether Git is there now. */
    suspend fun hasGit(): Boolean

    /** Neither a service nor a program of zerohead is on this computer, so nobody can start it. False when that is not sure. */
    suspend fun isGone(): Boolean = false
}

/** A zerohead that is on this computer and that this app cannot open as it is. */
sealed interface Already {
    /** From before there were accounts. The background service runs [program]. */
    data class Older(val version: String, val program: String, val home: String, val address: String) : Already

    /** The same, but started by hand, so nothing here can start the new one in its place. */
    data class ByHand(val version: String) : Already

    /** It is set up and does not run. [older]: the one that is packed with the app takes its place. */
    data class Stopped(val older: Boolean) : Already

    /** In [name], a Linux on Windows, where the program of this app cannot run. [address] is null when it does not answer. */
    data class InLinux(val name: String, val version: String, val older: Boolean, val address: String?) : Already
}

enum class UpdateStep { ASKING, GETTING, WAITING, STARTING }

class SetUp(val hasGit: Boolean)

/** In words for a person. */
class SetUpFailed(message: String) : AccountProblem(message)
