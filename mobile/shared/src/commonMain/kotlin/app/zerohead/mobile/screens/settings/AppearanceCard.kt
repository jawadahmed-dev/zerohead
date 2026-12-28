package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import app.zerohead.mobile.icons.Lucide
import app.zerohead.mobile.parts.Beside
import app.zerohead.mobile.parts.Button
import app.zerohead.mobile.parts.Check
import app.zerohead.mobile.parts.Note
import app.zerohead.mobile.parts.SettingRow
import app.zerohead.mobile.parts.SettingsCard
import app.zerohead.mobile.theme.Appearance
import app.zerohead.mobile.theme.ThemeChoice
import app.zerohead.mobile.theme.Zh

/** Light or dark (`ThemeCard`). It needs no computer. */
@Composable
fun AppearanceCard(appearance: Appearance) = SettingsCard("Appearance", Lucide.Contrast) {
    val dark = Zh.look.dark
    val follows = appearance.theme == ThemeChoice.SYSTEM
    SettingRow("Theme", (if (follows) "System · " else "") + if (dark) "Dark" else "Light") {
        Button("Use ${if (dark) "light" else "dark"} theme", icon = if (dark) Lucide.Sun else Lucide.Moon) {
            appearance.chooseTheme(if (dark) ThemeChoice.LIGHT else ThemeChoice.DARK)
        }
    }
    Beside {
        Note("Kept on this phone only.")
        Check("Follow system", follows, { appearance.chooseTheme(if (it) ThemeChoice.SYSTEM else if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT) })
    }
}
