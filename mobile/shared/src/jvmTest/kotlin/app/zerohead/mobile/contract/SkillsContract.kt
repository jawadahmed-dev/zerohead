package app.zerohead.mobile.contract

import app.zerohead.mobile.model.*

class SkillsContract : Contract(
    "SkillSummary" to SkillSummary.serializer(),
    "SkillStats" to SkillStats.serializer(),
    "SkillAppliesTo" to SkillAppliesTo.serializer(),
    "SkillArgument" to SkillArgument.serializer(),
    "SkillFrontmatter" to SkillFrontmatter.serializer(),
    "SkillDetail" to SkillDetail.serializer(),
    "SkillUse" to SkillUse.serializer(),
    "RunFeedback" to SkillFeedback.serializer(),
    "SkillSource" to SkillSource.serializer(),
    "SkillScanEntry" to SkillScanEntry.serializer(),
    "SlashEntry" to SlashEntry.serializer(),
)
