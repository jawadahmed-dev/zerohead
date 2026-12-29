package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class ConnectorsContract : Contract(
    "Connector" to Connector.serializer(),
    "ConnectorComposio" to ConnectorComposio.serializer(),
    "ConnectorSignIn" to ConnectorSignIn.serializer(),
    "Trigger" to Trigger.serializer(),
    "TriggerHold" to TriggerHold.serializer(),
    "ConnectorApproval" to ConnectorRule.serializer(),
    "ConnectorAuth" to ConnectorAuth.serializer(),
    "ConnectorGrant" to ConnectorGrant.serializer(),
    "ConnectorToolInfo" to ConnectorToolInfo.serializer(),
    "ConnectorTestResult" to ConnectorToolList.serializer(),
    "ConnectorTestError" to ConnectorTestError.serializer(),
    "ConnectorSkippedTool" to ConnectorSkippedTool.serializer(),
    "ComposioToolkitToolsResult" to ComposioTools.serializer(),
    "ConnectorCall" to ConnectorCall.serializer(),
    "ConnectorsCallsResult" to ConnectorCallPage.serializer(),
    "SignInApp" to SignInApp.serializer(),
    "AppSignIn" to AppSignIn.serializer(),
    "AppSignInAppsResult" to AppSignInCatalog.serializer(),
    "ComposioToolkit" to ComposioToolkit.serializer(),
    "ComposioAccount" to ComposioAccount.serializer(),
    "ComposioAccountsResult" to ComposioAccounts.serializer(),
    "TriggerType" to TriggerType.serializer(),
    "TriggerEvent" to TriggerEvent.serializer(),
    "TriggersStatus" to TriggerDelivery.serializer(),
    "ConnectorPreset" to ConnectorPreset.serializer(),
    "ConnectorPresetServer" to ConnectorPresetServer.serializer(),
    "ComposioCliStatus" to ComposioCliView.serializer(),
    "ComposioCliInstall" to ComposioInstaller.serializer(),
)
