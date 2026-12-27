package app.zerohead.mobile.model

import kotlinx.serialization.Serializable

@Serializable
data class SavedLens(val id: String, val title: String, val description: String? = null)
