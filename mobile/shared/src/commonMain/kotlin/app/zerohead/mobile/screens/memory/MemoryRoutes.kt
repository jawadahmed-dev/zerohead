package app.zerohead.mobile.screens.memory

import androidx.navigation.NavGraphBuilder
import app.zerohead.mobile.shell.Here
import app.zerohead.mobile.shell.notHere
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

fun NavGraphBuilder.memoryScreens(here: Here) {
    notHere<MemoryRoute>(here, "Memory")
    notHere<MemoryPageRoute>(here, "Memory page", "Memory")
    notHere<NewMemoryPageRoute>(here, "New page", "Memory")
    notHere<MemorySearchRoute>(here, "Search memory", "Memory")
    notHere<MemoryChangesRoute>(here, "Changes", "Memory")
    notHere<MemoryProposalsRoute>(here, "Waiting for review", "Memory")
    notHere<CompanySkillsRoute>(here, "Company skills", "Memory")
    notHere<CompanySkillRoute>(here, "Skill", "Memory")
    notHere<SkillsRoute>(here, "Skills")
    notHere<SkillRoute>(here, "Skill", "Skills")
}
