import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
}

// Names the Firebase project, and is not in this public repository (README.md, "Notifications").
if (file("google-services.json").exists()) apply(plugin = libs.plugins.google.services.get().pluginId)
else logger.warn("androidApp/google-services.json is missing, so this app has no notifications.")

android {
    namespace = "app.zerohead.mobile.android"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = libs.versions.compileSdkMinor.get().toInt() }
    }

    defaultConfig {
        applicationId = "app.zerohead.mobile"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = providers.gradleProperty("zerohead.build").get().toInt()
        versionName = providers.gradleProperty("zerohead.version").get()
        // Another service only for a local check: -Pzerohead.connectUrl=http://10.0.2.2:8787
        val service = providers.gradleProperty("zerohead.connectUrl").getOrElse("https://connect.zerohead.app")
        buildConfigField("String", "CONNECT_URL", "\"$service\"")
        // Whose link leads back from signing in with Google.
        manifestPlaceholders["connectHost"] = URI(service).host
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        // The upload key stays outside the repository. Without it a release build is unsigned.
        val file = providers.environmentVariable("ZEROHEAD_ANDROID_KEYSTORE").orNull
        if (file != null) {
            create("upload") {
                storeFile = file(file)
                storePassword = providers.environmentVariable("ZEROHEAD_ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("ZEROHEAD_ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("ZEROHEAD_ANDROID_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }

    lint { warningsAsErrors = false }
}

kotlin { jvmToolchain(21) }

dependencies {
    implementation(projects.shared)
    implementation(libs.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.coroutines.core)
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.installations)
}
