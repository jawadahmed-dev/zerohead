package app.zerohead.mobile.screens.spending

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object SpendingRoute
@Serializable data object CostsRoute
@Serializable data object UsageRoute

fun NavGraphBuilder.spendingScreens(here: Here) {
    screen<SpendingRoute>("Spending") { BudgetsScreen(here) }
    screen<CostsRoute>("Spending") { CostsScreen(here) }
    screen<UsageRoute>("Spending") { UsageScreen(here) }
}
