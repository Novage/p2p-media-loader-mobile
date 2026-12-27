import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.detekt)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    // The KMP Android library plugin registers no lint task of its own.
    alias(libs.plugins.android.lint)
}

// The local server, for a player that plays a URL (specs/local-server.md).
// Its settings are :core's, whose comments say why.
kotlin {
    explicitApi()

    compilerOptions {
        allWarningsAsErrors = true
        optIn.add("com.novage.p2pml.internal.InternalP2pmlApi")
    }

    android {
        namespace = "com.novage.p2pml.proxy"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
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

    iosArm64()
    iosSimulatorArm64()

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
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        getByName("androidHostTest").dependencies {
            implementation(libs.okhttp.mockwebserver3)
        }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
}

tasks.named("check") {
    dependsOn("detektMainAndroid", "detektHostTestAndroid")
    dependsOn("compileTestKotlinIosArm64", "compileTestKotlinIosSimulatorArm64")
}

// The tests on the simulator need Xcode.
val simulatorTestTasks = setOf("linkDebugTestIosSimulatorArm64", "iosSimulatorArm64Test")

tasks.matching { it.name in simulatorTestTasks }.configureEach { enabled = false }

// Without type resolution, it would analyse the same code a second time.
tasks.named("detekt") { enabled = false }
