package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class AgentsContract : Contract(
    "Company" to Company.serializer(),
    "Agent" to Agent.serializer(),
    "AgentHold" to AgentHold.serializer(),
    "Team" to Team.serializer(),
    "FallbackTarget" to AgentFallback.serializer(),
    "BotFilesView" to AgentBotFiles.serializer(),
    "BotFileInfo" to AgentBotFile.serializer(),
    "BotFileProposal" to AgentFileProposal.serializer(),
    "ModelOption" to AgentModel.serializer(),
    "HarnessModels" to AgentModelCatalog.serializer(),
    "ConnectorGrant" to AgentConnectorGrant.serializer(),
    "ConnectorCall" to AgentConnectorCall.serializer(),
    "ConnectorsCallsResult" to AgentConnectorCalls.serializer(),
)
