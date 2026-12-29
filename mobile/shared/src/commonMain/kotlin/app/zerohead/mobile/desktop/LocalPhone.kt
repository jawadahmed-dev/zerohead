package app.zerohead.mobile.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.zerohead.mobile.connect.ConnectComputer
import app.zerohead.mobile.connect.SignIn
import app.zerohead.mobile.data.Account
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.Stage
import app.zerohead.mobile.platform.Platform
import app.zerohead.mobile.rpc.RpcClient
import app.zerohead.mobile.rpc.start
import app.zerohead.mobile.shell.Phone
import app.zerohead.mobile.theme.Appearance

/**
 * The screens work with a [Phone], which knows who is signed in on it. For a [Place] nobody is: the
 * place opens its own connection, and the account here is never started. Everything that pretends so
 * is in this file.
 */
@Composable
internal fun rememberLocalPhone(platform: Platform, place: Place, appearance: Appearance): Phone {
    val scope = rememberCoroutineScope()
    val phone = remember(platform, place) {
        val computer = ConnectComputer(place.id, place.name)
        Phone(Account(platform, scope), Stage.Open(SignIn(token = "", computer = computer), computer, Computer(RpcClient { place.open() })), platform.appVersion, appearance, platform)
    }
    DisposableEffect(phone) {
        val connection = phone.computer.rpc.start(scope)
        onDispose { connection.cancel() }
    }
    return phone
}
