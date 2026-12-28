package app.zerohead.mobile.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zerohead.mobile.data.Live
import app.zerohead.mobile.data.settings
import app.zerohead.mobile.model.CompanySettings
import app.zerohead.mobile.parts.Loaded
import app.zerohead.mobile.parts.SettingLines
import app.zerohead.mobile.parts.Switch
import app.zerohead.mobile.parts.Trouble
import app.zerohead.mobile.parts.rememberWork
import app.zerohead.mobile.shell.Here
import kotlinx.serialization.json.put

/** What the team may do alone, each as one line. The words are those of the web app's cards of the same names. */
@Composable
internal fun TeamRules(here: Here, settings: Live<CompanySettings>) = SettingLines {
    val work = rememberWork()
    var tried by remember { mutableStateOf("") }
    Loaded(settings, "Loading these settings.") { now ->
        @Composable
        fun Rule(field: String, label: String, value: Boolean, on: String, off: String, also: String = "") {
            Switch(label, value, { next ->
                tried = field
                work.run {
                    settings.value = here.api.settings.save { put(field, next) }
                    settings.refresh()
                }
            }, note = (if (value) on else off) + also, enabled = !work.busy, strong = true)
            if (tried == field) Trouble(work.error)
        }
        Rule(
            "outside_calls_need_approval", "Ask me before outside tool calls", now.outsideApproval,
            "On: an email, a calendar entry or an order waits for your yes, where the app's tool is marked for it.",
            "Off: agents send and change things in your apps without asking you. What they did is still kept.",
        )
        Rule(
            "agents_hire_without_approval", "Agents hire without asking you", now.hire,
            "On: a new agent is made at once and starts to introduce itself. Budgets still apply.",
            "Off: each hire waits for your approval on Today, and the new agent starts paused.",
        )
        Rule(
            "agents_delete_without_approval", "Managers delete agents below them without asking you", now.delete,
            "On: a manager deletes an agent below it at once, for good.",
            "Off: each delete waits for your approval on Today.",
        )
        Rule(
            "agents_edit_own_instructions", "Agents can change their own instructions", now.editInstructions,
            "On: they may do it at any time, also after you edited them. Each change says who wrote it and when.",
            "Off: an agent writes them only when it starts, and never over yours.",
            " An agent's own page can set it differently.",
        )
        Rule(
            "company_skills_need_approval", "Require approval for company-wide skill edits", now.skillsApproval,
            "On: a change to a skill of the whole company waits in your Inbox. A team's own skills change at once, with Undo.",
            "Off: agents you trust change them at once, with Undo. Agents with low trust always ask.",
        )
        val own = here.all.agents.value.orEmpty().count { it.fullSubagentControl != null && !it.independent && it.trust != "low" }
        Rule(
            "agents_full_subagent_control", "Managing agents have full control of the agents below them", now.subagentControl,
            "On: managers you trust can move agents and teams, start and stop their work, and set their budgets, apps and settings. Hiring and deleting follow your choices above.",
            "Off: managers give work and little more. An agent's own page can make an exception.",
            when (own) {
                0 -> ""
                1 -> " 1 agent overrides this setting on its own page."
                else -> " $own agents override this setting on their own page."
            },
        )
        Rule(
            "granular_connector_access", "Granular connector control", now.granular,
            "On: you choose who uses which app, here and on the app's own page.",
            "Off: every agent uses every app that is on. What needs your approval still asks.",
        )
        if (now.granular) Rule(
            "agents_use_all_connectors", "Every agent can use every connector", now.allConnectors,
            "On: every agent uses every app that is on, unless you narrowed it. An agent's own page can turn this off.",
            "Off: an agent uses only the apps you gave it. An agent's own page can turn this on.",
        )
    }
}
