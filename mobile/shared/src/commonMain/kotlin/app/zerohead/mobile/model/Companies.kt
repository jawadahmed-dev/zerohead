package app.zerohead.mobile.model

import kotlinx.serialization.Serializable

/*
 * What the app reads from the computer, a file for each group: only the fields it uses. The Rust
 * types are the source, and the group's contract test checks every name against the TypeScript
 * generated from them. States and kinds stay text, so a new one from a newer computer is shown
 * plainly and breaks nothing.
 */

@Serializable
data class Company(val id: String, val name: String)
