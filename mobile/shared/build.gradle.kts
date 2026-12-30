import java.util.Base64

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose)
    alias(libs.plugins.android.kmp.library)
}

// Read the same catalog that the computer uses for saving and removing data.
val dataNames = tasks.register("generateDataNames") {
    val source = rootDir.parentFile.resolve("contract/data-names.txt")
    val output = layout.buildDirectory.dir("generated/zerohead/dataNames")
    inputs.file(source)
    outputs.dir(output)
    doLast {
        val target = output.get().file("DataNames.kt").asFile
        target.parentFile.mkdirs()
        target.writeText("package app.zerohead.mobile.screens.data\ninternal const val DATA_NAMES = \"\"\"${source.readText()}\"\"\"\n")
    }
}

// Ship exactly the offline viewer used to take pictures on the computer. Nothing from a
// connected computer supplies the viewer, the policy, or the app's colours.
val pageViewer = tasks.register("generatePageViewer") {
    val viewer = rootDir.parentFile.resolve("contract/page.html")
    val tokens = rootDir.parentFile.resolve("design/tokens.css")
    val fonts = rootDir.parentFile.resolve("design/fonts.css")
    val files = rootDir.parentFile.resolve("design/fonts")
    val output = layout.buildDirectory.dir("generated/zerohead/pageViewer")
    inputs.files(viewer, tokens, fonts)
    inputs.dir(files)
    outputs.dir(output)
    doLast {
        val target = output.get().file("PageViewer.kt").asFile
        target.parentFile.mkdirs()
        var css = fonts.readText()
        for (file in files.listFiles().orEmpty().filter { it.extension == "woff2" }) {
            css = css.replace("./fonts/${file.name}", "data:font/woff2;base64," + Base64.getEncoder().encodeToString(file.readBytes()))
        }
        check("./fonts/" !in css)
        val html = viewer.readText().replace("%TOKENS%", tokens.readText()).replace("%FONTS%", css)
        // A JVM constant is limited to 65535 bytes in modified UTF-8.
        target.writeText(buildString {
            appendLine("package app.zerohead.mobile.shared")
            appendLine("internal val PAGE_VIEWER = buildString {")
            html.chunked(20000).forEach { piece ->
                val literal = piece.replace("$", "\${'$'}")
                appendLine("    append(\"\"\"$literal\"\"\")")
            }
            appendLine("}")
        })
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors = true
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "app.zerohead.mobile.shared"
        compileSdk {
            version = release(libs.versions.compileSdk.get().toInt()) { minorApiLevel = libs.versions.compileSdkMinor.get().toInt() }
        }
        minSdk = libs.versions.minSdk.get().toInt()
        androidResources { enable = true }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    // The desktop app (../desktopApp), and where the tests run.
    jvm()

    sourceSets {
        commonMain { kotlin.srcDir(dataNames); kotlin.srcDir(pageViewer) }
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.animation)
            implementation(libs.compose.resources)
            implementation(libs.navigation.compose)
            implementation(libs.navigationevent.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.datetime)
            implementation(libs.ktor.core)
            implementation(libs.ktor.websockets)
            implementation(libs.cryptography.core)
            implementation(libs.markdown)
        }
        androidMain.dependencies {
            implementation(libs.activity.compose)
            implementation(libs.androidx.core)
            implementation(libs.ktor.okhttp)
            implementation(libs.cryptography.jdk)
        }
        iosMain.dependencies {
            implementation(libs.ktor.darwin)
            implementation(libs.cryptography.cryptokit)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.okhttp)
            implementation(libs.cryptography.jdk)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
            implementation(libs.ktor.mock)
        }
        jvmTest.dependencies {
            implementation(libs.coroutines.swing)
            implementation(libs.compose.ui.test)
            implementation(libs.okhttp.server)
        }
    }
}

compose.resources {
    packageOfResClass = "app.zerohead.mobile.resources"
}

tasks.withType<Test>().configureEach {
    // The tests read what the app has to agree with: the vectors, contract/ and the tokens.
    val repo = rootDir.parentFile
    systemProperty("zerohead.repo", repo.path)
    systemProperty("zerohead.sitePictures", providers.gradleProperty("sitePictures").orElse("false").get())
    // One that goes through a whole screen with the keyboard needs more than the usual minute. With the
    // real programs a window is open for as long as a person needs it.
    systemProperty("kotlinx.coroutines.test.default_timeout", if (providers.environmentVariable("ZEROHEAD_LIVE_STAGE").isPresent) "10m" else "6m")
    // On GitHub a line for each test, and what a long one says of itself: a run that says nothing any more is stopped (branch-tests.yml).
    if (System.getenv("CI") != null) testLogging { events("passed", "failed", "skipped", "standard_out") }
    // One class after the other took an hour on GitHub, whose machines have four processors. A stage with the real
    // programs is one test in several steps.
    if (System.getenv("ZEROHEAD_LIVE_URL") != null) testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    if (System.getenv("CI") != null && System.getenv("ZEROHEAD_LIVE_STAGE") == null) maxParallelForks = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)
    // `-Pwithout=*KeyboardTest` leaves tests out. The keyboard walk takes half an hour.
    providers.gradleProperty("without").orNull?.let { filter { excludeTestsMatching(it) } }
    // `-Ppart=2/5` is the share of one of five machines (`gradle=all` of branch-tests.yml). test-times.txt says how
    // long each class took, or each test of a long one. The longest goes first to whoever would be done first:
    // three classes run at once, but the tests of one class run one after the other. What is not in the list
    // is never left out: a class goes to one machine by its name, a test of a listed class to all.
    providers.gradleProperty("part").orNull?.let { wanted ->
        val (part, parts) = wanted.split('/').map(String::toInt)
        val load = IntArray(parts)
        val ofClass = Array(parts) { HashMap<String, Int>() }
        val place = HashMap<String, Int>()
        providers.fileContents(layout.projectDirectory.file("test-times.txt")).asText.get().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line -> line.split(' ').let { it[0] to it[1].toInt() } }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .forEach { (name, seconds) ->
                val group = name.substringBefore('.')
                val least = load.indices.minWith(
                    compareBy({ maxOf((load[it] + seconds) / 3, (ofClass[it][group] ?: 0) + seconds) }, { load[it] }),
                )
                load[least] += seconds
                ofClass[least].merge(group, seconds, Int::plus)
                place[name] = least + 1
            }
        val divided = place.keys.filter { '.' in it }.mapTo(HashSet()) { it.substringBefore('.') }
        exclude { file ->
            val name = file.name.substringBefore('$').removeSuffix(".class")
            !file.isDirectory && name !in divided && (place[name] ?: (Math.floorMod(name.hashCode(), parts) + 1)) != part
        }
        filter { place.filter { '.' in it.key && it.value != part }.keys.forEach { excludeTestsMatching("*.$it") } }
    }
    // scripts/desktop-archive.sh wants to know which classes were used.
    // Only the Mac trial journey gets the packed app's local sign-in resource.
    providers.environmentVariable("ZEROHEAD_MAC_JOURNEY").orNull?.let { folder ->
        require(System.getenv("GITHUB_ACTIONS") == "true")
        classpath += files(folder)
    }
    System.getenv("ZEROHEAD_CLASS_LIST")?.let { jvmArgs("-XX:DumpLoadedClassList=$it") }
    inputs.dir(repo.resolve("connect/protocol/vectors")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(repo.resolve("contract")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(repo.resolve("design/tokens.css")).withPathSensitivity(PathSensitivity.RELATIVE)
    // Set by connect/scripts/interop-mobile.ts, which starts a computer and a service for LiveTest, and by
    // interop-accounts.ts, which does it for AccountsEndToEndTest.
    listOf("ZEROHEAD_LIVE_STAGE", "ZEROHEAD_LIVE_URL", "ZEROHEAD_LIVE_BROWSER", "ZEROHEAD_LIVE_EMAIL", "ZEROHEAD_LIVE_PASSWORD", "ZEROHEAD_SCREENSHOTS").forEach { name ->
        inputs.property(name, providers.environmentVariable(name).orElse(""))
    }
}
