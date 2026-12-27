package app.zerohead.mobile.screens.approvals

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

@Serializable data object ApprovalsRoute
@Serializable data class ApprovalRoute(val id: String)

fun NavGraphBuilder.approvalScreens(here: Here) {
    screen<ApprovalsRoute>("Approvals") { ApprovalsScreen(here) }
    screen<ApprovalRoute>("Approvals") { ApprovalScreen(here, it.toRoute<ApprovalRoute>().id) }
}
