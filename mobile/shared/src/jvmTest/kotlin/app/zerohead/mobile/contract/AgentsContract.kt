package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Agent
import app.zerohead.mobile.model.AgentHold
import app.zerohead.mobile.model.Company
import app.zerohead.mobile.model.Team

class AgentsContract : Contract("Company" to Company.serializer(), "Agent" to Agent.serializer(), "AgentHold" to AgentHold.serializer(), "Team" to Team.serializer())
