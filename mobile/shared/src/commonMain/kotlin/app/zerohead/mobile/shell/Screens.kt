package app.zerohead.mobile.shell

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.screens.approvals.approvalScreens
import app.zerohead.mobile.screens.browser.browserScreens
import app.zerohead.mobile.screens.chats.chatScreens
import app.zerohead.mobile.screens.connectors.connectorScreens
import app.zerohead.mobile.screens.data.dataScreens
import app.zerohead.mobile.screens.home.homeScreens
import app.zerohead.mobile.screens.inbox.inboxScreens
import app.zerohead.mobile.screens.library.libraryScreens
import app.zerohead.mobile.screens.memory.memoryScreens
import app.zerohead.mobile.screens.more.moreScreens
import app.zerohead.mobile.screens.search.searchScreens
import app.zerohead.mobile.screens.settings.settingsScreens
import app.zerohead.mobile.screens.spending.spendingScreens
import app.zerohead.mobile.screens.start.startScreens
import app.zerohead.mobile.screens.tasks.taskScreens
import app.zerohead.mobile.screens.team.teamScreens
import app.zerohead.mobile.screens.work.workScreens

/** Every screen, in every section: any of them can be opened over any other. A group adds its own in its folder. */
internal fun NavGraphBuilder.allScreens(here: Here) {
    homeScreens(here)
    inboxScreens(here)
    chatScreens(here)
    taskScreens(here)
    libraryScreens(here)
    teamScreens(here)
    memoryScreens(here)
    workScreens(here)
    approvalScreens(here)
    connectorScreens(here)
    spendingScreens(here)
    settingsScreens(here)
    searchScreens(here)
    browserScreens(here)
    startScreens(here)
    dataScreens(here)
    moreScreens(here)
}
