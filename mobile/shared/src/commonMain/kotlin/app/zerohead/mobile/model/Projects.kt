package app.zerohead.mobile.model

import kotlinx.serialization.Serializable

@Serializable
data class Project(val id: String, val name: String, val path: String = "")
