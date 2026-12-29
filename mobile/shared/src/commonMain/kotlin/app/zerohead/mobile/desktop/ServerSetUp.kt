package app.zerohead.mobile.desktop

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

    /** Whether Git is there now. */
    suspend fun hasGit(): Boolean

    /** Neither a service nor a program of zerohead is on this computer, so nobody can start it. False when that is not sure. */
    suspend fun isGone(): Boolean = false
}

class SetUp(val hasGit: Boolean)

/** In words for a person. */
class SetUpFailed(message: String) : Exception(message)
