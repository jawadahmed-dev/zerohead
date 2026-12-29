package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class SettingsContract : Contract(
    "InstanceSettings" to InstanceSettings.serializer(),
    "AgentRunUsage" to AgentRunUsage.serializer(),
    "CompanySettings" to CompanySettings.serializer(),
    "FallbackTarget" to FallbackTarget.serializer(),
    "HandoffSettings" to HandoffSettings.serializer(),
    "HandoffPair" to HandoffPair.serializer(),
    "FsListDirsResult" to FsListDirsResult.serializer(),
    "FsDirEntry" to FsDirEntry.serializer(),
    "ConnectStatus" to ConnectStatus.serializer(),
    "ConnectAccount" to ConnectAccount.serializer(),
    "ConnectDevice" to RemoteDevice.serializer(),
    "Device" to PairedDevice.serializer(),
    "HarnessCheck" to HarnessCheck.serializer(),
    "HarnessSignIn" to HarnessSignIn.serializer(),
    "ToolAbilities" to ToolAbilities.serializer(),
    "HarnessInstall" to HarnessInstall.serializer(),
    "HarnessInstallRun" to HarnessInstallRun.serializer(),
    "HarnessModels" to SettingsHarnessModels.serializer(),
    "ModelOption" to SettingsModelOption.serializer(),
    "HarnessResult" to SettingsHarnessResult.serializer(),
    "CompaniesExportResult" to CompanyExport.serializer(),
    "BundlePreview" to CompanyBundlePreview.serializer(),
    "SecretWarning" to BundleSecretWarning.serializer(),
    "ExportStrippedCounts" to BundleStrippedCounts.serializer(),
    "ChatChannelStatus" to ChatBridgeChannel.serializer(),
    "ChatPairCode" to ChatBridgePair.serializer(),
)
