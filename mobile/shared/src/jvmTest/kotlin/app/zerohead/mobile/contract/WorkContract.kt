package app.zerohead.mobile.contract

import app.zerohead.mobile.model.Project
import app.zerohead.mobile.model.SavedLens

class WorkContract : Contract("Project" to Project.serializer(), "SavedLens" to SavedLens.serializer())
