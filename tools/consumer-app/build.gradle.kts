import java.util.Properties

// An app that uses the library as a developer gets it, from Maven files: see CONTRIBUTING.md,
// "The Maven files". It proves the lowest Kotlin that README.md names, so it does not follow the
// versions of the library's own build: this Android Gradle plugin brings Kotlin 2.2.10.
plugins { id("com.android.application") version "9.5.3" }

val library =
    Properties()
        .apply { file("../../gradle.properties").reader().use(::load) }
        .getProperty("VERSION_NAME")

android {
    namespace = "com.novage.p2pml.consumer"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = library
    }

    buildTypes {
        // R8 with the library's own rules. The debug key signs it, so that it installs.
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("ua.com.novage:p2p-media-loader-media3:$library")
    implementation("ua.com.novage:p2p-media-loader-proxy:$library")
    implementation("androidx.media3:media3-ui:1.11.1")
}
