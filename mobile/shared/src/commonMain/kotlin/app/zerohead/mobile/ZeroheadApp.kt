package app.zerohead.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zerohead.mobile.character.CharacterStage
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.parts.Failed
import app.zerohead.mobile.parts.Loading
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.platform.SystemBars
import app.zerohead.mobile.platform.rememberStill
import app.zerohead.mobile.screens.account.AccountLayer
import app.zerohead.mobile.screens.account.EnterScreens
import app.zerohead.mobile.screens.account.WelcomeScreen
import app.zerohead.mobile.screens.account.YourComputersScreen
import app.zerohead.mobile.screens.start.ComputersScreen
import app.zerohead.mobile.screens.tasks.TaskSeen
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.shell.Shell
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.ZeroheadTheme
import app.zerohead.mobile.theme.Zh
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The whole app. Each phone's own project only makes its [Platform] and shows this. [paintOn] is for tests. */
@Composable
fun ZeroheadApp(platform: Platform, paintOn: CoroutineDispatcher = Dispatchers.Default) {
    val scope = rememberCoroutineScope()
    ZeroheadApp(platform, remember(platform) { Account(platform, scope) }, paintOn)
}

/** [account] is made by the caller, which has a scope that lives as long as the app's window. */
@Composable
fun ZeroheadApp(platform: Platform, account: Account, paintOn: CoroutineDispatcher = Dispatchers.Default) {
    val scope = rememberCoroutineScope()
    val appearance = remember(platform) { Appearance(platform.settings) }
    LaunchedEffect(account) { account.start() }
    val stage = account.stage
    // Another computer is another one of these: nothing of the one before stays.
    val phone = remember((stage as? Stage.Open)?.api) { (stage as? Stage.Open)?.let { Phone(account, it, platform.appVersion, appearance, platform) } }
    val dark = appearance.dark(isSystemInDarkTheme())
    ZeroheadTheme(dark, appearance.look, rememberStill()) {
        SystemBars(topDark = dark, bottomDark = dark, page = Zh.colors.page)
        CharacterStage(paintOn) {
            Box(Modifier.fillMaxSize().background(Zh.colors.page)) {
                AccountLayer(account, platform) {
                    when (stage) {
                        Stage.Starting -> Loading("Opening zerohead…", Modifier.safeDrawingPadding().align(Alignment.Center))
                        is Stage.Failed -> Failed(stage.message, modifier = Modifier.safeDrawingPadding().padding(16.dp)) { scope.launch { account.start() } }
                        Stage.SignedOut -> {
                            LaunchedEffect(Unit) { platform.settings.set(TaskSeen.NAME, null) }
                            WelcomeScreen(account, platform)
                        }
                        is Stage.Entering -> EnterScreens(account, platform, stage.entering)
                        is Stage.Home -> YourComputersScreen(account, platform, stage.member)
                        is Stage.Computers -> ComputersScreen(account, stage)
                        is Stage.Open -> if (phone != null) key(phone) { Shell(phone) }
                    }
                }
            }
        }
    }
}
