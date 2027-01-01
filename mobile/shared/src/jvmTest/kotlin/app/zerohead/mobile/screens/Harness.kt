@file:OptIn(ExperimentalTestApi::class)

package app.zerohead.mobile.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.zerohead.mobile.MemoryNotifications
import app.zerohead.mobile.MemoryPlatform
import app.zerohead.mobile.character.CharacterStage
import app.zerohead.mobile.connect.ChannelClosed
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.ConnectDevice
import app.zerohead.mobile.connect.MessageChannel
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.contract.refusal
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.shell.Shell
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.ZeroheadTheme
import app.zerohead.mobile.theme.Zh
import io.ktor.client.engine.mock.MockEngine
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The two looks a screen is drawn in. */
enum class TestLook(val dark: Boolean) {
    DARK(true), LIGHT(false);

    val file: String get() = name.lowercase()
}

/**
 * Answers every request from a table and remembers what was asked for. An answer that starts with "!" is
 * the computer's no in these words, "!!internal" an error with that code, and "?" is one that never comes. `<id>` in an answer is the `id` that was sent.
 */
class TableComputer(answers: Map<String, String>) : MessageChannel {
    /** Can be changed while the screen is open, followed by an event with [say]. */
    val answers = java.util.concurrent.ConcurrentHashMap(answers)
    private val asked = CopyOnWriteArrayList<JsonObject>()
    private val out = Channel<String>(Channel.UNLIMITED)

    /** What a real computer would have refused. A screen may not show it, so [openApp] looks here. */
    val refused = CopyOnWriteArrayList<String>()

    override suspend fun send(text: String) = answer(text, out)

    private suspend fun answer(text: String, out: Channel<String>) {
        val request = Json.parseToJsonElement(text).jsonObject
        asked += request
        val method = request.getValue("method").jsonPrimitive.content
        val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
        onAsk?.invoke(method)
        // "agents.list archived=true" is only for a request with that.
        val answer = answers.entries.firstOrNull { (key, _) ->
            key.startsWith("$method ") && key.substringAfter(' ').split('=').let { (name, value) -> (params[name] as? JsonPrimitive)?.content == value }
        }?.value ?: answers[method]
        if (answer == "?") return
        val wrong = refusal(method, params)
        if (wrong != null) refused += wrong
        out.send(
            if (wrong != null) """{"id":${request["id"]},"ok":false,"error":{"code":"invalid","message":${JsonPrimitive("bad params: $wrong")}}}"""
            else if (answer?.startsWith("!!") == true) """{"id":${request["id"]},"ok":false,"error":{"code":"${answer.drop(2)}","message":"It broke."}}"""
            else if (answer?.startsWith("!") == true) """{"id":${request["id"]},"ok":false,"error":{"code":"conflict","message":${JsonPrimitive(answer.drop(1))}}}"""
            else if (answer != null) """{"id":${request["id"]},"ok":true,"result":${answer.replace("<id>", (params["id"] as? JsonPrimitive)?.content.orEmpty())}}"""
            else """{"id":${request["id"]},"ok":false,"error":{"code":"not_found","message":"No answer for $method."}}""",
        )
    }

    override suspend fun receive(onMessage: suspend (String) -> Unit): ChannelClosed {
        for (text in out) onMessage(text)
        awaitCancellation()
    }

    override suspend fun close() = Unit

    private val others = CopyOnWriteArrayList<Channel<String>>()

    /** Called with every method that is asked for, before its answer is looked up. */
    @Volatile var onAsk: ((String) -> Unit)? = null

    @Volatile private var off = false

    /** One more connection to the same computer, as the desktop app has for its notices. */
    fun again(): MessageChannel = if (off) throw ChannelClosed(ChannelClosed.NOT_RUNNING) else object : MessageChannel {
        private val mine = Channel<String>(Channel.UNLIMITED).also(others::add)
        override suspend fun send(text: String) = answer(text, mine)
        override suspend fun receive(onMessage: suspend (String) -> Unit): ChannelClosed {
            for (text in mine) onMessage(text)
            return ChannelClosed(ChannelClosed.DROPPED)
        }
        override suspend fun close() = Unit
    }

    /** zerohead stops. Every connection made with [again] ends, and there is no other until [start]. */
    fun stop() {
        off = true
        others.toList().also { others.clear() }.forEach { it.close() }
    }

    fun start() {
        off = false
    }

    /** Something that happens on the computer by itself. */
    fun event(name: String, data: String = "{}", company: String = "c1") {
        for (to in others + out) to.trySend("""{"event":"$name","company_id":"$company","seq":1,"data":$data}""")
    }

    /** What was sent with every call of a method, in order. */
    fun params(method: String): List<JsonObject> = asked.filter { it.getValue("method").jsonPrimitive.content == method }.map { it["params"] as? JsonObject ?: JsonObject(emptyMap()) }
}

fun JsonObject.word(name: String): String? = this[name]?.jsonPrimitive?.content

/** A phone in a test: what stands on it, presses, pictures and checks. */
class TestPhone(val ui: DesktopComposeUiTest, val computer: TableComputer, private val density: Float, private val width: Int,
                /** The smallest thing to press, in dp. */ private val finger: Int = 44) {
    /** Ends the name of every picture, for a test that runs in several looks. */
    var look = ""
    private val pictures = System.getenv("ZEROHEAD_SCREENSHOTS")?.let(::File)

    private fun all(matcher: SemanticsMatcher) = ui.onAllNodes(matcher, useUnmergedTree = false)

    private fun named(name: String) = hasText(name) or hasContentDescription(name)

    fun has(text: String): Boolean = all(hasText(text, substring = true) or hasContentDescription(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    fun see(text: String) = waitFor("“$text” on the screen") { has(text) }

    /** Scrolls the list on the screen to [text], which may not be there before. */
    fun scrollTo(text: String, exact: Boolean = false) {
        val list = all(hasScrollToNodeAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
        ui.waitUntil("“$text” in the list", 10_000) {
            try {
                list.performScrollToNode(hasText(text, substring = !exact))
                true
            } catch (_: AssertionError) {
                false
            }
        }
    }

    fun gone(text: String) = waitFor("“$text” gone from the screen") { !has(text) }

    /** When it never comes, the failure says what is on the screen instead. */
    fun waitFor(what: String, test: () -> Boolean) {
        try {
            ui.waitUntil(what, 10_000, test)
        } catch (error: ComposeTimeoutException) {
            val there = ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().map { root -> said(root).filter { it.isNotBlank() }.joinToString(" | ").take(700) }
            throw AssertionError("$what never came. On the screen: ${there.joinToString(" /// ")}", error)
        }
    }

    private fun said(node: SemanticsNode): List<String> = listOf(words(node)) + node.children.flatMap(::said)

    /** The last thing pressable with exactly this name, which is the one on top. */
    fun button(name: String): SemanticsNodeInteraction {
        val matcher = named(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)
        waitFor("“$name” to press") { all(matcher).fetchSemanticsNodes().isNotEmpty() }
        return all(matcher).let { it[it.fetchSemanticsNodes().lastIndex] }
    }

    fun enabled(name: String): Boolean = SemanticsProperties.Disabled !in button(name).fetchSemanticsNode().config

    /** As a screen reader presses it: on the main thread, which the test's own mouse is not on. */
    fun press(name: String) {
        check(enabled(name)) { "“$name” cannot be pressed" }
        button(name).performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    /** The first one of several with this name, such as the one of the first row that has it. */
    fun pressFirst(name: String) {
        button(name)
        all(named(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        ui.waitForIdle()
    }

    /** Where the phone's swipe back arrives. */
    var backs: NavigationEventDispatcher? = null

    fun main(does: () -> Unit) = ui.runOnUiThread(does)

    /** How many things have exactly this name, and where the first one starts from the left, in dp. */
    fun count(name: String): Int = all(named(name)).fetchSemanticsNodes().size

    fun left(name: String): Float = all(named(name)).onFirst().fetchSemanticsNode().positionInRoot.x / density

    /** Where the first thing with exactly this name starts from the top, in dp. */
    fun top(name: String): Float = all(named(name)).onFirst().fetchSemanticsNode().positionInRoot.y / density

    /** Whether there is something to press with this name, a line of a list too. */
    fun presses(name: String): Boolean = all(named(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).fetchSemanticsNodes().isNotEmpty()

    /** Whether the choice with this name is ticked. */
    fun ticked(name: String): Boolean = button(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On

    fun type(field: String, text: String) {
        waitFor("“$field” to type in") { all(hasContentDescription(field) and SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).fetchSemanticsNodes().isNotEmpty() }
        val node = all(hasContentDescription(field) and SemanticsMatcher.keyIsDefined(SemanticsActions.SetText)).onFirst()
        node.performSemanticsAction(SemanticsActions.SetText) { val _ = it(androidx.compose.ui.text.AnnotatedString(text)) }
        ui.waitForIdle()
    }

    /** Waits until [method] was called and gives what was sent. It was sent only once. */
    fun sent(method: String): JsonObject {
        waitFor("$method to be sent") { computer.params(method).isNotEmpty() }
        ui.waitForIdle()
        return computer.params(method).single()
    }

    /** Everything on the screen as a picture, dialogs too, when `ZEROHEAD_SCREENSHOTS=/some/folder` is set. */
    fun picture(name: String) {
        val name = name + look
        ui.waitForIdle()
        val folder = pictures ?: return
        folder.mkdirs()
        ImageIO.write(ui.captureToImage().toAwtImage(), "png", folder.resolve("$name.png"))
    }

    /**
     * What every screen has to be: nothing wider than the phone, nothing to press that is smaller than
     * 44 dp or has no name, and no words cut where they were not meant to be.
     */
    fun check(name: String) {
        ui.waitForIdle()
        val wrong = mutableListOf<String>()
        val roots = ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes()
        for (root in roots) visit(root, false, wrong)
        for (root in ui.onAllNodes(isRoot()).fetchSemanticsNodes()) presses(root, wrong)
        assertEquals(emptyList(), wrong.distinct(), name)
    }

    private fun words(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)).joinToString(" ")

    private fun visit(node: SemanticsNode, sideways: Boolean, wrong: MutableList<String>) {
        val scrolls = sideways || SemanticsProperties.HorizontalScrollAxisRange in node.config
        val screen = width * density
        val box = node.positionInRoot
        if (!scrolls && node.size.width > 0 && (box.x < -1 || box.x + node.size.width > screen + 1)) {
            wrong += "“${words(node)}” reaches from ${box.x / density} to ${(box.x + node.size.width) / density} of $width dp"
        }
        val laid = mutableListOf<TextLayoutResult>()
        val _ = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(laid)
        for (text in laid) {
            if (SemanticsProperties.EditableText in node.config) continue
            val whole = text.layoutInput.maxLines == Int.MAX_VALUE
            if (whole && (text.didOverflowHeight || text.didOverflowWidth)) wrong += "“${words(node)}” is cut"
            val said = text.layoutInput.text
            for (line in 0..<text.lineCount - 1) {
                val end = text.getLineEnd(line)
                if (end in 1..<said.length && said[end - 1].isLetter() && said[end].isLetter()) wrong += "“${words(node)}” is broken inside a word"
            }
            if (!scrolls && node.boundsInRoot.width > 0 && node.boundsInRoot.width < node.size.width - 1) wrong += "“${words(node)}” is cut at its side"
        }
        node.children.forEach { visit(it, scrolls, wrong) }
    }

    private fun presses(node: SemanticsNode, wrong: MutableList<String>) {
        // A link among words is as high as its line, and its paragraph says its words.
        if (SemanticsActions.OnClick in node.config && node.config.none { it.key.name == "LinkTestMarker" }) {
            val least = finger * density - 1
            if (node.size.width < least || node.size.height < least) wrong += "“${words(node)}” is ${node.size.width / density} by ${node.size.height / density} dp"
            if (words(node).isBlank()) wrong += "something to press at ${node.positionInRoot} has no name"
        }
        node.children.forEach { presses(it, wrong) }
    }
}

/**
 * Draws [content] on a phone of [width] by [height] dp. The density is 2, so a picture has two pixels
 * for each dp.
 */
fun onPhone(
    look: TestLook = TestLook.DARK,
    width: Int = 390,
    height: Int = 844,
    fontScale: Float = 1f,
    density: Float = 2f,
    computer: TableComputer = TableComputer(emptyMap()),
    content: @Composable () -> Unit,
    test: TestPhone.() -> Unit,
) = runDesktopComposeUiTest((width * density).toInt(), (height * density).toInt()) {
    val phone = TestPhone(this, computer, density, width)
    setContent {
        phone.backs = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) { content() }
    }
    phone.test()
}

/** The theme of a [look] with the page behind [content], for a part or a screen by itself. */
@Composable
fun Themed(look: TestLook, content: @Composable () -> Unit) = ZeroheadTheme(look.dark) {
    // The furs are painted at once, so that every picture has them.
    CharacterStage(Dispatchers.Unconfined) { Box(Modifier.fillMaxSize().background(Zh.colors.page)) { content() } }
}

/** The whole app behind an open computer that answers from [answers]. */
fun openApp(
    answers: Map<String, String> = ANSWERS,
    look: TestLook = TestLook.DARK,
    width: Int = 390,
    height: Int = 844,
    fontScale: Float = 1f,
    paired: Boolean = false,
    still: Boolean = false,
    chosen: Map<String, String> = emptyMap(),
    notifications: MemoryNotifications? = null,
    service: MockEngine? = null,
    density: Float = 2f,
    test: TestPhone.() -> Unit,
) {
    val computer = TableComputer(answers)
    val scope = CoroutineScope(Dispatchers.Swing + Job())
    val rpc = RpcClient { computer }
    rpc.start(scope)
    val signIn = SignIn("token", device = ConnectDevice("d1", "Test phone", "key"), computer = ConnectComputer("k", "Studio Mac"), email = "jo@acme.example".takeIf { !paired })
    val settings = chosen + mapOf("zerohead.theme" to if (look.dark) "dark" else "light")
    val platform = MemoryPlatform(chosen = settings, notifications = notifications, service = service)
    val appearance = Appearance(platform.settings)
    val phone = Phone(Account(platform, scope), Stage.Open(signIn, signIn.computer!!, Computer(rpc)), platform.appVersion, appearance, platform)
    try {
        onPhone(look, width, height, fontScale, density = density, computer = computer, content = {
            ZeroheadTheme(appearance.dark(look.dark), appearance.look, still) {
                CharacterStage(Dispatchers.Unconfined) { Box(Modifier.fillMaxSize().background(Zh.colors.page)) { Shell(phone) } }
            }
        }, test = test)
        assertEquals(emptyList(), computer.refused.distinct(), "the computer refuses these")
    } finally {
        scope.cancel()
    }
}

/** Draws a screen in both looks for its pictures, and checks it at both widths and at large letters. */
fun everyLook(name: String, answers: Map<String, String> = ANSWERS, height: Int = 844, open: TestPhone.() -> Unit) {
    for (look in TestLook.entries) openApp(answers, look, height = height) {
        open()
        picture("$name-${look.file}")
    }
    for (width in listOf(360, 412)) for (scale in listOf(1f, 1.6f)) openApp(answers, if (width == 360) TestLook.DARK else TestLook.LIGHT, width, height, scale) {
        open()
        picture("$name-$width-x$scale")
        check("$name at $width dp, letters × $scale")
    }
    // Draw the shared mobile layout afresh at each size. These have no system bars or native sheets.
    if (System.getProperty("zerohead.storePictures").toBoolean()) for (look in TestLook.entries) {
        openApp(answers, look, width = 440, height = 956, density = 3f) {
            open()
            picture("iphone-$name-${look.file}")
        }
        openApp(answers, look, width = 1032, height = 1376, density = 2f) {
            open()
            picture("ipad-$name-${look.file}")
        }
    }
}
