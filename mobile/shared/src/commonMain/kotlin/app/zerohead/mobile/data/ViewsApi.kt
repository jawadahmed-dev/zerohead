package app.zerohead.mobile.data

import app.zerohead.mobile.model.SavedLens

val CompanyApi.views get() = ViewsApi(this)

/** Saved views, media and the graph. */
class ViewsApi internal constructor(private val company: CompanyApi) {
    suspend fun list(): List<SavedLens> = company.read("lenses.list").whole()
}
