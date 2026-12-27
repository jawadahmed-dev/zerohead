package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Connector
import app.zerohead.mobile.model.ConnectorComposio
import app.zerohead.mobile.model.ConnectorSignIn
import app.zerohead.mobile.model.Trigger
import app.zerohead.mobile.model.TriggerHold

class ConnectorsContract : Contract(
    "Connector" to Connector.serializer(), "ConnectorComposio" to ConnectorComposio.serializer(), "ConnectorSignIn" to ConnectorSignIn.serializer(),
    "Trigger" to Trigger.serializer(), "TriggerHold" to TriggerHold.serializer(),
)
