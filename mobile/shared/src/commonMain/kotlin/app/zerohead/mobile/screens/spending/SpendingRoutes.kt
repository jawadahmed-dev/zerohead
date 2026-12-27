package app.zerohead.mobile.screens.spending

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
import kotlinx.serialization.Serializable

@Serializable data object SpendingRoute
@Serializable data object CostsRoute
@Serializable data object UsageRoute

fun NavGraphBuilder.spendingScreens(here: Here) {
    notHere<SpendingRoute>(here, "Spending")
    notHere<CostsRoute>(here, "Costs", "Spending")
    notHere<UsageRoute>(here, "Usage", "Spending")
}
