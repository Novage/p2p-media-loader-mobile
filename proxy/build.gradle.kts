import java.io.ByteArrayOutputStream
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework
import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink

plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    // The KMP Android library plugin registers no lint task of its own.
    alias(libs.plugins.android.lint)
}

val appleTargets = rootProject.extra["appleTargets"] as List<*>

// The local server, for a player that plays a URL (specs/local-server.md).
// Its settings are :core's, whose comments say why.
kotlin {
    explicitApi()

    @OptIn(ExperimentalAbiValidation::class)
    abiValidation {
        filters { exclude { annotatedWith.add("com.novage.p2pml.internal.InternalP2pmlApi") } }
    }

    coreLibrariesVersion = libs.versions.kotlin.stdlib.get()

    compilerOptions {
        allWarningsAsErrors = true
        languageVersion = KotlinVersion.fromVersion(libs.versions.kotlin.language.get())
        apiVersion = languageVersion
        optIn.add("com.novage.p2pml.internal.InternalP2pmlApi")
        optIn.add("kotlin.experimental.ExperimentalObjCRefinement")
    }

    android {
        namespace = "com.novage.p2pml.proxy"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {
            // The engine writes its log with Android's.
            isReturnDefaultValues = true
        }
        // By hand with connectedAndroidDeviceTest; `build` does not run it.
        withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
        aarMetadata {
            minCompileSdk = libs.versions.android.minCompileSdk.get().toInt()
        }
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        lint {
            warningsAsErrors = true
            disable += setOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable")
        }
    }

    if ("macosArm64" in appleTargets) macosArm64()
    if ("iosArm64" in appleTargets) iosArm64()
    if ("iosSimulatorArm64" in appleTargets) iosSimulatorArm64()
    if ("tvosArm64" in appleTargets) tvosArm64()
    if ("tvosSimulatorArm64" in appleTargets) tvosSimulatorArm64()

    // What the library's layer in Swift is made of (swift/), with the public API of :core in it.
    // Dynamic, so that an app with another Mbed TLS or libdatachannel can use it.
    val xcframework = XCFramework("P2PMediaLoaderKotlin")
    targets.withType<KotlinNativeTarget>().configureEach {
        val platform = name
        binaries.framework(listOf(NativeBuildType.RELEASE)) {
            baseName = "P2PMediaLoaderKotlin"
            isStatic = false
            export(project(":core"))
            binaryOption("bundleId", "com.novage.p2pml")
            // The App Store takes only numbers here: a beta has the number of its release.
            val number = providers.gradleProperty("VERSION_NAME").get().substringBefore('-')
            binaryOption("bundleShortVersionString", number)
            binaryOption("bundleVersion", number)
            linkTaskProvider.configure { addLicenses(platform) }
            xcframework.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.ktor.client.core)
            // Ktor's client brings both: its own server would add libraries, and cannot close a
            // connection before it reads the request.
            implementation(libs.ktor.http.cio)
            implementation(libs.ktor.network)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.atomicfu)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":testing"))
        }
        getByName("androidDeviceTest").dependencies {
            implementation(kotlin("test"))
            implementation(libs.androidx.test.runner)
            implementation(libs.okhttp.mockwebserver3)
            // A player that plays a URL.
            implementation(libs.media3.exoplayer.hls)
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

tasks.named("check") {
    dependsOn("detektMainAndroid", "detektHostTestAndroid", "detektDeviceTestAndroid")
}

// The host tests load :core's native library from :native's host build.
val hostNativeDir = project(":native").layout.buildDirectory.dir("host").get()

tasks.withType<Test>().configureEach {
    dependsOn(":native:hostNativeBuild")
    inputs
        .file(hostNativeDir.file(System.mapLibraryName("p2pml")))
        .withPathSensitivity(PathSensitivity.NONE)
    systemProperty("java.library.path", hostNativeDir.asFile.path)
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Xcheck:jni")
}

// Without type resolution, it would analyse the same code a second time.
tasks.named("detekt") { enabled = false }

// The licences of the code of others go with the framework into each app, as on Android
// (specs/api.md).
fun KotlinNativeLink.addLicenses(target: String) {
    val licenses =
        project(":native")
            .layout
            .buildDirectory
            .file("generated/assets/licenses/p2p-media-loader/licenses.txt")
    dependsOn(":native:licenses")
    // The framework includes the libraries in Kotlin too. An Android app gets them on their own.
    val libraries =
        configurations
            .named("${target}CompileKlibraries")
            .flatMap { it.incoming.artifacts.resolvedArtifacts }
            .map { artifacts ->
                artifacts
                    .mapNotNull { it.id.componentIdentifier as? ModuleComponentIdentifier }
                    .onEach {
                        // All of them have the Apache License 2.0.
                        check(
                            it.group in
                                listOf("io.ktor", "org.jetbrains.kotlin", "org.jetbrains.kotlinx")
                        ) {
                            "Look at the licence of $it, and add its text here."
                        }
                    }
                    .map {
                        "https://central.sonatype.com/artifact/${it.group}/${it.module}/${it.version}"
                    }
                    .distinct()
                    .sorted()
            }
    val apache = rootProject.file("LICENSE")
    // Kotlin's runtime and standard library have code of others, which asks for a notice of its
    // own.
    val inKotlin = rootProject.fileTree("config/licenses")
    inputs.files(licenses, apache).withPathSensitivity(PathSensitivity.NONE)
    inputs.files(inKotlin).withPathSensitivity(PathSensitivity.NAME_ONLY)
    inputs.property("libraries", libraries)
    val framework = outputFile
    doLast {
        // A framework for macOS has a folder for such files, the others have none.
        val resources = framework.get().resolve("Resources")
        val folder = if (resources.exists()) resources else framework.get()
        val line = "=".repeat(80)
        folder
            .resolve("licenses.txt")
            .writeText(
                licenses.get().asFile.readText() +
                    "\n$line\nKotlin and its libraries\nhttps://github.com/JetBrains/kotlin\n" +
                    libraries.get().joinToString("\n") +
                    "\n\n${apache.readText().trim('\n')}\n" +
                    inKotlin.files.sorted().joinToString("") {
                        "\n$line\n${it.nameWithoutExtension}, in Kotlin\n\n${it.readText().trim('\n')}\n"
                    }
            )
    }
}

interface Commands {
    @get:Inject val exec: ExecOperations
}

// AVPlayer loads nothing in a simulator that did not start: Kotlin runs its tests in one like that.
if ("iosSimulatorArm64" in appleTargets) {
    // Names the simulator that the tests started.
    val started = layout.buildDirectory.file("startedSimulator").get().asFile
    val commands = objects.newInstance<Commands>()
    val stopSimulator =
        tasks.register("stopSimulator") {
            description = "Stops the simulator, if the tests started it."
            onlyIf { started.exists() }
            doLast {
                commands.exec.exec {
                    commandLine("xcrun", "simctl", "shutdown", started.readText())
                    // It fails when the simulator stopped already.
                    isIgnoreExitValue = true
                }
                started.delete()
            }
        }
    val simulatorTest = tasks.named<KotlinNativeSimulatorTest>("iosSimulatorArm64Test")
    val startSimulator =
        tasks.register("startSimulator") {
            description = "Starts the simulator of the tests, and does not wait for it."
            // A simulator that starts slows down every other test: some ran out of time.
            mustRunAfter(
                "macosArm64Test",
                "testAndroidHostTest",
                ":core:iosSimulatorArm64Test",
                ":core:macosArm64Test",
                ":core:testAndroidHostTest",
                ":native:hostNativeTest",
                // After an error in the code, no test runs, and nothing stops the simulator.
                "linkDebugTestIosSimulatorArm64",
            )
            val simulator = simulatorTest.get().device
            doLast {
                // One of a run that did not come to its end.
                started.delete()
                val running = ByteArrayOutputStream()
                commands.exec.exec {
                    commandLine("xcrun", "simctl", "list", "devices", "booted")
                    standardOutput = running
                }
                if (simulator.get() !in running.toString()) {
                    started.parentFile.mkdirs()
                    started.writeText(simulator.get())
                    commands.exec.exec { commandLine("xcrun", "simctl", "boot", simulator.get()) }
                }
            }
        }
    simulatorTest.configure {
        standalone = false
        dependsOn(startSimulator)
        val simulator = device
        doFirst {
            commands.exec.exec { commandLine("xcrun", "simctl", "bootstatus", simulator.get()) }
        }
        // Also after a failed test.
        finalizedBy(stopSimulator)
    }
}

// The layer in Swift and its tests, on a Mac.
if ("macosArm64" in appleTargets) {
    val framework = layout.buildDirectory.dir("bin/macosArm64/releaseFramework")
    val output = layout.buildDirectory.dir("swift")
    val swift = rootProject.layout.projectDirectory.dir("swift")
    val swiftTest =
        tasks.register<Exec>("swiftTest") {
            description = "Compiles the layer in Swift with its tests, and runs them."
            group = "verification"
            dependsOn("linkReleaseFrameworkMacosArm64")
            inputs.dir(framework)
            inputs.dir(swift)
            outputs.dir(output)
            commandLine(
                "sh",
                swift.file("test.sh").asFile.path,
                framework.get().asFile.path,
                output.get().asFile.path,
                libs.versions.macos.min.get(),
            )
        }
    tasks.named("check") { dependsOn(swiftTest) }

    // The API reference in Swift, with Xcode's DocC: ./gradlew :proxy:swiftReference. Its links
    // work under -PswiftReferencePath only, which is the root of the server by default.
    val site = layout.buildDirectory.dir("swiftReference")
    tasks.register<Exec>("swiftReference") {
        description = "Makes the API reference of the layer in Swift, in build/swiftReference."
        group = "documentation"
        inputs.files(swiftTest)
        val catalog = swift.dir("Sources/P2PMediaLoader/P2PMediaLoader.docc")
        inputs.dir(catalog)
        outputs.dir(site)
        commandLine(
            listOf("xcrun", "docc", "convert", catalog.asFile.path) +
                listOf("--additional-symbol-graph-dir", output.get().asFile.path) +
                listOf("--fallback-display-name", "P2PMediaLoader") +
                listOf("--fallback-bundle-identifier", "com.novage.p2pml") +
                listOf("--transform-for-static-hosting", "--warnings-as-errors") +
                listOf("--hosting-base-path", "${findProperty("swiftReferencePath") ?: "/"}") +
                listOf("--output-path", site.get().asFile.path)
        )
    }
}

mavenPublishing {
    coordinates(artifactId = "p2p-media-loader-proxy")
    pom {
        name = "P2P Media Loader Proxy"
        description =
            "P2P delivery of HLS streams for a player that plays a URL, through a local server."
    }
}
