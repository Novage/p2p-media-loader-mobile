import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SourcesJar
import org.jetbrains.dokka.gradle.engine.parameters.KotlinPlatform
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.android.library)
}

// The Media3 integration: Media3 plays through the core (specs/api.md, "Media3").
// Android only, so a plain Android library with AGP's Kotlin.
android {
    namespace = "com.novage.p2pml.media3"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Pinned, as :core's: by default it follows compileSdk.
        aarMetadata { minCompileSdk = libs.versions.android.minCompileSdk.get().toInt() }
        // On a device, by hand with connectedAndroidTest; `build` does not run it.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The published bytecode, whatever JDK builds it, as :core's.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        warningsAsErrors = true
        // The SDK levels are chosen (gradle/libs.versions.toml), and a new
        // release of a dependency must not fail the build.
        disable += setOf("OldTargetApi", "GradleDependency", "NewerVersionAvailable")
    }
}

kotlin {
    // Public API only where it says so: the library goes to Maven Central.
    explicitApi()

    coreLibrariesVersion = libs.versions.kotlin.stdlib.get()

    compilerOptions {
        allWarningsAsErrors = true
        languageVersion = KotlinVersion.fromVersion(libs.versions.kotlin.language.get())
        apiVersion = languageVersion
        optIn.add("com.novage.p2pml.internal.InternalP2pmlApi")
        jvmTarget = JvmTarget.JVM_11
    }
}

// Dokka does not find the sources of a module that uses the Android plugin's own Kotlin.
val reference =
    dokka.dokkaSourceSets.register("release") {
        analysisPlatform = KotlinPlatform.AndroidJVM
        sourceRoots.from("src/main/kotlin")
        classpath.from(androidComponents.sdkComponents.bootClasspath)
    }

androidComponents {
    onVariants(selector().withName("release")) { variant ->
        reference.configure { classpath.from(variant.compileClasspath) }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

// The tasks with type resolution: the release variant has the same sources.
tasks.named("check") { dependsOn("detektDebug", "detektDebugUnitTest", "detektDebugAndroidTest") }

// Without type resolution, it would analyse the same code a second time.
tasks.named("detekt") { enabled = false }

dependencies {
    api(project(":core"))
    api(libs.media3.exoplayer.hls)
    api(libs.media3.exoplayer.dash)
    implementation(libs.kotlinx.coroutines.core)

    // With JUnit: outside a KMP module, the Kotlin plugin does not choose it.
    testImplementation(kotlin("test-junit"))
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.okhttp.mockwebserver3)
}

mavenPublishing {
    coordinates(artifactId = "p2p-media-loader-media3")
    pom {
        name = "P2P Media Loader Media3"
        description = "P2P delivery of HLS and DASH streams for Media3 and ExoPlayer."
    }
    // No javadoc: the API reference is a site.
    configure(
        AndroidSingleVariantLibrary(
            javadocJar = JavadocJar.Empty(),
            sourcesJar = SourcesJar.Sources(),
            variant = "release",
        )
    )
}
