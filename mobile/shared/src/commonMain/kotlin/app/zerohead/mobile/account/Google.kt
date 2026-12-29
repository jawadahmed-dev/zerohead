package app.zerohead.mobile.account

import app.zerohead.mobile.connect.AccountService
import app.zerohead.mobile.connect.AccountSession
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.platform.BrowserSignIn
import io.ktor.http.Url

/**
 * Signing in with Google in the person's own browser (PROTOCOL.md §16). The code that comes back is
 * worth nothing without the secret that never left the app. Null when the person closed the page.
 */
internal suspend fun googleSignIn(service: AccountService, browser: BrowserSignIn): AccountSession? {
    val verifier = freshSecret()
    val state = freshSecret()
    val challenge = Crypto.sha256(verifier.encodeToByteArray()).toBase64Url()
    val back = browser.ask { to -> "${service.address}/sign-in/google?$to&challenge=$challenge&state=$state" } ?: return null
    val query = Url(back).parameters
    // An answer to somebody else's question, such as a link that was sent.
    if (query["state"] != state) throw AccountProblem("That sign-in was not started here. Start it again.")
    when (query["error"]) {
        null -> Unit
        "cancelled" -> return null
        "not_linked" -> throw AccountProblem("There is an account with this email already, and it has a password. Sign in with the email and the password.")
        else -> throw AccountProblem("Google did not finish the sign-in. Try again.")
    }
    return service.exchange(query["code"] ?: throw AccountProblem("Google did not finish the sign-in. Try again."), verifier)
}
