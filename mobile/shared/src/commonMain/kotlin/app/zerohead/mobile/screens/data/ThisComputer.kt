package app.zerohead.mobile.screens.data

import app.zerohead.mobile.data.Computer

/** A file on this computer, as somebody chose it. */
class ChosenFile(
    /** As the person knows it. */
    val shown: String,
    /** As the zerohead that reads or writes it knows it, which can be in Linux on Windows. */
    val path: String,
    /** The room where it is. Null when the system does not say. */
    val free: Long? = null,
    /** There is a file with this name already. */
    val there: Boolean = false,
)

/** What stays after zerohead was removed. */
class Removed(
    /** The folder with the companies. */
    val home: String?,
    /** What is still in it: it may be the person's, although zerohead gives some of these names too. */
    val left: List<String> = emptyList(),
)

/** Removing did not work, in words for a person. */
class RemoveFailed(message: String) : Exception(message)

/**
 * What only an app on the computer itself can do about somebody's data. [place] is the `id` of a
 * `Place`: the zerohead of this system, or one in Linux on Windows. Any other is refused. Elsewhere
 * `Here.onThisDisk` is asked before a dialog or a path. Here one in Linux may have them too, because
 * each path is turned into the one that side knows. `jvmMain/…/removal/` has the real one, and a test
 * gives its own, so that nothing real is ever removed.
 */
interface ThisComputer {
    /** The system's dialog for where to save. Null when nothing was chosen. Fails in words when that place cannot be used. */
    suspend fun target(place: String, name: String): ChosenFile?

    /** The system's dialog for a file that was saved. */
    suspend fun source(place: String): ChosenFile?

    /** The folder with the companies, as this system shows it. Null when nobody knows it. */
    suspend fun home(place: String): String?

    /**
     * Removes the service and its program, and with [data] the companies too. [home] is the folder that the
     * person was shown: with [data] nothing is removed when zerohead uses another one. Fails with [RemoveFailed].
     */
    suspend fun remove(place: String, data: Boolean, home: String?): Removed

    /**
     * Which of [names] are still in the folder [home], as [remove] named the two. None when zerohead is in
     * that folder again, and null when nobody can say.
     */
    suspend fun stillThere(home: String, names: List<String>): List<String>?

    /** Shows the folder in the system's own program for files. Fails in words. */
    suspend fun openFolder(home: String)

    /**
     * What this app kept about it. With [data] also what the person wrote and chose. [keys] are those of
     * this app in the account: they stay while the account still names it, or nobody could sign in with it.
     */
    fun forget(place: String, data: Boolean, keys: Boolean)

    /** How the person removes the app itself afterwards. Null where nothing is installed. */
    val lastStep: String?

    fun quit()

    /** A window that belongs to no computer, as in the tests of other screens. */
    object None : ThisComputer {
        override suspend fun target(place: String, name: String): ChosenFile? = null
        override suspend fun source(place: String): ChosenFile? = null
        override suspend fun home(place: String): String? = null
        override suspend fun remove(place: String, data: Boolean, home: String?): Removed = throw RemoveFailed("This window cannot remove zerohead.")
        override suspend fun stillThere(home: String, names: List<String>): List<String>? = null
        override suspend fun openFolder(home: String) = throw RemoveFailed("This window cannot open a folder.")
        override fun forget(place: String, data: Boolean, keys: Boolean) = Unit
        override val lastStep: String? = null
        override fun quit() = Unit
    }
}

/** The account's part in it. `AccountGate.data` gives it, and null while there are no accounts. */
interface DataAccount {
    /** Who is signed in on this app. Null when nobody is. */
    val email: String?

    /** What the person has to know before this app leaves the account. */
    val warning: String? get() = null

    /**
     * Signs that the companies of [computer], which came from a file, run here from now on. Asked
     * again after a failure, so it does nothing that is done already. What was here before the file
     * leaves the account with it, and the person reads its name ([placeBefore]) before they say yes.
     */
    suspend fun letIn(computer: Computer)

    /** The name in the account of what was here before the file. Null when it has no place there. */
    suspend fun placeBefore(): String? = null

    /** Takes this computer and this app off the account. Fails with [NotReached] when nobody can be told now. */
    suspend fun leave()
}

/** zerohead Connect could not be reached. Nothing was changed there. */
class NotReached : Exception("Your account could not be reached.")
