package app.zerohead.mobile.data

import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.rpc.ServerEvent

val CompanyApi.connectors get() = ConnectorsApi(this)

class ConnectorsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<Connector> = company.read("connectors.list").field("connectors")

    suspend fun triggers(): List<Trigger> = company.read("triggers.list").field("triggers")
}

object ConnectorChanges {
    fun list(event: ServerEvent) = event.name == "connector.created" || event.name == "connector.updated" || event.name == "connector.deleted"

    fun triggers(event: ServerEvent) = event.name == "trigger.updated" || event.name == "trigger.deleted"
}
