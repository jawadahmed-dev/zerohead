package app.zerohead.mobile.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.zerohead.mobile.account.Member
import app.zerohead.mobile.account.accountTrouble
import app.zerohead.mobile.connect.News
import app.zerohead.mobile.connect.NewsAnswer
import app.zerohead.mobile.connect.ServiceError
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork

private const val TOO_MANY = "Too many confirmation emails. Try again later."

/** Why no confirmation email went out, although the choice is kept. */
private fun unsent(answer: NewsAnswer): String? = when (answer.confirmation) {
    "limited" -> "Too many confirmation emails. Try Send it again later."
    "failed" -> "The confirmation email could not be sent. Try Send it again."
    else -> null
}

/**
 * News about zerohead by email (`NewsByEmailCard` of the hosted web app, PROTOCOL.md §13). A tick only
 * asks: the address confirms it from an email. The box is ticked while that waits, too.
 */
@Composable
internal fun NewsCard(member: Member) {
    var news by remember(member) { mutableStateOf<News?>(null) }
    var note by remember(member) { mutableStateOf<String?>(null) }
    var unread by remember(member) { mutableStateOf(false) }
    val loading = rememberWork()
    val work = rememberWork { it.accountTrouble() }
    val service = member.service
    fun load() = loading.run {
        try {
            news = service.news(member.credential)
            unread = false
        } catch (error: Exception) {
            unread = true
            throw error
        }
    }
    fun change(ask: suspend () -> NewsAnswer, said: (NewsAnswer) -> String?) {
        note = null
        work.run {
            try {
                val answer = ask()
                news = answer.marketing
                note = said(answer)
            } catch (error: ServiceError) {
                when (error.status) {
                    429 -> note = TOO_MANY
                    // It was confirmed or turned off somewhere else in the meantime.
                    409 -> news = service.news(member.credential)
                    else -> throw error
                }
            }
        }
    }
    LaunchedEffect(member) { load() }
    // Back from the email, where it was confirmed.
    LifecycleResumeEffect(member) {
        if (news?.status == "pending") load()
        onPauseOrDispose {}
    }
    SettingsCard("News by email", Lucide.Mail) {
        val now = news
        when {
            now != null -> {
                Check(
                    "Email me news about zerohead", now.status != "off",
                    { on -> change({ service.setNews(member.credential, on) }, ::unsent) },
                    hint = "Resend sends the email. We ask you to confirm by email first, and you can unsubscribe at any time.",
                    enabled = !work.busy,
                )
                if (now.status == "pending" && !now.canSend) Note("The confirmation email can’t be sent yet. Your choice is kept.")
                else if (now.status == "pending") SettingRow("Waiting for you", note ?: "Check your email to confirm.") {
                    Button("Send it again", enabled = !work.busy) {
                        change({ service.resendNews(member.credential) }) { if (it.confirmation == "sent") "Sent. Check your email to confirm." else unsent(it) }
                    }
                } else note?.let { Note(it) }
                Trouble(work.error)
            }
            unread && !loading.busy -> SettingRow("Your choice", "It could not be read.") { Button("Try again") { load() } }
            else -> Note("Loading…")
        }
    }
}
