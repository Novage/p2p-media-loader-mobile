import com.vanniktech.maven.publish.AndroidSingleVariantLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinMultiplatform
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import com.vanniktech.maven.publish.SourcesJar
import java.util.Properties
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.dokka.gradle.DokkaExtension

plugins {
    // Gives the root project the `check` task that Spotless adds its check to.
    base
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.lint) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.dokka)
    alias(libs.plugins.maven.publish) apply false
    alias(libs.plugins.spotless)
}

// The NDK's name for this computer, in the path to its tools. native/ uses it too.
val ndkHost =
    System.getProperty("os.name").let {
        when {
            it.startsWith("Mac") -> "darwin-x86_64"
            it.startsWith("Windows") -> "windows-x86_64"
            else -> "linux-x86_64"
        }
    }

extra.set("ndkHost", ndkHost)

// The Apple targets that this computer can build: none on Linux and Windows, macOS where Kotlin
// finds an Xcode (or tools/no-xcode, see CONTRIBUTING.md), and iOS and tvOS where Xcode has their
// SDKs. -PandroidOnly leaves them out on a Mac too.
fun xcrun(vararg arguments: String): Boolean =
    providers
        .exec {
            commandLine("xcrun", *arguments)
            isIgnoreExitValue = true
        }
        .result
        .get()
        .exitValue == 0

val appleTargets = buildList {
    if (System.getProperty("os.name").startsWith("Mac") && !hasProperty("androidOnly")) {
        if (xcrun("--no-cache", "--find", "xcodebuild")) add("macosArm64")
        else
            logger.warn(
                "No Xcode: this build has no Apple targets. See CONTRIBUTING.md, \"Build\"."
            )
        if (xcrun("--sdk", "iphoneos", "--show-sdk-path")) {
            add("iosArm64")
            add("iosSimulatorArm64")
        }
        if (xcrun("--sdk", "appletvos", "--show-sdk-path")) {
            add("tvosArm64")
            add("tvosSimulatorArm64")
        }
    }
}

extra.set("appleTargets", appleTargets)

// The tests do not run for tvOS: they need a simulator that Xcode does not
// bring, and iOS runs the same code.
subprojects {
    tasks.configureEach {
        if (name.contains("tvos", ignoreCase = true) && "Test" in name) enabled = false
    }
    // The log of a failure on GitHub has the message of the test too, not only the type.
    tasks.withType<AbstractTestTask>().configureEach {
        testLogging.exceptionFormat = TestExceptionFormat.FULL
    }
}

// The API reference in Kotlin for the people who use the library, in build/dokka/html: ./gradlew
// dokkaGenerateHtml. It fails on a public declaration with no comment and on a wrong link. The one
// in Swift is :proxy:swiftReference.
dokka {
    moduleName = "P2P Media Loader Native"
    // The first page. Its links to GitHub name the tag of the release.
    dokkaPublications.configureEach { includes.from("config/dokka/index.md") }
}

dependencies {
    dokka(project(":core"))
    dokka(project(":media3"))
    dokka(project(":proxy"))
}

subprojects {
    plugins.withId("org.jetbrains.dokka") {
        extensions.configure<DokkaExtension> {
            // As its Maven artifact.
            moduleName = "p2p-media-loader-${project.name}"
            dokkaPublications.configureEach { failOnWarning = true }
            dokkaSourceSets.configureEach {
                reportUndocumented = true
                // An app on an Apple platform uses the layer in Swift, which has its own reference.
                suppress = name !in setOf("commonMain", "androidMain", "release")
                perPackageOption {
                    matchingRegex = """com\.novage\.p2pml\.(internal|engine)(\..*)?"""
                    suppress = true
                }
            }
        }
    }
}

// Maven Central gets the library for Android (specs/api.md): tools/release/maven-central.sh. For a
// trial, build/maven gets it from publishAllPublicationsToBuildRepository.
subprojects {
    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            publishToMavenCentral()
            // Maven Central refuses an upload with no signature. A trial has no key.
            if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()
            // No javadoc: the API reference is a site.
            plugins.withId("org.jetbrains.kotlin.multiplatform") {
                configure(KotlinMultiplatform(JavadocJar.Empty(), SourcesJar.Sources()))
            }
            plugins.withId("com.android.library") {
                configure(
                    AndroidSingleVariantLibrary(JavadocJar.Empty(), SourcesJar.Sources(), "release")
                )
            }
            pom {
                url = "https://github.com/Novage/p2p-media-loader-native"
                licenses {
                    license {
                        name = "Apache License 2.0"
                        url = "https://www.apache.org/licenses/LICENSE-2.0.txt"
                        distribution = "repo"
                    }
                }
                developers {
                    developer {
                        id = "Novage"
                        name = "Novage"
                        url = "https://github.com/Novage"
                    }
                }
                scm {
                    url = "https://github.com/Novage/p2p-media-loader-native"
                    connection = "scm:git:https://github.com/Novage/p2p-media-loader-native.git"
                    developerConnection =
                        "scm:git:ssh://git@github.com/Novage/p2p-media-loader-native.git"
                }
            }
        }
        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "build"
                    url = uri(rootProject.layout.buildDirectory.dir("maven"))
                }
            }
        }
        tasks.withType<AbstractPublishToMaven>().configureEach {
            val targets = appleTargets
            doFirst {
                check(targets.isEmpty()) {
                    "Maven Central gets no Apple targets: publish with -PandroidOnly."
                }
            }
        }
    }
}

/**
 * Fails when a document names another version of the library than gradle.properties, and when
 * CHANGELOG.md has no section for it.
 */
abstract class CheckDocumentVersions : DefaultTask() {
    @get:Input abstract val version: Property<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val documents: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val changelog: RegularFileProperty

    @get:OutputFile abstract val passed: RegularFileProperty

    @TaskAction
    fun check() {
        // In a dependency line, in a link to a release on GitHub, and in what a reader enters in
        // Xcode.
        val names =
            Regex(
                """ua\.com\.novage:p2p-media-loader-[a-z0-9-]+:([^"]+)|""" +
                    """p2p-media-loader-native/(?:blob|tree)/v([^/#)]+)|""" +
                    """Version"[^`]*`([^`]+)`"""
            )
        // The API reference has a folder for each minor version.
        val folders = Regex("""p2p-media-loader-native/docs/v([^/#)]+)""")
        val minor = version.get().split('.').take(2).joinToString(".")
        val wrong = documents.flatMap { document ->
            val text = document.readText()
            fun others(regex: Regex, right: String) =
                regex
                    .findAll(text)
                    .map { name -> name.groupValues.drop(1).first { it.isNotEmpty() } }
                    .filter { it != right }
                    .map { "${document.path}: $it" }
            others(names, version.get()) + others(folders, minor)
        }
        if (wrong.isNotEmpty()) {
            throw GradleException(
                "Not VERSION_NAME of gradle.properties, ${version.get()}:\n" +
                    wrong.joinToString("\n")
            )
        }
        if ("## ${version.get()}" !in changelog.get().asFile.readLines()) {
            throw GradleException("CHANGELOG.md has no section \"## ${version.get()}\"")
        }
        passed.get().asFile.writeText("passed\n")
    }
}

val checkDocumentVersions =
    tasks.register<CheckDocumentVersions>("checkDocumentVersions") {
        version = providers.gradleProperty("VERSION_NAME")
        documents.from("README.md", "config/dokka/index.md")
        documents.from(fileTree("guides") { include("*.md") })
        documents.from("swift/Sources/P2PMediaLoader/P2PMediaLoader.docc/P2PMediaLoader.md")
        changelog = layout.projectDirectory.file("CHANGELOG.md")
        passed = layout.buildDirectory.file("document-versions/passed")
    }

tasks.named("check") { dependsOn(checkDocumentVersions) }

// One formatter for every Kotlin and Gradle file: ktfmt leaves no style to
// choose, so code from any author comes out the same.
spotless {
    val ktfmtVersion = libs.versions.ktfmt.get()
    // Each module's source paths, not the whole tree: a walk into build/
    // races with parallel tasks that rewrite it. A new module is covered.
    val modules =
        subprojects.map { it.projectDir.relativeTo(rootDir).invariantSeparatorsPath } +
            "tools/consumer-app"
    kotlin {
        target(modules.map { "$it/src/**/*.kt" })
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
    kotlinGradle {
        target(listOf("*.gradle.kts") + modules.map { "$it/*.gradle.kts" })
        ktfmt(ktfmtVersion).kotlinlangStyle()
    }
    // The NDK's clang-format, so that its version follows the NDK's.
    format("c") {
        target("native/src/**/*.c", "native/src/**/*.h", "native/test/**/*.c")
        // The style file by path: Spotless passes the code without its path,
        // so clang-format would not find it from the source file.
        clangFormat(libs.versions.clang.format.get())
            .pathToExe(clangFormatPath())
            .style("file:${rootDir.resolve(".clang-format")}")
    }
    format("misc") {
        target(
            "gradle/*.toml",
            "gradle/wrapper/*.properties",
            "config/**/*.yml",
            "gradle.properties",
            ".gitignore",
            ".gitattributes",
            ".editorconfig",
            ".clang-format",
            "native/.clang-tidy",
            "native/CMakeLists.txt",
            "native/cmake/*.cmake",
            "core/*.pro",
        )
        trimTrailingWhitespace()
        endWithNewline()
    }
}

fun clangFormatPath(): String {
    val localProperties = Properties()
    file("local.properties").takeIf { it.exists() }?.reader()?.use(localProperties::load)
    val sdkDir =
        localProperties.getProperty("sdk.dir")
            ?: System.getenv("ANDROID_HOME")
            ?: error("Set sdk.dir in local.properties or ANDROID_HOME")
    return "$sdkDir/ndk/${libs.versions.ndk.get()}/toolchains/llvm/prebuilt/$ndkHost/bin/clang-format"
}
