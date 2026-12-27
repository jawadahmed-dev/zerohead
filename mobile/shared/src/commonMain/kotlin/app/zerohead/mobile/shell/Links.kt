package app.zerohead.mobile.shell

import app.zerohead.mobile.data.CompanyApi
import app.zerohead.mobile.data.Computer
import app.zerohead.mobile.data.agents
import app.zerohead.mobile.data.approvals
import app.zerohead.mobile.data.chats
import app.zerohead.mobile.data.connectors
import app.zerohead.mobile.data.projects
import app.zerohead.mobile.data.runs
import app.zerohead.mobile.data.tasks
import app.zerohead.mobile.lib.safePath
import app.zerohead.mobile.platform.Pressed
import app.zerohead.mobile.rpc.ApiError
import app.zerohead.mobile.screens.approvals.ApprovalRoute
import app.zerohead.mobile.screens.chats.ChatRoute
import app.zerohead.mobile.screens.connectors.ConnectorRoute
import app.zerohead.mobile.screens.spending.UsageRoute
import app.zerohead.mobile.screens.tasks.RunRoute
import app.zerohead.mobile.screens.tasks.TaskRoute
import app.zerohead.mobile.screens.team.AgentRoute
import app.zerohead.mobile.screens.work.RoutineRoute

/** Where a pressed notification leads. [company] is null when any will do. */
internal class Link(val section: Section, val route: Any? = null, val company: String? = null)

/**
 * The place of [pressed] in this app. A notification names its thing and not the company it is in, so
 * the companies are asked, the one on the screen first. What is gone leads to the Inbox.
 */
internal suspend fun findLink(computer: Computer, companies: List<String>, pressed: Pressed): Link {
    val parts = safePath(pressed.path).split('/').filter(String::isNotEmpty)
    val id = parts.getOrNull(1)
    val from = listOfNotNull(pressed.company?.takeIf { it in companies }) + companies

    suspend fun find(section: Section, look: suspend (CompanyApi, String) -> Any?): Link {
        if (id != null) for (company in from.distinct()) {
            val route = try {
                look(computer.company(company), id)
            } catch (error: ApiError) {
                if (error.code != "not_found" && error.code != "invalid") throw error
                null
            }
            if (route != null) return Link(section, route, company)
        }
        return Link(Section.INBOX, company = pressed.company)
    }

    return when (parts.firstOrNull()) {
        "approvals" -> find(Section.APPROVALS) { api, it -> ApprovalRoute(api.approvals.get(it).id) }
        "tasks" -> find(Section.TASKS) { api, it -> TaskRoute(api.tasks.get(it).id) }
        "runs" -> find(Section.TASKS) { api, it -> RunRoute(api.runs.get(it).id) }
        "agents" -> find(Section.TEAM) { api, it -> AgentRoute(api.agents.get(it).id) }
        "routines" -> find(Section.ROUTINES) { api, it -> api.projects.routines().find { routine -> routine.id == it }?.let { RoutineRoute(it.id) } }
        "connectors" -> find(Section.CONNECTORS) { api, it -> api.connectors.list().find { connector -> connector.id == it }?.let { ConnectorRoute(it.id) } }
        "chats" -> find(Section.CHATS) { api, it ->
            val bot = api.agents.get(it)
            ChatRoute(parts.getOrNull(2) ?: api.chats.open(it).taskId, bot.name)
        }
        "budgets" -> Link(Section.SPENDING, company = pressed.company)
        "usage" -> Link(Section.SPENDING, UsageRoute, pressed.company)
        "inbox" -> Link(Section.INBOX, company = pressed.company)
        else -> Link(Section.HOME, company = pressed.company)
    }
}
