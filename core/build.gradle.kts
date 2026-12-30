import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinMultiplatform
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    // The KMP Android library plugin registers no lint task of its own.
    alias(libs.plugins.android.lint)
}

// The Apple targets that this computer can build (the root build file).
val appleTargets = rootProject.extra["appleTargets"] as List<*>

/** Writes the version of gradle.properties into a Kotlin file, for P2pMediaLoader.version. */
abstract class GenerateVersion : DefaultTask() {
    @get:Input abstract val version: Property<String>

    @get:OutputDirectory abstract val directory: DirectoryProperty

    @TaskAction
    fun generate() {
        val file = directory.file("com/novage/p2pml/core/LibraryVersion.kt").get().asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            package com.novage.p2pml.core

            internal const val LIBRARY_VERSION = "${version.get()}"

            """
                .trimIndent()
        )
    }
}

val generateVersion =
    tasks.register<GenerateVersion>("generateVersion") {
        version = providers.gradleProperty("VERSION_NAME")
        directory = layout.buildDirectory.dir("generated/version")
    }

kotlin {
    // Public API only where it says so: the library goes to Maven Central and
    // into an XCFramework.
    explicitApi()

    // For an app with an older Kotlin (gradle/libs.versions.toml).
    coreLibrariesVersion = libs.versions.kotlin.stdlib.get()

    compilerOptions {
        allWarningsAsErrors = true
        languageVersion = KotlinVersion.fromVersion(libs.versions.kotlin.language.get())
        apiVersion = languageVersion
        // @HiddenFromObjC and @HidesFromObjC: what Swift does not see.
        optIn.add("kotlin.experimental.ExperimentalObjCRefinement")
        // Kotlin calls them a beta: the parts of the engine that each platform has its own of.
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    android {
        namespace = "com.novage.p2pml.core"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
        // On a device: the native library on a real ABI. Run by hand with
        // connectedAndroidDeviceTest; `build` does not run it.
        withDeviceTest { instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
        // The classes and methods that native code finds by name.
        optimization {
            consumerKeepRules.publish = true
            consumerKeepRules.files.add(file("consumer-rules.pro"))
        }
        // What an app that uses the library must compile against. Pinned:
        // by default it follows compileSdk.
        aarMetadata {
            minCompileSdk = libs.versions.android.minCompileSdk.get().toInt()
        }
        // The published bytecode, whatever JDK builds it.
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
        // Here, not in a top-level `lint {}` block: that one configures only
        // the standalone JVM lint task, not the Android one.
        lint {
            warningsAsErrors = true
            // The SDK levels are chosen (gradle/libs.versions.toml), and a new
            // release of a dependency must not fail the build.
            disable += setOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable")
        }
    }

    if ("macosArm64" in appleTargets) macosArm64()
    if ("iosArm64" in appleTargets) iosArm64()
    if ("iosSimulatorArm64" in appleTargets) iosSimulatorArm64()
    if ("tvosArm64" in appleTargets) tvosArm64()
    if ("tvosSimulatorArm64" in appleTargets) tvosSimulatorArm64()

    // The C engine (native/), built for each target.
    targets.withType<KotlinNativeTarget>().configureEach {
        // The comments go into the klib, and :proxy's framework shows them in Xcode.
        compilerOptions { freeCompilerArgs.add("-Xexport-kdoc") }
        val library = project(":native").layout.buildDirectory.file("apple/$name/libp2pml.a").get()
        val buildTask = ":native:appleNativeBuild_$name"
        val interop =
            compilations.getByName("main").cinterops.create("p2pml") {
                includeDirs(rootDir.resolve("native/src"), rootDir.resolve("native/.deps/quickjs"))
                extraOpts("-libraryPath", library.asFile.parent)
            }
        tasks.named(interop.interopProcessingTaskName) {
            dependsOn(buildTask)
            inputs.file(library).withPathSensitivity(PathSensitivity.NONE)
        }
    }

    sourceSets {
        commonMain { kotlin.srcDir(generateVersion) }
        commonMain.dependencies {
            implementation(libs.ktor.client.core)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.atomicfu)
        }
        androidMain.dependencies {
            implementation(project(":native"))
            implementation(libs.ktor.client.okhttp)
        }
        appleMain.dependencies { implementation(libs.ktor.client.darwin) }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":testing"))
        }
        getByName("androidDeviceTest").dependencies {
            implementation(kotlin("test"))
            implementation(project(":testing"))
            implementation(libs.androidx.test.runner)
            implementation(libs.okhttp.mockwebserver3)
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

// The tasks with type resolution; the Android compilations include commonMain. "Compiler errors
// found" is about the expect and actual declarations, which detekt sees in one module.
tasks.named("check") {
    dependsOn("detektMainAndroid", "detektHostTestAndroid", "detektDeviceTestAndroid")
}

// The JVM host tests load the native library from :native's host build.
val hostNativeDir = project(":native").layout.buildDirectory.dir("host").get()

tasks.withType<Test>().configureEach {
    dependsOn(":native:hostNativeBuild")
    inputs
        .file(hostNativeDir.file(System.mapLibraryName("p2pml")))
        .withPathSensitivity(PathSensitivity.NONE)
    systemProperty("java.library.path", hostNativeDir.asFile.path)
    // JDK 24 and later warn on System.loadLibrary without it.
    // -Xcheck:jni: the JVM checks the JNI calls, as CheckJNI does on Android.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Xcheck:jni")
}

// Without type resolution, it would analyse the same code a second time.
tasks.named("detekt") { enabled = false }

mavenPublishing {
    coordinates(artifactId = "p2p-media-loader-core")
    pom {
        name = "P2P Media Loader Core"
        description =
            "The core of P2P Media Loader for native players: P2P delivery of HLS and DASH streams."
    }
    // No javadoc: the API reference is a site.
    configure(
        KotlinMultiplatform(
            javadocJar = JavadocJar.Empty(),
            sourcesJar = SourcesJar.Sources(),
        )
    )
}
