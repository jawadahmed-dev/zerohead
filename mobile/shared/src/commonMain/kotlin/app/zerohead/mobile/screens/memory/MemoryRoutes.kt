package app.zerohead.mobile.screens.memory

import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.screen
import kotlinx.serialization.Serializable

/* Each memory screen is about the company's memory, or with [agent] about that agent's own. */

@Serializable data class MemoryRoute(val agent: String? = null)
@Serializable data class MemoryPageRoute(val path: String, val agent: String? = null)
@Serializable data class NewMemoryPageRoute(val agent: String? = null)
@Serializable data class MemorySearchRoute(val agent: String? = null)
@Serializable data class MemoryChangesRoute(val agent: String? = null)
@Serializable data class MemoryProposalsRoute(val agent: String? = null)
@Serializable data class CompanySkillsRoute(val agent: String? = null)
@Serializable data class CompanySkillRoute(val path: String, val agent: String? = null)

/** The owner's own skills, of the whole computer. */
@Serializable data object SkillsRoute
@Serializable data class SkillRoute(val path: String)

/** In a window a new skill is written beside the list. */
@Serializable data class NewSkillRoute(val personal: Boolean, val agent: String? = null)

fun NavGraphBuilder.memoryScreens(here: Here) {
    screen<MemoryRoute> { MemoryScreen(here, it.toRoute<MemoryRoute>().agent) }
    screen<MemoryPageRoute> {
        val route = it.toRoute<MemoryPageRoute>()
        MemoryPageScreen(here, route.path, route.agent)
    }
    screen<NewMemoryPageRoute> { NewMemoryPageScreen(here, it.toRoute<NewMemoryPageRoute>().agent) }
    screen<MemorySearchRoute> { MemorySearchScreen(here, it.toRoute<MemorySearchRoute>().agent) }
    screen<MemoryChangesRoute> { MemoryChangesScreen(here, it.toRoute<MemoryChangesRoute>().agent) }
    screen<MemoryProposalsRoute> { MemoryProposalsScreen(here, it.toRoute<MemoryProposalsRoute>().agent) }
    screen<CompanySkillsRoute> { SkillsScreen(here, true, it.toRoute<CompanySkillsRoute>().agent) }
    screen<CompanySkillRoute> {
        val route = it.toRoute<CompanySkillRoute>()
        SkillDetailScreen(here, route.path, false, route.agent)
    }
    screen<SkillsRoute> { SkillsScreen(here, false, null) }
    screen<NewSkillRoute> {
        val route = it.toRoute<NewSkillRoute>()
        NewSkillScreen(here, route.personal, route.agent)
    }
    screen<SkillRoute> { SkillDetailScreen(here, it.toRoute<SkillRoute>().path, true, null) }
}
