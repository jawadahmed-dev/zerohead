package app.zerohead.mobile.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Choice
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.LookChoice
import app.zerohead.mobile.theme.ThemeChoice
import app.zerohead.mobile.theme.Zh

/** The look, and light or dark (`ThemeCard`). It needs no computer. */
@Composable
fun AppearanceCard(appearance: Appearance) = SettingsCard("Appearance", Lucide.Contrast) {
    Column(Modifier.selectableGroup()) {
        for (look in LookChoice.entries) Choice(look.label, look.says, appearance.look == look) { appearance.chooseLook(look) }
    }
    val dark = Zh.look.dark
    val follows = appearance.theme == ThemeChoice.SYSTEM
    SettingRow("Theme", (if (follows) "System · " else "") + if (dark) "Dark" else "Light") {
        Button("Use ${if (dark) "light" else "dark"} theme", icon = if (dark) Lucide.Sun else Lucide.Moon) {
            appearance.chooseTheme(if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK)
        }
    }
    Beside {
        Note(if (Zh.desk) "Kept on this computer only." else "Kept on this phone only.")
        Check("Follow system", follows, { appearance.chooseTheme(if (it) ThemeChoice.SYSTEM else if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT) })
    }
}
