package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.Design
import app.zerohead.mobile.theme.ThemeChoice
import app.zerohead.mobile.theme.ViewChoice
import app.zerohead.mobile.theme.Zh

/** Design, theme and the view the app opens with (`ThemeCard`). It needs no computer. */
@Composable
fun AppearanceCard(appearance: Appearance, views: Boolean = true) = SettingsCard("Appearance", Lucide.Contrast) {
    // All three as wide as each other.
    val same = Modifier.widthIn(min = 160.dp)
    val classic = appearance.design == Design.CLASSIC
    SettingRow("Design", if (classic) "Classic" else "Alpine") {
        Button("Switch to ${if (classic) "Alpine" else "Classic"}", same, icon = Lucide.Mountain) { appearance.chooseDesign(if (classic) Design.ALPINE else Design.CLASSIC) }
    }
    val dark = Zh.look.dark
    val follows = appearance.theme == ThemeChoice.SYSTEM
    SettingRow("Theme", (if (follows) "System · " else "") + if (dark) "Dark" else "Light") {
        Button("Use ${if (dark) "light" else "dark"} theme", same, icon = if (dark) Lucide.Sun else Lucide.Moon) {
            appearance.chooseTheme(if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK)
        }
    }
    // The same choice as the switch at the top of the app. It changes the start, not this screen.
    val chats = appearance.view == ViewChoice.CHATS
    if (views) SettingRow("zerohead opens with", if (chats) "Chats" else "Workspace") {
        Button("Open with ${if (chats) "Workspace" else "Chats"}", same, icon = if (chats) Lucide.PanelLeft else Lucide.MessagesSquare) {
            appearance.chooseView(if (chats) ViewChoice.WORKSPACE else ViewChoice.CHATS)
        }
    }
    Beside {
        Note("Kept on this phone only.")
        Check("Follow system", follows, { appearance.chooseTheme(if (it) ThemeChoice.SYSTEM else if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT) })
    }
}
