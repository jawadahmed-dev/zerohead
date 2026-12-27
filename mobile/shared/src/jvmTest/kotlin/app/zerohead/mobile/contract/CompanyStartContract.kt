package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class CompanyStartContract : Contract(
    "TemplateSummary" to TemplateSummary.serializer(),
    "BundlePreview" to BundlePreview.serializer(),
    "AgentHarnessMapping" to AgentHarnessMapping.serializer(),
    "CompaniesImportPreviewResult" to ImportPreview.serializer(),
)
