import groovy.json.JsonSlurper
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.maven.publish)
}

// The native code: QuickJS and the engine in one library, libp2pml.so for
// Android and libp2pml.a for Kotlin/Native.
// A module of its own, because the KMP Android library plugin has no native
// build; :core depends on it.
android {
    namespace = "com.novage.p2pml.nativelib"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()
    // No Kotlin here: its library would become a dependency of the published artifact.
    enableKotlin = false

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
        // Pinned, as :core's: by default it follows compileSdk.
        aarMetadata { minCompileSdk = libs.versions.android.minCompileSdk.get().toInt() }
        // x86 runs only on old emulators.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        // Ada is C++: libc++ is linked into libp2pml.so, which
        // exports none of it.
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_static" } }
    }

    externalNativeBuild {
        cmake {
            path = file("CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }

    lint {
        warningsAsErrors = true
        // The SDK levels are chosen (gradle/libs.versions.toml), and a new
        // release of a dependency must not fail the build.
        disable += setOf("GradleDependency", "NewerVersionAvailable")
    }
}

/** Configures CMakeLists.txt with the SDK's CMake and Ninja, and builds it. */
abstract class CmakeBuild : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal abstract val sourceDir: DirectoryProperty

    @get:Internal abstract val cmakeBin: DirectoryProperty

    // Its path names the CMake version, so a new version builds again.
    @get:Input
    val cmakePath: String
        get() = cmakeBin.get().asFile.path

    // Not an output: ctest writes its logs in the host build's, which would make that task out of
    // date after each run of the C tests.
    @get:LocalState abstract val buildDir: DirectoryProperty

    protected fun cmakeBuild(options: List<String>) {
        val cmake = cmakeBin.file("cmake").get().asFile.path
        val out = buildDir.get().asFile.path
        exec.exec {
            commandLine(cmake, "-S", sourceDir.get().asFile.path, "-B", out, "-G", "Ninja")
            args("-DCMAKE_MAKE_PROGRAM=${cmakeBin.file("ninja").get().asFile.path}")
            args(options)
        }
        exec.exec { commandLine(cmake, "--build", out) }
    }
}

/**
 * Builds the native code for this computer with the SDK's CMake and the NDK's clang-tidy: the JNI
 * library for the JVM tests of :core, and the C tests (see CMakeLists.txt).
 */
abstract class HostNativeBuild : CmakeBuild() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val jniHeader: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val clangTidy: RegularFileProperty

    @get:OutputFile abstract val jniLibrary: RegularFileProperty

    @get:OutputFile abstract val testProgram: RegularFileProperty

    @get:OutputFile abstract val rtcTestProgram: RegularFileProperty

    @get:OutputFile abstract val peerTestProgram: RegularFileProperty

    @get:OutputFile abstract val sctpTimerTestProgram: RegularFileProperty

    @TaskAction
    fun build() =
        cmakeBuild(
            listOf(
                // Asserts on: QuickJS checks for leaked objects when it frees a runtime.
                "-DCMAKE_BUILD_TYPE=Debug",
                "-DP2PML_HOST=ON",
                "-DP2PML_JNI_H=${jniHeader.get().asFile.path}",
                "-DP2PML_CLANG_TIDY=${clangTidy.get().asFile.path}",
            )
        )
}

/** Runs the C tests of the host build. */
abstract class HostNativeTest : DefaultTask() {
    @get:Inject abstract val exec: ExecOperations

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val testProgram: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rtcTestProgram: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val peerTestProgram: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sctpTimerTestProgram: RegularFileProperty

    @get:Internal abstract val cmakeBin: DirectoryProperty

    @get:OutputFile abstract val passed: RegularFileProperty

    @TaskAction
    fun test() {
        exec.exec {
            commandLine(
                cmakeBin.file("ctest").get().asFile.path,
                "--test-dir",
                testProgram.get().asFile.parentFile.path,
                "--output-on-failure",
            )
        }
        passed.get().asFile.writeText("passed\n")
    }
}

/**
 * Builds the engine and what it needs as one static library, for the Kotlin/Native target [sdk] and
 * [minVersion] (see CMakeLists.txt, P2PML_APPLE).
 */
abstract class AppleNativeBuild : CmakeBuild() {
    @get:Input abstract val sdk: Property<String>

    @get:Input abstract val minVersion: Property<String>

    @get:OutputFile abstract val library: RegularFileProperty

    @TaskAction
    fun build() =
        cmakeBuild(
            listOfNotNull(
                // As the Android release: optimized, with the symbols for a crash report.
                "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
                "-DP2PML_APPLE=ON",
                // CMake's own default on a Mac, where its name would mean a cross-compilation.
                when {
                    sdk.get() == "macosx" -> null
                    sdk.get().startsWith("appletv") -> "-DCMAKE_SYSTEM_NAME=tvOS"
                    else -> "-DCMAKE_SYSTEM_NAME=iOS"
                },
                "-DCMAKE_OSX_SYSROOT=${sdk.get()}",
                "-DCMAKE_OSX_ARCHITECTURES=arm64",
                "-DCMAKE_OSX_DEPLOYMENT_TARGET=${minVersion.get()}",
            )
        )
}

// The npm packages whose files CMakeLists.txt embeds, the web core's bundle and xmldom's files: at
// the versions and the sha512 that package-lock.json pins. All of node_modules is the output, so
// CMakeLists.txt alone lists the files.
val npmCi =
    tasks.register<Exec>("npmCi") {
        workingDir = layout.projectDirectory.asFile
        commandLine("npm", "ci", "--ignore-scripts", "--no-audit", "--no-fund")
        inputs
            .files("package.json", "package-lock.json")
            .withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.dir("node_modules")
    }

val sdk = androidComponents.sdkComponents
val sdkCmakeBin = sdk.sdkDirectory.map { it.dir("cmake/${libs.versions.cmake.get()}/bin") }

// The external sources that CMakeLists.txt builds from .deps: QuickJS, Ada, libdatachannel and
// Mbed TLS, at the URLs and sha256 of cmake/deps.cmake. Once for all ABIs and variants, so that no
// configure downloads.
// Outside build/, as AGP's .cxx: clean keeps them, and .cxx's ninja files still find the
// CMakeLists.txt files they list.
val depsDir = layout.projectDirectory.dir(".deps")
val fetchNativeDeps =
    tasks.register<Exec>("fetchNativeDeps") {
        val script = layout.projectDirectory.file("cmake/deps.cmake")
        // With the patch of usrsctp.
        inputs.dir(script.asFile.parentFile).withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.dir(depsDir)
        executable = sdkCmakeBin.get().file("cmake").asFile.path
        args("-DDEPS_DIR=${depsDir.asFile.path}", "-P", script.asFile.path)
    }

/**
 * Writes one text file with the licences of the code of others in libp2pml.so. It finds the parts
 * itself: the sources of cmake/deps.cmake, the npm packages of package.json, and the packages that
 * the source map of the web core's bundle names.
 */
abstract class Licenses : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val depsScript: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val packageLock: RegularFileProperty

    // Not inputs: the hashes in the two files above fix their content.
    @get:Internal abstract val deps: DirectoryProperty

    @get:Internal abstract val nodeModules: DirectoryProperty

    @get:OutputDirectory abstract val assets: DirectoryProperty

    private fun noticesIn(sources: File): List<String> {
        val comment = Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)
        return sources
            .walkTopDown()
            .filter { it.extension == "c" || it.extension == "h" }
            .sorted()
            .flatMap { file -> comment.findAll(file.readText()).map { it.value } }
            .filter { "Copyright" in it }
            .distinct()
            .toList()
    }

    private class Part(val name: String, val address: String, val folder: File)

    @TaskAction
    fun write() {
        val sources =
            Regex("""\nfetch\((\S+)\s+(https:\S+)""")
                .findAll(depsScript.get().asFile.readText())
                .map {
                    val (folder, address) = it.destructured
                    Part(folder.substringAfterLast('/'), address, deps.get().dir(folder).asFile)
                }
        val lock = JsonSlurper().parse(packageLock.get().asFile) as Map<*, *>
        val installed = lock["packages"] as Map<*, *>
        val ours =
            ((installed[""] as Map<*, *>)["dependencies"] as Map<*, *>).keys.map { name ->
                "$name" to "${(installed["node_modules/$name"] as Map<*, *>)["version"]}"
            }
        // Such as ../node_modules/.pnpm/@videojs+vhs-utils@4.1.3/node_modules/@videojs/vhs-utils/…
        val bundled =
            Regex("""/\.pnpm/@?[^/"@]+@([^/"_(]+)[^/"]*/node_modules/((?:@[^/"]+/)?[^/"]+)/""")
                .findAll(
                    nodeModules
                        .file("p2p-media-loader-core/dist/p2p-media-loader-core.es.js.map")
                        .get()
                        .asFile
                        .readText()
                )
                .map { it.groupValues[2] to it.groupValues[1] }
                .toSortedSet(compareBy { it.first })
        check(bundled.isNotEmpty()) { "The source map of the web core names no package." }
        val packages =
            (ours + bundled).map { (name, version) ->
                Part(
                    name,
                    "https://www.npmjs.com/package/$name/v/$version",
                    nodeModules.get().dir(name).asFile,
                )
            }
        val text = buildString {
            append("P2P Media Loader Native includes the software below. ")
            append("The source of each part is at its address. ")
            append("It uses mbedtls under the Apache License 2.0.\n")
            for (part in sources + packages) {
                val license =
                    part.folder.listFiles().orEmpty().singleOrNull {
                        it.name.lowercase().substringBefore('.') == "license"
                    } ?: error("${part.name} has no licence file, or more than one: ${part.folder}")
                append("\n${"=".repeat(80)}\n${part.name}\n${part.address}\n\n")
                append("${license.readText().trim('\n')}\n")
                // Its licence file names only two of its owners, and the licence asks for the
                // notices of all: they are in its sources.
                if (part.name == "usrsctp") {
                    noticesIn(part.folder.resolve("usrsctplib")).forEach { append("\n$it\n") }
                }
            }
        }
        assets.file("p2p-media-loader/licenses.txt").get().asFile.run {
            parentFile.mkdirs()
            writeText(text)
        }
    }
}

val licenses =
    tasks.register<Licenses>("licenses") {
        dependsOn(npmCi, fetchNativeDeps)
        depsScript = layout.projectDirectory.file("cmake/deps.cmake")
        packageLock = layout.projectDirectory.file("package-lock.json")
        deps = depsDir
        nodeModules = layout.projectDirectory.dir("node_modules")
    }

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(licenses, Licenses::assets)
}

// The CMake tasks of the Android build run after preBuild, for each variant and ABI.
tasks.named("preBuild") { dependsOn(npmCi, fetchNativeDeps) }

// The NDK's tools for this computer.
val ndkHost = rootProject.extra["ndkHost"] as String
val ndkToolchain = sdk.ndkDirectory.map { it.dir("toolchains/llvm/prebuilt/$ndkHost") }
val hostBuildDir = layout.buildDirectory.dir("host")

val hostNativeBuild =
    tasks.register<HostNativeBuild>("hostNativeBuild") {
        // cmake/deps.cmake, not the downloaded files: its hashes fix their content.
        sources.from("CMakeLists.txt", ".clang-tidy", "cmake", "src", "test", npmCi)
        dependsOn(fetchNativeDeps)
        sourceDir = layout.projectDirectory
        cmakeBin = sdkCmakeBin
        jniHeader = ndkToolchain.map { it.file("sysroot/usr/include/jni.h") }
        clangTidy = ndkToolchain.map { it.file("bin/clang-tidy") }
        buildDir = hostBuildDir
        jniLibrary = hostBuildDir.map { it.file(System.mapLibraryName("p2pml")) }
        testProgram = hostBuildDir.map { it.file("engine_test") }
        rtcTestProgram = hostBuildDir.map { it.file("rtc_test") }
        peerTestProgram = hostBuildDir.map { it.file("peer_test") }
        sctpTimerTestProgram = hostBuildDir.map { it.file("sctp_timer_test") }
    }

val hostNativeTest =
    tasks.register<HostNativeTest>("hostNativeTest") {
        testProgram = hostNativeBuild.flatMap { it.testProgram }
        rtcTestProgram = hostNativeBuild.flatMap { it.rtcTestProgram }
        peerTestProgram = hostNativeBuild.flatMap { it.peerTestProgram }
        sctpTimerTestProgram = hostNativeBuild.flatMap { it.sctpTimerTestProgram }
        cmakeBin = sdkCmakeBin
        passed = layout.buildDirectory.file("host-test/passed")
    }

tasks.named("check") { dependsOn(hostNativeTest) }

// For the Kotlin/Native targets of :core, by the target's name.
val appleSdks =
    mapOf(
        "macosArm64" to ("macosx" to libs.versions.macos.min.get()),
        "iosArm64" to ("iphoneos" to libs.versions.ios.min.get()),
        "iosSimulatorArm64" to ("iphonesimulator" to libs.versions.ios.min.get()),
        "tvosArm64" to ("appletvos" to libs.versions.tvos.min.get()),
        "tvosSimulatorArm64" to ("appletvsimulator" to libs.versions.tvos.min.get()),
    )

for (target in rootProject.extra["appleTargets"] as List<*>) {
    val (appleSdk, appleMin) = appleSdks.getValue(target.toString())
    tasks.register<AppleNativeBuild>("appleNativeBuild_$target") {
        sources.from("CMakeLists.txt", "cmake", "src", npmCi)
        dependsOn(fetchNativeDeps)
        sourceDir = layout.projectDirectory
        cmakeBin = sdkCmakeBin
        this.sdk = appleSdk
        minVersion = appleMin
        buildDir = layout.buildDirectory.dir("apple/$target")
        library = buildDir.file("libp2pml.a")
    }
}

mavenPublishing {
    coordinates(artifactId = "p2p-media-loader-core-native")
    pom {
        name = "P2P Media Loader Core Native"
        description = "The native code of p2p-media-loader-core. An app does not add it."
    }
}
