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

if (System.getenv("CI") != null) tasks.test { testLogging { events("passed", "failed", "skipped") } }

tasks.processResources { from(icons.file("icon.png")) }

compose.desktop.application {
    mainClass = "app.zerohead.desktop.MainKt"
    // It is open all day beside other things, so it gives memory back instead of keeping it.
    jvmArgs("-Xmx1g", "-XX:+UseSerialGC", "-XX:MinHeapFreeRatio=15", "-XX:MaxHeapFreeRatio=30", "-Dzerohead.version=${zerohead.get()}")

    nativeDistributions {
        // Its own name while it stands beside the app of desktop/ (DesktopProduct in shared/).
        packageName = "zerohead trial"
        packageVersion = zerohead.get()
        description = "Your team of AI agents"
        vendor = "zerohead"
        licenseFile = rootProject.layout.projectDirectory.file("../LICENSE")
        targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb)
        // `--check` starts what is packed with only these. jdk.accessibility is for screen readers on Windows.
        modules("java.desktop", "java.logging", "java.naming", "jdk.crypto.ec", "jdk.unsupported", "jdk.accessibility")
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
            bundleID = "app.zerohead.trial"
            // A Mac takes no version that starts with 0. The app itself shows the real one.
            packageVersion = zerohead.get().replaceFirst(Regex("^0\\."), "1.")
            infoPlist { extraKeysRawXml = "<key>NSMicrophoneUsageDescription</key><string>zerohead listens while you dictate.</string>" +
                "<key>CFBundleURLTypes</key><array><dict><key>CFBundleURLName</key><string>app.zerohead.trial</string>" +
                "<key>CFBundleURLSchemes</key><array><string>zerohead-trial</string></array></dict></array>" }
        }
        linux {
            iconFile = icons.file("icon.png")
            packageName = "zerohead-trial"
            menuGroup = "Office"
        }
    }
    buildTypes.release.proguard { isEnabled = false }
}
