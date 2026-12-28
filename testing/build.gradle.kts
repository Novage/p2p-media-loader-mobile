import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
}

val appleTargets = rootProject.extra["appleTargets"] as List<*>

// What the tests of :core and :proxy share, on each platform. Never published.
kotlin {
    compilerOptions { allWarningsAsErrors = true }

    android {
        namespace = "com.novage.p2pml.testing"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    if ("macosArm64" in appleTargets) macosArm64()
    if ("iosArm64" in appleTargets) iosArm64()
    if ("iosSimulatorArm64" in appleTargets) iosSimulatorArm64()
    if ("tvosArm64" in appleTargets) tvosArm64()
    if ("tvosSimulatorArm64" in appleTargets) tvosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            // A test reads headers and WebSocket frames.
            api(libs.ktor.http.cio)
            api(libs.ktor.websockets)
            implementation(libs.ktor.network)
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

tasks.named("check") { dependsOn("detektMainAndroid") }

// Without type resolution, it would analyse the same code a second time.
tasks.named("detekt") { enabled = false }
