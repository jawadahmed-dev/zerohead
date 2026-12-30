import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose)
}

kotlin {
    jvmToolchain(21)
    compilerOptions { allWarningsAsErrors = true }
}

dependencies {
    implementation(projects.shared)
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.coroutines.swing)
    testImplementation(kotlin("test"))
}

// The app and zerohead itself are one version, which stands in Cargo.toml.
val zerohead = providers.fileContents(rootProject.layout.projectDirectory.file("../Cargo.toml")).asText
    .map { checkNotNull(Regex("""(?m)^version = "(\d+\.\d+\.\d+)"""").find(it)) { "no version in Cargo.toml" }.groupValues[1] }

val icons = rootProject.layout.projectDirectory.dir("../desktop/icons")
val measuring = providers.gradleProperty("desktopMeasurement").orNull == "true"
val production = providers.gradleProperty("desktopShipping").orNull == "true" || measuring
val windowsHost = System.getProperty("os.name").startsWith("Windows")
val identity = if (production) "app.zerohead.desktop" else "app.zerohead.trial"
val scheme = if (production) "zerohead" else "zerohead-trial"

if (System.getenv("CI") != null) tasks.test { testLogging { events("passed", "failed", "skipped") } }

// Only for a package that is tried or measured against a Connect on this computer (DesktopPlatform.kt).
val testConnect = providers.gradleProperty("desktopTestConnect").orNull
if (measuring) require(testConnect?.startsWith("https://127.0.0.1:") == true)

tasks.processResources {
    from(icons.file("icon.png"))
    if (testConnect != null) from(resources.text.fromString(testConnect)) { rename { "test-connect" } }
}

compose.desktop.application {
    mainClass = "app.zerohead.desktop.MainKt"
    if (production) jvmArgs("-Dzerohead.shipping=true")
    // It is open all day beside other things, so it gives memory back instead of keeping it. G1 makes many
    // pauses of 7 ms where others make a few of 30 to 70, which is a stutter while somebody scrolls. The quick
    // compiler alone is ready sooner, and nothing here runs long enough for the other one
    // (scripts/desktop-start.py has the measurement).
    jvmArgs("-Xmx1g", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=12", "-XX:TieredStopAtLevel=1", "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-Dzerohead.version=${zerohead.get()}")
    // The classes of a start, read and checked while it was packed (scripts/desktop-archive.sh). Without the
    // file, or with one that does not fit this Java and these jars exactly, it only starts slower.
    jvmArgs("-XX:SharedArchiveFile=\$APPDIR/start.jsa")

    nativeDistributions {
        // Its own name while it stands beside the app of desktop/ (DesktopProduct in shared/).
        packageName = if (!production) "zerohead trial" else if (windowsHost) "zerohead-desktop" else "zerohead"
        packageVersion = zerohead.get()
        description = "Your team of AI agents"
        vendor = "zerohead"
        licenseFile = rootProject.layout.projectDirectory.file("../LICENSE")
        targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
        // `--check` starts what is packed with only these. jdk.accessibility is for screen readers on Windows.
        modules("java.desktop", "java.logging", "java.naming", "jdk.crypto.ec", "jdk.unsupported", "java.net.http", "java.management", "java.sql", "jdk.charsets", "jdk.zipfs", "jdk.security.auth", "java.security.jgss")
        if (windowsHost) modules("jdk.accessibility")
        appResourcesRootDir = layout.projectDirectory.dir("helpers")

        windows {
            iconFile = icons.file("icon.ico")
            perUserInstall = true
            menu = true
            shortcut = true
            // Never change it: Windows knows by it that a newer one replaces an older one.
            upgradeUuid = "6f0d1c4e-2b63-4c0e-9d53-6c8a4f7a1be2"
        }
        macOS {
            iconFile = icons.file("icon.icns")
            bundleID = identity
            // A Mac takes no version that starts with 0. The app itself shows the real one.
            packageVersion = zerohead.get().replaceFirst(Regex("^0\\."), "1.")
            infoPlist { extraKeysRawXml = "<key>NSMicrophoneUsageDescription</key><string>zerohead listens while you dictate.</string>" +
                "<key>CFBundleURLTypes</key><array><dict><key>CFBundleURLName</key><string>$identity</string>" +
                "<key>CFBundleURLSchemes</key><array><string>$scheme</string></array></dict></array>" }
        }
        linux {
            iconFile = icons.file("icon.png")
            packageName = scheme
            menuGroup = "Office"
        }
    }
    buildTypes.release.proguard { isEnabled = false }
}
