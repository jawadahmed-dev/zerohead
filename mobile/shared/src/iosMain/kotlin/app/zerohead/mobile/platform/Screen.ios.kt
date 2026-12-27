@file:OptIn(ExperimentalComposeUiApi::class)

package app.zerohead.mobile.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIColor
import platform.UIKit.UIStatusBarStyle
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController

@Composable
actual fun rememberStill(): Boolean {
    var still by remember { mutableStateOf(UIAccessibilityIsReduceMotionEnabled()) }
    LifecycleResumeEffect(Unit) {
        still = UIAccessibilityIsReduceMotionEnabled()
        onPauseOrDispose {}
    }
    return still
}

/**
 * The controller of the app's window. The phone asks it for the colour of the status bar, which is
 * light in Alpine also on a light page, so it is no answer that a theme could give.
 */
internal class AppController(private val content: UIViewController) : UIViewController(nibName = null, bundle = null) {
    private var topDark = false

    override fun viewDidLoad() {
        super.viewDidLoad()
        addChildViewController(content)
        view.addSubview(content.view)
        content.didMoveToParentViewController(this)
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        content.view.setFrame(view.bounds)
    }

    override fun preferredStatusBarStyle(): UIStatusBarStyle = if (topDark) UIStatusBarStyleLightContent else UIStatusBarStyleDarkContent

    fun paint(topDark: Boolean, page: Color) {
        this.topDark = topDark
        view.backgroundColor = UIColor(red = page.red.toDouble(), green = page.green.toDouble(), blue = page.blue.toDouble(), alpha = 1.0)
        setNeedsStatusBarAppearanceUpdate()
    }
}

/** The app has one window. */
internal var shownController: AppController? = null

@Composable
actual fun SystemBars(topDark: Boolean, bottomDark: Boolean, page: Color) = SideEffect { shownController?.paint(topDark, page) }

actual fun overTheApp() = DialogProperties(usePlatformDefaultWidth = false, usePlatformInsets = false, useSoftwareKeyboardInset = false, scrimColor = Color.Transparent)

@Composable
actual fun OverTheApp() = Unit
