import java.net.URI

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.google.services) apply false
}

// A signed device list belongs to one exact origin. Reject noncanonical spellings,
// paths, secrets, and any production address before writing generated source.
val trialOrigins = listOf("desktopTestConnect", "zerohead.connectUrl").mapNotNull { providers.gradleProperty(it).orNull }
require(trialOrigins.distinct().size <= 1) { "Both trial apps need the same address." }
for (origin in trialOrigins) {
    val uri = URI(origin)
    val host = requireNotNull(uri.host)
    val loopback = host == "127.0.0.1" && uri.port in 1024..65535 && uri.port != 4747
    require(origin == "${uri.scheme}://$host" + (if (uri.port == -1) "" else ":${uri.port}") &&
        host == host.lowercase() && !host.endsWith('.') && host != "zerohead.app" && !host.endsWith(".zerohead.app") &&
        ((uri.scheme == "https" && (uri.port == -1 || loopback)) || (uri.scheme == "http" && loopback)))
    require(providers.gradleProperty("desktopShipping").orNull != "true") { "A release cannot have a trial address." }
}
