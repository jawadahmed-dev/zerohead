package app.zerohead.mobile.screens.data

import app.zerohead.mobile.account.AccountProblem
import app.zerohead.mobile.account.Standing
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.account.shown
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.rpc.LostError
import app.zerohead.mobile.trust.TrustException
import kotlinx.coroutines.CancellationException

/**
 * [DataAccount] for an app that is signed in with [account]. The desktop's `AccountGate` gives it as its
 * `data`, with the same [beside] as its `Platform`.
 */
class AccountData(private val account: Account, private val beside: ServerBeside?) : DataAccount {
    override val email: String? get() = account.member?.state?.value?.saved?.email

    override val warning: String? get() = if (account.member?.state?.value?.lastTrusted == true)
        "This is your only device that can approve others. You will need your recovery code to get back into your account." else null

    override suspend fun letIn(computer: Computer) = told {
        account.stay {
            val member = account.member ?: return@stay
            // What a try before this one signed, and the computer did not hear of.
            beside?.let { member.attach(it) }
            // One that may not approve would only wait here.
            if (!member.state.value.mayApprove) throw AccountProblem("This device cannot approve others, so it cannot do this alone. On a device of yours that can, open Account and devices and choose “Let it approve others” for this one.")
            val _ = account.addThisComputer()
        }
    }

    override suspend fun placeBefore(): String? = try {
        beside?.let { account.member?.placeBefore(it) }?.let { shown(it.name) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // It does not answer, and then it cannot be let in either.
        null
    }

    override suspend fun leave() = told {
        account.stay {
            val member = account.member ?: return@stay
            if (member.state.value.standing == Standing.IN) member.leave(stopAgents = true)
            // It is off the account. The zerohead beside goes next, so it may not answer any more.
            try {
                beside?.detach(stopAgents = true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
            }
            account.forgetMember()
        }
    }

    /** Everything that is not an answer is an outage. */
    private suspend fun told(work: suspend () -> Unit) {
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val answered = error is ServiceError || error is AccountProblem || error is SigningRefused || error is TrustException || error is ApiError || error is LostError
            throw if (answered) AccountProblem(error.accountTrouble()) else NotReached()
        }
    }
}
