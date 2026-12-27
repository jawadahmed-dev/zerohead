package app.zerohead.mobile.screens.start

import androidx.compose.runtime.Composable
import app.zerohead.mobile.data.CompanyBundle

internal const val BUNDLE_MAX_BYTES = 1_400_000

/** Opens the platform document picker. Only the selected archive is read. */
@Composable
internal expect fun rememberBundlePicker(onPicked: (Result<CompanyBundle.Archive>) -> Unit): () -> Unit
