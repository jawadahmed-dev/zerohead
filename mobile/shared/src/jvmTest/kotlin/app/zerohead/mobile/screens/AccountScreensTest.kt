package app.zerohead.mobile.screens

import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.ZeroheadApp
import app.zerohead.mobile.account.Computers
import app.zerohead.mobile.account.Decision
import app.zerohead.mobile.account.ENTERING
import app.zerohead.mobile.account.EnterStep
import app.zerohead.mobile.account.JoinStep
import app.zerohead.mobile.account.Joiner
import app.zerohead.mobile.account.MEMBERSHIP
import app.zerohead.mobile.account.RequestStep
import app.zerohead.mobile.account.SERVICE
import app.zerohead.mobile.account.StandInBeside
import app.zerohead.mobile.account.StandInConnect
import app.zerohead.mobile.account.StandInHost
import app.zerohead.mobile.account.entering
import app.zerohead.mobile.account.eventually
import app.zerohead.mobile.account.request
import app.zerohead.mobile.account.until
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.crypto.Crypto
import app.zerohead.mobile.crypto.fromBase64Url
import app.zerohead.mobile.crypto.toBase64Url
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.data.WireJson
import app.zerohead.mobile.platform.ApprovalPassword
import app.zerohead.mobile.platform.Confirmation
import app.zerohead.mobile.platform.KeepText
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.platform.ServerBeside
import app.zerohead.mobile.platform.SigningRefused
import app.zerohead.mobile.platform.keepTextForTest
import app.zerohead.mobile.sealWebPush
import app.zerohead.mobile.trust.Body
import app.zerohead.mobile.trust.DeviceRecord
import app.zerohead.mobile.trust.HostRecord
import app.zerohead.mobile.trust.TrustList
import app.zerohead.mobile.trust.sign
import app.zerohead.mobile.trust.toHex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObject

private const val EMAIL = "jo@acme.example"
private const val PASSWORD = "correct horse"

/** What a person sees from the first start to a second device, on a phone and in a window of 1000. */
class AccountScreensTest {
    private class World(val dark: Boolean, val design: String = "ashfall") {
        val scope = CoroutineScope(Dispatchers.Swing + Job())
        val service = StandInConnect()
        val computers = Computers(service)

        fun device(name: String, system: String = "android", beside: ServerBeside? = null, notifications: MemoryNotifications? = null) = MemoryPlatform(SERVICE, beside = beside, notifications = notifications, chosen = mapOf("zerohead.theme" to if (dark) "dark" else "light", "zerohead.design" to design), service = service.engine, deviceName = name, system = system)
        fun account(platform: MemoryPlatform) = Account(platform, scope, computers, 5.milliseconds, { service.now() })

        /** Away from the screen, on the thread of the app. */
        fun does(work: suspend () -> Unit) = runBlocking {
            val done = CompletableDeferred<Result<Unit>>()
            scope.launch { done.complete(runCatching { work() }) }
            done.await().getOrThrow()
        }

        /** A device of the account whose recovery code was put away. */
        fun first(account: Account): Account = account.also {
            does {
                account.signUp(EMAIL, PASSWORD)
                account.entering().confirmEmail("123456")
                account.putCodeAway()
            }
        }

        fun joiner(account: Account): Joiner = assertIs<EnterStep.Approve>(account.entering().step.value).joiner

        /** Another device signs in, and [on] hears of it. */
        fun asks(on: Account, name: String, beside: ServerBeside? = null): Pair<Account, Joiner> {
            val other = account(device(name, "windows", beside))
            does { other.signIn(EMAIL, PASSWORD) }
            val joiner = joiner(other)
            scope.launch { joiner.run() }
            does {
                joiner.until(JoinStep.WAITING)
                on.look(on.member!!)
            }
            return other to joiner
        }
    }

    /** The whole app with [account]. */
    private fun shows(name: String, width: Int, account: Account, platform: MemoryPlatform, scale: Float, test: TestPhone.() -> Unit) =
        onPhone(if (width == 1000) TestLook.LIGHT else TestLook.DARK, width, 900, scale, if (width == 1000) 1f else 2f, content = { ZeroheadApp(platform, account, Dispatchers.Unconfined) }) {
            test()
            picture("$name-$width-x$scale")
        }

    /** At phone width, with large letters, and in a window. */
    private fun world(test: World.(width: Int, scale: Float) -> Unit) {
        for ((width, scale) in listOf(360 to 1f, 360 to 1.6f, 1000 to 1f)) {
            val world = World(dark = width != 1000)
            try {
                world.test(width, scale)
            } finally {
                world.scope.cancel()
            }
        }
    }

    @Test
    fun theFirstDevice() = world { width, scale ->
        val platform = device("Pixel 9")
        val shared = mutableListOf<String>()
        keepTextForTest = KeepText(save = { _, _ -> true }, share = { shared += it; true })
        shows("account-first", width, account(platform), platform, scale) {
            see("Create your account")
            see("Use the same account on this phone and that computer.")
            assertFalse(has("Skip sign"))
            check("welcome")
            press("Create account")
            see("Enter your email and a password.")
            type("Email", EMAIL)
            type("Password", PASSWORD)
            press("Create account")
            see("Type the 6 digits")
            check("email")
            type("The 6 digits", "123 456")
            press("Go on")
            see("Save your recovery code")
            check("code")
            press("Save as a file")
            see("The file is saved.")
            press("Share")
            see("The app you choose can read the code")
            check("share")
            assertEquals(emptyList(), shared)
            press("Choose where")
            see("Check that it arrived")
            assertEquals(1, shared.size)
            picture("account-code-$width-x$scale")
            press("I will do this later")
            see("Install zerohead on a computer next")
            check("no computer")
            press("Account and devices")
            see("Devices, 1 of 3")
            see("Each phone or computer counts once")
            see("Not saved yet")
            check("devices")
            press("Sign out this phone")
            see("nobody can take it out of the list")
            check("sign out")
        }
        keepTextForTest = null
    }

    @Test
    fun aPhoneApprovesAComputer() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        shows("account-approve", width, phone, platform, scale) {
            see("Install zerohead on a computer next")
            val (_, joiner) = asks(phone, "Laptop")
            see("A new device wants to sign in. Is this you?")
            assertFalse(has("Laptop"))
            check("line")
            press("Look at it")
            see("New sign-in: Laptop, Windows")
            see("If it shows another one")
            see(checkNotNull(phone.approver!!.state.value?.number).chunked(3).joinToString(" "))
            see("This device may approve others")
            check("number")
            picture("account-number-$width-x$scale")
            press("They match")
            see("Now press They match on Laptop too")
            check("matched")
            does { joiner.theyMatch() }
            see("Laptop is in")
            check("in")
            press("Done")
            press("Account and devices")
            see("Devices, 2 of 3")
            press("Remove")
            see("It can no longer open your computers.")
            check("remove")
            press("Remove")
            see("If it was lost or stolen")
            check("removed")
            press("Set a new password")
            see("Password now")
        }
        assertEquals(1, service.list?.devices?.size)
    }

    /**
     * A virus scanner can take a desktop's program for the approval key away. Who is asked about a new device then
     * still sees who it is and can refuse it.
     */
    @Test
    fun aRequestIsShownWhenNothingSaysHowTheKeyAsks() = world { width, scale ->
        val platform = device("Office PC", "windows")
        val pc = first(account(platform))
        platform.signingKeys.person.cannotSay = SigningRefused.failed("A part of zerohead that asks whether it is you is missing. Install zerohead again.")
        shows("account-approve-no-key-program", width, pc, platform, scale) {
            val _ = asks(pc, "Laptop")
            press("Look at it")
            see("New sign-in: Laptop, Windows")
            see("Install zerohead again.")
            see("This was not me")
        }
    }

    @Test
    fun aDeviceThatUsedTheOldPhonesCodeStaysUnlessTicked() = world { width, scale ->
        val platform = device("Tablet")
        val tablet = first(account(platform))
        val (phone, joiner) = asks(tablet, "Old phone")
        lets(tablet, joiner, phone, Decision(mayApprove = true))
        val laptop = account(device("Laptop"))
        does {
            val code = phone.member!!.newRecoveryCode().words
            laptop.signIn(EMAIL, PASSWORD)
            laptop.entering().recover(code, emptySet(), stopAgents = true)
            tablet.member!!.refresh()
        }
        shows("account-code-removal", width, tablet, platform, scale) {
            press("Account and devices")
            see("Devices, 3 of 3")
            pressFirst("Remove")
            see("Signed in with a recovery code made on Old phone")
            press("Go back")
            see("Devices, 3 of 3")
            assertEquals(3, service.list!!.devices.size)
            pressFirst("Remove")
            see("Remove Old phone?")
            press("Remove")
            see("Your current recovery code was made on a device Old phone let in")
            check("removed")
            assertEquals(listOf("Tablet", "Laptop"), service.list!!.devices.map { it.record.name })
            press("Make a new recovery code")
            see("Make a new recovery code?")
            press("Make a new one")
            see("Save your recovery code")
            does { laptop.member!!.sync() }
            assertNull(laptop.newCode)
        }
    }

    @Test
    fun aCodeReplacedWhileOnScreenIsExplained() = world { width, scale ->
        val platform = device("Tablet")
        val tablet = first(account(platform))
        val (phone, joiner) = asks(tablet, "Phone")
        lets(tablet, joiner, phone, Decision(mayApprove = true))
        does { tablet.makeCode() }
        shows("account-newer-code", width, tablet, platform, scale) {
            see("Save your recovery code")
            does {
                phone.makeCode()
                tablet.member!!.sync()
            }
            see("Another device made a newer recovery code")
            assertNull(tablet.newCode)
            assertFalse(has("I have saved it"))
            check("newer code")
            press("Make a new recovery code")
            see("Save your recovery code")
            assertNotNull(tablet.newCode)
        }
    }

    /** A phone from before the list, whose session ended with a removal. Nothing is wrong with it. */
    @Test
    fun anOlderSignInThatEndedIsNoAlarm() = world { width, scale ->
        val platform = device("Pixel 9")
        val first = first(account(device("Office PC", "windows")))
        does {
            platform.secrets.set(Account.SIGN_IN, WireJson.encodeToString(SignIn("ended", EMAIL, ConnectDevice("old-1", "Pixel 9", "key"), ConnectComputer("computer-9", "Studio Mac"))))
            platform.secrets.set("pin:computer-9", "key")
        }
        shows("account-session-ended", width, account(platform), platform, scale) {
            see("Older sign-ins end when a device is removed")
            assertFalse(has("You are signed out"))
            check("ended")
            picture("account-session-ended-page-$width-x$scale")
            press("Sign in again")
            see("Go back to what was here")
            type("Password", PASSWORD)
            press("Sign in")
            see("Approve this phone on Office PC")
        }
        does { assertEquals("key", platform.secrets.get("pin:computer-9")) }
        assertEquals(1, first.member!!.state.value.list.devices.size)
    }

    /** A stolen device let another one in, and that one a third. All of them stand on the page. */
    @Test
    fun removingADeviceShowsWhatItLetInFurtherDown() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        val (laptop, one) = asks(phone, "Laptop")
        fun yes(on: Account, joiner: Joiner, name: String, other: Account) = does {
            on.openRequest()
            joiner.until(JoinStep.COMPARE)
            on.request(RequestStep.COMPARE)
            on.approver!!.theyMatch(Decision(mayApprove = true))
            joiner.theyMatch()
            on.request(RequestStep.DONE)
            on.approver!!.close()
            eventually("$name to be in") { other.member != null }
        }
        yes(phone, one, "Laptop", laptop)
        val (tablet, two) = asks(laptop, "Tablet")
        yes(laptop, two, "Tablet", tablet)
        val (attic, three) = asks(tablet, "Attic")
        does {
            tablet.openRequest()
            three.until(JoinStep.COMPARE)
            tablet.request(RequestStep.COMPARE)
            service.maxDevices = 4
            tablet.approver!!.theyMatch(Decision())
            three.theyMatch()
            eventually("Attic to be in") { attic.member != null }
            phone.member!!.refresh()
        }
        shows("account-remove-further", width, phone, platform, scale) {
            press("Account and devices")
            see("Devices, 4 of 4")
            pressFirst("Remove")
            see("Laptop let these in, or one of them did.")
            see("Tablet")
            see("Attic")
            check("remove")
        }
    }

    @Test
    fun newsByEmailIsAskedForConfirmedAndTurnedOff() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        shows("account-news", width, phone, platform, scale) {
            val box = "Email me news about zerohead"
            press("Account and devices")
            see(box)
            see("you can unsubscribe at any time")
            assertEquals("off", service.news)
            press(box)
            see("Check your email to confirm.")
            check("news waits")
            picture("account-news-waits-$width-x$scale")
            press("Send it again")
            see("Sent. Check your email to confirm.")
            service.newsEmail = "limited"
            press("Send it again")
            see("Too many confirmation emails. Try again later.")
            // Confirmed in the browser: there is nothing to send any more.
            service.news = "on"
            press("Send it again")
            gone("Send it again")
            press(box)
            waitFor("news to be off") { service.news == "off" }
            service.newsEmail = "unavailable"
            press(box)
            see("The confirmation email can’t be sent yet. Your choice is kept.")
            check("news")
        }
        assertEquals(3, service.asked.count { it == "PUT /v1/me/marketing" })
    }

    @Test
    fun newsByEmailInTheOtherLook() {
        for (dark in listOf(true, false)) {
            val world = World(dark, "photocopy")
            try {
                with(world) {
                    val platform = device("Pixel 9")
                    val phone = first(account(platform))
                    onPhone(if (dark) TestLook.DARK else TestLook.LIGHT, 1000, 900, 1f, 1f, content = { ZeroheadApp(platform, phone, Dispatchers.Unconfined) }) {
                        press("Account and devices")
                        press("Email me news about zerohead")
                        see("Check your email to confirm.")
                        picture("account-news-photocopy-${if (dark) "dark" else "light"}")
                        check("news in Photocopy")
                    }
                }
            } finally {
                world.scope.cancel()
            }
        }
    }

    @Test
    fun aChoiceThatCannotBeReadIsNoOff() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        service.block = "GET /v1/me/marketing"
        shows("account-news-unread", width, phone, platform, scale) {
            press("Account and devices")
            see("It could not be read.")
            assertFalse(has("Email me news about zerohead"))
            service.block = null
            press("Try again")
            see("Email me news about zerohead")
        }
    }

    @Test
    fun differentNumbersAreAnAlarm() = world { width, scale ->
        val platform = device("Laptop", "windows")
        val laptop = account(platform)
        val phone = first(account(device("Pixel 9")))
        shows("account-alarm", width, laptop, platform, scale) {
            press("I have one")
            type("Email", EMAIL)
            type("Password", PASSWORD)
            press("Sign in")
            see("Approve this computer on Pixel 9")
            check("waiting")
            does {
                joiner(laptop).until(JoinStep.WAITING)
                phone.look(phone.member!!)
                phone.openRequest()
            }
            see("Does Pixel 9 show the same number?")
            see("If the numbers match, Pixel 9 approves this one, and your list of devices exists since")
            check("compare")
            press("They are different")
            see("Someone may be between your devices")
            assertFalse(has("Ask again"))
            check("alarm")
        }
        does { phone.request(RequestStep.OVER) }
    }

    @Test
    fun aFullAccountAsksWhichOneGoes() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        for (name in listOf("Office PC", "Old PC")) {
            val (_, joiner) = asks(phone, name)
            does {
                phone.openRequest()
                joiner.until(JoinStep.COMPARE)
                phone.request(RequestStep.COMPARE)
                joiner.theyMatch()
                phone.approver!!.theyMatch(Decision())
                joiner.until(JoinStep.DONE)
                phone.request(RequestStep.DONE)
                phone.approver!!.close()
            }
        }
        shows("account-full", width, phone, platform, scale) {
            val (_, joiner) = asks(phone, "Laptop")
            press("Look at it")
            see("Which one does it replace?")
            assertFalse(enabled("They match"))
            check("full")
            press("Old PC")
            press("They match")
            does { joiner.theyMatch() }
            see("Laptop is in")
        }
        assertEquals(listOf("Pixel 9", "Office PC", "Laptop"), service.list?.devices?.map { it.record.name })
    }

    @Test
    fun aDesktopSaysWhatItsKeyIsFor() = world { width, scale ->
        val platform = device("Office PC", "windows")
        platform.signingKeys.with = Confirmation.PASSWORD
        platform.signingKeys.refuseMaking = SigningRefused.saidNo()
        val desktop = first(account(platform))
        shows("account-key", width, desktop, platform, scale) {
            see("Choose an approval password")
            see("nobody can reset it")
            press("Go on")
            see("Nothing was changed on this computer or in your account.")
            check("said no")
            platform.signingKeys.refuseMaking = null
            press("Go on")
            see("Save your recovery code")
        }
    }

    @Test
    fun anApprovalPasswordIsChosenAndAsked() = world { width, scale ->
        val platform = device("Office PC", "windows")
        val password = ApprovalPassword()
        platform.signingKeys.password = password
        val answers = mutableListOf<String>()
        fun ask(new: Boolean) = scope.launch { answers += runCatching { password.ask("Approve Laptop", new) }.getOrElse { (it as SigningRefused).reason.name } }
        shows("account-password", width, account(platform), platform, scale) {
            see("Create your account")
            val _ = ask(new = true)
            see("At least 10 characters.")
            check("choose")
            // Nine, though the last one has two halves.
            type("Approval password", "12345678\uD83D\uDE00")
            press("Use this one")
            see("It needs at least 10 characters.")
            type("Approval password", "correct horse")
            press("Use this one")
            see("The two are not the same.")
            type("Once more", "correct horse")
            press("Use this one")
            waitFor("the answer") { answers == listOf("correct horse") }
            val _ = ask(new = false)
            see("Type the approval password of this computer.")
            press("Go back")
            waitFor("the no") { answers.last() == "SAID_NO" }
            val _ = ask(new = false)
            press("I forgot it")
            see("Nobody can reset the approval password")
            check("forgot")
            press("Close")
            waitFor("the end of the key") { answers.last() == "GONE" }
        }
    }

    /** The list is the service's own, with the person's public recovery key in it. */
    @Test
    fun theCodeInAListOfTheService() = world { width, scale ->
        val old = account(device("Old phone"))
        does {
            old.signUp(EMAIL, PASSWORD)
            old.entering().confirmEmail("123456")
            val signer = Crypto.signingKey(ByteArray(32) { 5 })
            val stranger = DeviceRecord(signer.publicKey.toHex(), Crypto.ephemeralKey().publicKey.toHex(), "Stranger", "android")
            val entry = TrustList.first(1, Body.Start(service.accountId, SERVICE, stranger, checkNotNull(service.list).recoveryKey)).sign(signer)
            service.entries = mutableListOf(entry.toBase64Url())
            service.list = TrustList.start(entry)
        }
        val platform = device("Pixel 9")
        shows("account-false-list", width, account(platform), platform, scale) {
            press("I have one")
            type("Email", EMAIL)
            type("Password", PASSWORD)
            press("Sign in")
            press("I cannot use any of my other devices")
            type("Recovery code", checkNotNull(old.newCode))
            press("Go on")
            see("That is not the recovery code of this account, or a newer one was made since.")
            assertFalse(has("Stranger"))
            assertFalse(has("Which devices did you lose?"))
            check("refused")
        }
        assertEquals(0, platform.signingKeys.asked.size)
    }

    @Test
    fun gettingBackInWithTheCode() = world { width, scale ->
        val old = account(device("Old phone"))
        does {
            old.signUp(EMAIL, PASSWORD)
            old.entering().confirmEmail("123456")
        }
        val platform = device("Pixel 9")
        shows("account-lost", width, account(platform), platform, scale) {
            press("I have one")
            type("Email", EMAIL)
            type("Password", PASSWORD)
            press("Sign in")
            press("I cannot use any of my other devices")
            see("Type your recovery code")
            check("code")
            press("Start again…")
            see("this waits for 7 days")
            check("start again")
            press("Back")
            type("Recovery code", checkNotNull(old.newCode))
            press("Go on")
            see("Which devices did you lose?")
            press("Old phone")
            check("which")
            press("Get back in")
            see("Save your recovery code")
        }
        assertEquals(listOf("Pixel 9"), service.list?.devices?.map { it.record.name })
    }

    /** An account with a list goes after a week or by a signed entry, so this answer cannot be true. */
    @Test
    fun nothingIsForgottenBecauseTheServiceSaysThatTheAccountIsGone() {
        val world = World(dark = true)
        try {
            val phone = world.first(world.account(world.device("Pixel 9")))
            val platform = world.device("Laptop", "windows")
            val laptop = world.account(platform)
            world.does { laptop.signIn(EMAIL, PASSWORD) }
            val joiner = world.joiner(laptop)
            world.scope.launch { joiner.run() }
            world.does {
                joiner.until(JoinStep.WAITING)
                phone.look(phone.member!!)
                phone.openRequest()
                joiner.until(JoinStep.COMPARE)
                phone.request(RequestStep.COMPARE)
                phone.approver!!.theyMatch(Decision())
                joiner.theyMatch()
                eventually("the laptop to be in") { laptop.member != null }
            }
            world.service.lie = { path, answer -> if (path == "POST /v1/me/deletion") JsonObject(answer + ("deletion" to JsonNull)) else answer }
            shows("account-not-gone", 360, laptop, platform, 1f) {
                press("Account and devices")
                press("Advanced")
                press("Delete account…")
                type("Password", PASSWORD)
                press("Go on")
                press("Email me the digits")
                type("The 8 digits", "12345678")
                press("Delete the account")
                waitFor("the answer") { "POST /v1/me/deletion" in world.service.asked }
                val _ = runCatching { gone("Delete the account by email") }
            }
            var kept: String? = null
            world.does { kept = platform.secrets.get(MEMBERSHIP) }
            assertNotNull(kept, "the list and the keys of this device are deleted, and nobody signed that")
        } finally {
            world.scope.cancel()
        }
    }

    /**
     * The same on the page **Getting back in**. One device signed with the recovery code and was refused. The other
     * was in the account before, and the service does not know it any more.
     */
    @Test
    fun nothingIsForgottenOnTheWayBackInBecauseTheAccountIsSaidToBeGone() {
        for (wasIn in listOf(false, true)) {
            val world = World(dark = true)
            try {
                val service = world.service
                val old = world.account(world.device("Old phone"))
                world.does {
                    old.signUp(EMAIL, PASSWORD)
                    old.entering().confirmEmail("123456")
                }
                val platform = world.device("Pixel 9")
                val phone = world.account(platform)
                world.does { phone.signIn(EMAIL, PASSWORD) }
                if (wasIn) {
                    val joiner = world.joiner(phone)
                    world.scope.launch { joiner.run() }
                    world.does {
                        joiner.until(JoinStep.WAITING)
                        old.look(old.member!!)
                    }
                    world.lets(old, joiner, phone)
                    world.does {
                        service.unknown = true
                        val _ = runCatching { phone.look(phone.member!!) }
                        phone.signInAgain()
                        service.unknown = false
                        phone.signIn(EMAIL, PASSWORD)
                    }
                } else world.does {
                    service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
                    assertNotNull(runCatching { phone.entering().recover(checkNotNull(old.newCode), emptySet(), stopAgents = true) }.exceptionOrNull())
                    service.refuseWith = null
                }
                service.lie = { path, answer -> if (path == "POST /v1/me/deletion") JsonObject(answer + ("deletion" to JsonNull)) else answer }
                val where = if (wasIn) MEMBERSHIP else ENTERING
                var before: String? = null
                var key: String? = null
                world.does {
                    before = platform.secrets.get(where)
                    key = platform.signingKeys.load("test")?.publicKey?.toHex()
                }
                assertNotNull(before)
                assertNotNull(key)
                shows("account-not-gone-lost-$wasIn", 360, phone, platform, 1f) {
                    press("I cannot use any of my other devices")
                    press("Delete the account instead")
                    press("Email me the digits")
                    type("The 8 digits", "12345678")
                    press("Delete the account")
                    waitFor("the answer") { "POST /v1/me/deletion" in service.asked }
                    if (!wasIn) {
                        see("none of your devices signed that. So nothing was deleted on this phone.")
                        check("not gone")
                    } else gone("Delete the account by email")
                }
                world.does {
                    val after = platform.secrets.get(where)
                    if (wasIn) assertNotNull(after, "the list of this phone is deleted, and nobody signed that") else assertEquals(before, after)
                    assertEquals(key, platform.signingKeys.load("test")?.publicKey?.toHex())
                }
            } finally {
                world.scope.cancel()
            }
        }
    }

    /** Lets [other] in, which waits with [joiner], and puts the request away. */
    private fun World.lets(on: Account, joiner: Joiner, other: Account, decision: Decision = Decision()) = does {
        on.openRequest()
        joiner.until(JoinStep.COMPARE)
        on.request(RequestStep.COMPARE)
        on.approver!!.theyMatch(decision)
        joiner.theyMatch()
        eventually("it to be in") { other.member != null }
        on.request(RequestStep.DONE)
        on.approver!!.close()
    }

    /** "No code?", so the person starts again and types the digits wrongly. Then the old phone is found after all. */
    @Test
    fun noRecoveryCodeIsShownThatFitsNothing() {
        val world = World(dark = true)
        try {
            val old = world.first(world.account(world.device("Old phone")))
            val platform = world.device("Pixel 9")
            val phone = world.account(platform)
            world.does { phone.signIn(EMAIL, PASSWORD) }
            shows("account-code-of-nothing", 360, phone, platform, 1f) {
                press("I cannot use any of my other devices")
                press("Start again…")
                press("Email me the digits")
                type("The 8 digits", "87654321")
                press("Start again")
                see("That code is not right, or it ran out.")
                press("Back")
                press("Back")
                press("Ask again")
                see("Open zerohead there.")
                val joiner = world.joiner(phone)
                world.does {
                    joiner.until(JoinStep.WAITING)
                    old.look(old.member!!)
                }
                world.lets(old, joiner, phone)
                waitFor("the next page") { has("Save your recovery code") || has("Install zerohead on a computer next") }
                assertFalse(has("Save your recovery code"), "it shows the code of the list that never began")
            }
        } finally {
            world.scope.cancel()
        }
    }

    /** The first list was sent, its answer was lost, and then the session ended. */
    @Test
    fun anUnfinishedSignInGoesOnWithTheNextOne() = world { width, scale ->
        // The page goes by the real clock.
        service.now = { Clock.System.now().toEpochMilliseconds() }
        val platform = device("Pixel 9")
        val phone = account(platform)
        does {
            phone.signUp(EMAIL, PASSWORD)
            service.lose = "POST /v1/trust/start"
            phone.entering().confirmEmail("123456")
            service.unknown = true
            service.sessions.clear()
            phone.entering().begin()
        }
        shows("account-unfinished", width, phone, platform, scale) {
            see("What was begun on this phone is kept.")
            check("failed")
            picture("account-unfinished-failed-$width-x$scale")
            press("Sign in again")
            see("Signing in as $EMAIL is not finished on this phone.")
            check("welcome")
            picture("account-unfinished-welcome-$width-x$scale")
            press("Give it up")
            see("this phone can no longer use that")
            check("give up")
            press("Go back")
            service.unknown = false
            type("Password", PASSWORD)
            press("Sign in")
            see("Install zerohead on a computer next")
            // Nobody saw the code that was made then.
            see("You have not saved your recovery code.")
        }
        assertEquals(1, service.list?.size)
    }

    @Test
    fun aListThatCannotBeStoppedKeepsThePersonSignedIn() = world { width, scale ->
        first(account(device("Pixel 9")))
        val platform = device("Laptop", "windows")
        val laptop = account(platform)
        does {
            laptop.signIn(EMAIL, PASSWORD)
            laptop.entering().restart("12345678")
            laptop.entering().takeCode()
            laptop.entering().codeShown(kept = true)
        }
        service.block = "DELETE /v1/trust/restart"
        shows("account-not-signed-out", width, laptop, platform, scale) {
            see("Your new list begins on")
            check("waiting")
            press("Sign out")
            see("Not signed out")
            see("could not be stopped, so nothing was signed out or deleted")
            check("not signed out")
            picture("account-not-signed-out-sheet-$width-x$scale")
            press("Close")
            service.block = null
            press("Sign out")
            see("Create your account")
        }
        assertEquals(null, service.restart)
    }

    /** What was signed and refused is in the list all the same. */
    @Test
    fun whatTurnsUpIsSaid() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        val (_, joiner) = asks(phone, "Laptop")
        fun refusedOnce(work: suspend () -> Unit): List<String> {
            var signed = emptyList<String>()
            service.lie = { path, answer ->
                if (path == "POST /v1/trust/check") service.refuseWith = "somehow"
                if (path.endsWith("/approve") || path == "POST /v1/trust/entries") signed = phone.member!!.state.value.saved.sent?.entries.orEmpty()
                answer
            }
            does(work)
            service.lie = null
            service.refuseWith = null
            return signed
        }
        val device = refusedOnce {
            phone.openRequest()
            joiner.until(JoinStep.COMPARE)
            phone.request(RequestStep.COMPARE)
            joiner.theyMatch()
            phone.approver!!.theyMatch(Decision())
            eventually("the answer") { phone.approver!!.state.value?.words != null }
            phone.approver!!.refuse()
            phone.approver!!.close()
        }
        does {
            service.force(device.single().fromBase64Url(), "Laptop")
            phone.member!!.sync()
        }
        val code = refusedOnce { val _ = runCatching { phone.member!!.newRecoveryCode() } }
        does {
            service.put(code.single().fromBase64Url())
            phone.member!!.sync()
        }
        shows("account-turned-up", width, phone, platform, scale) {
            see("Laptop is in your account now, although it was not let in here.")
            check("device")
            picture("account-turned-up-device-$width-x$scale")
            press("Look at my devices")
            see("Devices, 2 of 3")
            press("Back")
            see("A new recovery code counts now")
            check("code")
            press("Make one now")
            see("Save your recovery code")
        }
    }

    /** A first try left the agents of the old PC at work and was refused. The next one should stop them, and cannot. */
    @Test
    fun whatTheFirstTryDoesIsOnThePageBeforeItGoesOut() = world { width, scale ->
        service.now = { Clock.System.now().toEpochMilliseconds() }
        val old = account(device("Old PC", "windows", StandInBeside("server-a", "Old PC", service)))
        var code = ""
        does {
            old.signUp(EMAIL, PASSWORD)
            old.entering().confirmEmail("123456")
            code = checkNotNull(old.newCode)
            val _ = old.addThisComputer()
        }
        val lost = setOf(old.member!!.state.value.saved.keyId)
        val platform = device("Laptop", "windows")
        val laptop = account(platform)
        does {
            laptop.signIn(EMAIL, PASSWORD)
            service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
            assertNotNull(runCatching { laptop.entering().recover(code, lost, stopAgents = false) }.exceptionOrNull())
            service.lie = null
            service.refuseWith = null
        }
        shows("account-lost-before", width, laptop, platform, scale) {
            press("I cannot use any of my other devices")
            type("Recovery code", code)
            press("Go on")
            see("Which devices did you lose?")
            assertFalse(ticked("Old PC"))
            press("Get back in")
            see("Your last try was signed already")
            see("takes Old PC out of your account and leaves the agents on the lost computers at work.")
            see("To stop those agents, remove zerohead on that computer, or switch it off.")
            assertTrue(ticked("Old PC"))
            assertTrue(ticked("Their computers are gone as well"))
            assertFalse(ticked("If one comes online again, its agents should stop"))
            assertEquals(listOf("Old PC"), service.list!!.devices.map { it.record.name })
            picture("account-lost-before-said-$width-x$scale")
            check("said")
            press("Get back in")
            // The code of that try was made before the app was opened again, so nobody has it and a new one is asked for.
            see("You have not saved your recovery code.")
            press("Make one now")
            see("Save your recovery code")
        }
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
        assertEquals(listOf(false), service.list!!.removedHosts.values.toList())
    }

    /** Whoever has the lost phone lets another one in between the first try and the last entry. */
    @Test
    fun whatALostDeviceLetInIsSaid() = world { width, scale ->
        service.now = { Clock.System.now().toEpochMilliseconds() }
        val theirs = device("Pixel 9")
        val phone = account(theirs)
        var code = ""
        does {
            phone.signUp(EMAIL, PASSWORD)
            phone.entering().confirmEmail("123456")
            code = checkNotNull(phone.newCode)
        }
        val lost = phone.member!!.state.value.saved.keyId
        val platform = device("Laptop", "windows")
        val laptop = account(platform)
        does {
            val key = checkNotNull(theirs.signingKeys.load("test"))
            laptop.signIn(EMAIL, PASSWORD)
            service.lie = { path, answer -> answer.also { if (path == "POST /v1/trust/check") service.refuseWith = "somehow" } }
            assertNotNull(runCatching { laptop.entering().recover(code, emptySet(), stopAgents = true) }.exceptionOrNull())
            service.refuseWith = null
            val other = DeviceRecord(Crypto.ephemeralKey().publicKey.toHex(), Crypto.ephemeralKey().publicKey.toHex(), "Cellar", "linux")
            service.lie = { path, answer ->
                if (path == "POST /v1/trust/recover") runBlocking {
                    val entry = checkNotNull(service.list).next(lost, 1, Body.Device(other, true)).sign(key)
                    service.list = checkNotNull(service.list).add(entry)
                    service.entries += entry.toBase64Url()
                }
                answer
            }
        }
        shows("account-lost-let-in", width, laptop, platform, scale) {
            press("I cannot use any of my other devices")
            type("Recovery code", code)
            press("Go on")
            press("Pixel 9")
            press("Get back in")
            see("While you were getting back in, a device that you lost let in Cellar. That was taken out of your account again.")
            picture("account-lost-let-in-said-$width-x$scale")
            check("said")
            press("I have read it")
            gone("While you were getting back in")
            see("You have not saved your recovery code.")
        }
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
    }

    /** An app is set up again on the same computer. The other computer of the one before stays, by its name. */
    @Test
    fun computersThatStayAreNamed() = world { width, scale ->
        val platform = device("Pixel 9")
        val phone = first(account(platform))
        val pc = StandInBeside("server-b", "PC B", service)
        val (old, joiner) = asks(phone, "Old app", pc)
        lets(phone, joiner, old, Decision(mayApprove = true))
        does {
            old.member!!.sync()
            val _ = old.addThisComputer()
            val key = Crypto.ephemeralKey().publicKey
            val second = service.register("Workshop", key.toBase64Url(), "server-c").also { it.waiting = true }
            val self = old.member!!.state.value.saved.keyId
            old.member!!.change("Add") { list -> if (list.host(second.id) == null) listOf(Body.Host(HostRecord("server-c", key.toHex(), second.id, 1, "Workshop", "linux", self))) else emptyList() }
            phone.member!!.sync()
        }
        val (new, again) = asks(phone, "New app", pc)
        shows("account-stay", width, phone, platform, scale) {
            press("Look at it")
            see("New sign-in: New app, Windows")
            see("It takes the place of Old app, which is on the same computer.")
            see("Old app also set up Workshop. It stays in your account, and the agents there go on.")
            check("stay")
            press("They match")
            does { again.theyMatch() }
            see("New app is in")
        }
        does { eventually("the new app to be in") { new.member != null } }
        assertEquals(setOf("PC B", "Workshop"), service.list!!.hosts.map { it.record.name }.toSet())
        assertEquals(setOf("Pixel 9", "New app"), service.list!!.devices.map { it.record.name }.toSet())
    }

    /** Whoever has the lost device lets others in while the person looks at the page. */
    @Test
    fun whatIsNewIsMarkedBeforeAnythingIsSigned() = world { width, scale ->
        val theirs = device("Pixel 9")
        val phone = first(account(theirs))
        val code = checkNotNull(phone.member).let { var made = ""; does { made = it.newRecoveryCode().words }; made }
        val (tablet, joiner) = asks(phone, "Tablet")
        lets(phone, joiner, tablet, Decision(mayApprove = true))

        // On the page that removes a device.
        shows("account-remove-changed", width, phone, theirs, scale) {
            press("Account and devices")
            see("Devices, 2 of 3")
            press("Remove")
            see("Remove Tablet?")
            val (attic, next) = asks(tablet, "Attic")
            lets(tablet, next, attic)
            press("Remove")
            see("What is new is marked.")
            see("New since you opened this")
            check("changed")
        }
        assertEquals(3, service.list!!.devices.size)

        // On the page where the recovery code asks what was lost.
        val platform = device("Laptop", "windows")
        val laptop = account(platform)
        does { laptop.signIn(EMAIL, PASSWORD) }
        shows("account-lost-changed", width, laptop, platform, scale) {
            press("I cannot use any of my other devices")
            type("Recovery code", code)
            press("Go on")
            see("Which devices did you lose?")
            assertFalse(has("new since you looked"))
            // This laptop's own request waits, so the lost phone puts one in with an entry of its own.
            does {
                val other = DeviceRecord(Crypto.ephemeralKey().publicKey.toHex(), Crypto.ephemeralKey().publicKey.toHex(), "Cellar", "linux")
                service.put(checkNotNull(service.list).next(phone.member!!.state.value.saved.keyId, 1, Body.Device(other, true)).sign(checkNotNull(theirs.signingKeys.load("test"))))
            }
            press("Tablet")
            press("Get back in")
            see("What is new is marked.")
            see("new since you looked")
            check("lost")
            assertEquals(4, service.list!!.devices.size)
            for (name in listOf("Pixel 9", "Attic", "Cellar")) press(name)
            press("Get back in")
            see("Save your recovery code")
        }
        assertEquals(listOf("Laptop"), service.list!!.devices.map { it.record.name })
    }

    private val sends = ANSWERS + ("push.subscribe" to """{"live":true}""")

    /** With two computers, a notification says which one it is from, and a press opens that one. */
    @Test
    fun aPressedNotificationOpensTheComputerItIsFrom() {
        val world = World(dark = true)
        try {
            with(world) {
                val notifications = MemoryNotifications()
                val platform = device("Pixel 9", notifications = notifications)
                val phone = first(account(platform))
                lateinit var studio: StandInHost
                lateinit var attic: StandInHost
                does {
                    studio = computers.add(phone.member!!, "Studio Mac", sends)
                    attic = computers.add(phone.member!!, "Attic PC", sends)
                    // Both have notifications on, from the time when all shared one secret.
                    platform.secrets.set("push", """{"auth":"${ByteArray(16).toBase64Url()}","computers":["${studio.id}","${attic.id}"]}""")
                    phone.openComputer(studio.id)
                }
                fun open() = (phone.stage as? Stage.Open)?.computer?.id
                shows("notification-computer", 360, phone, platform, 1f) {
                    see("need you")
                    // The one that is not open gets its own secret too.
                    waitFor("the other computer to be told") { attic.opened.any { it.params("push.subscribe").isNotEmpty() } }
                    does {
                        val inbox = checkNotNull(phone.notifications)
                        withTimeout(10.seconds) { while (inbox.sharing().isNotEmpty()) delay(10.milliseconds) }
                        val auth = attic.opened.flatMap { it.params("push.subscribe") }.last().getValue("subscription").jsonObject.getValue("keys").jsonObject.word("auth")!!
                        val notice = checkNotNull(inbox.open(sealWebPush("""{"notification":{"title":"Question","body":"Which colour?","navigate":"/tasks/t2"}}""", notifications.key.loadOrCreate().publicKey, auth.fromBase64Url())))
                        assertEquals(attic.id to "Attic PC", notice.computer to notice.from)
                        notifications.pressed.value = Pressed(notice.path, notice.company, notice.computer)
                    }
                    see("Nordic is cheapest")
                    assertEquals(attic.id, open())
                    waitFor("the press to be done") { notifications.pressed.value == null }
                    assertTrue(studio.opened.all { it.params("tasks.get").isEmpty() })

                    // One that is gone from the account opens nothing.
                    notifications.pressed.value = Pressed("/tasks/t2", computer = "computer-gone")
                    see("no longer in your account")
                    assertEquals(attic.id, open())
                }
                // It starts the app too, although another computer was open last.
                notifications.pressed.value = Pressed("/tasks/t2", computer = studio.id)
                val again = account(platform)
                val before = attic.opened.size
                does { again.start() }
                assertEquals(studio.id, assertIs<Stage.Open>(again.stage).computer.id)
                assertEquals(before, attic.opened.size)
            }
        } finally {
            world.scope.cancel()
        }
    }

    /** The name at the top of a phone has every computer with its companies, and one press opens both. */
    @Test
    fun aPhoneOpensACompanyOnAnotherComputer() {
        val world = World(dark = true)
        try {
            with(world) {
                val platform = device("Pixel 9")
                val phone = first(account(platform))
                does {
                    val studio = computers.add(phone.member!!, "Studio Mac", ANSWERS)
                    computers.add(phone.member!!, "Attic PC", ANSWERS + ("companies.list" to """{"companies":[{"id":"c1","name":"Night shift"},{"id":"c2","name":"Bakery"}]}"""))
                    phone.openComputer(studio.id)
                }
                shows("switcher", 360, phone, platform, 1f) {
                    see("need you")
                    press("Switch company or computer, now Acme Robotics on Studio Mac")
                    see("Bakery on Attic PC")
                    picture("switcher-open-360")
                    press("Bakery on Attic PC")
                    see("Switch company or computer, now Bakery on Attic PC")
                    assertTrue("Night shift" in platform.settings.get("zerohead.known_companies").orEmpty())
                    does { phone.signOut() }
                    assertNull(platform.settings.get("zerohead.known_companies"))
                }
            }
        } finally {
            world.scope.cancel()
        }
    }
}
