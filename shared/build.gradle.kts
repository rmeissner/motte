import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.mavenPublish)
}

// leanSphincs: the Rust crate in `rust/` is built for the build host, the UniFFI Kotlin bindings are generated from it
// and the native library is bundled as JNA resource (jvm target only).
val hostOs: String = System.getProperty("os.name").lowercase()
val hostArch: String = System.getProperty("os.arch").lowercase()
val jnaArch =
    when (hostArch) {
        "amd64", "x86_64", "x86-64" -> "x86-64"
        "aarch64", "arm64" -> "aarch64"
        else -> hostArch
    }
val nativeLibInfo =
    when {
        hostOs.contains("mac") || hostOs.contains("darwin") -> "libmotte_leansphincs.dylib" to "darwin-$jnaArch"
        hostOs.contains("win") -> "motte_leansphincs.dll" to "win32-$jnaArch"
        else -> "libmotte_leansphincs.so" to "linux-$jnaArch"
    }
val nativeLibFileName = nativeLibInfo.first
val jnaResourcePrefix = nativeLibInfo.second
val rustDir = rootProject.layout.projectDirectory.dir("rust")
val nativeLib = rustDir.file("target/release/$nativeLibFileName")
val uniffiDir = layout.buildDirectory.dir("generated/uniffi")

// Android: the NDK is taken from ANDROID_NDK_HOME or <sdk>/ndk/<pinned version>, the sdk from ANDROID_HOME or local.properties.
val ndkVersion = libs.versions.ndk.get()
val androidMinSdk = 24
val sdkDirFromProperties =
    providers
        .fileContents(rootProject.layout.projectDirectory.file("local.properties"))
        .asText
        .map { text ->
            text
                .lineSequence()
                .firstOrNull { it.startsWith("sdk.dir=") }
                ?.substringAfter("=")
                ?.trim()
                .orEmpty()
        }
val ndkDir: Provider<String> =
    providers
        .environmentVariable("ANDROID_NDK_HOME")
        .orElse(
            providers
                .environmentVariable("ANDROID_HOME")
                .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
                .orElse(sdkDirFromProperties)
                .map { "$it/ndk/$ndkVersion" },
        )
val ndkHostTag =
    when {
        hostOs.contains("mac") || hostOs.contains("darwin") -> "darwin-x86_64"
        hostOs.contains("win") -> "windows-x86_64"
        else -> "linux-x86_64"
    }
val ndkClangSuffix = if (hostOs.contains("win")) ".cmd" else ""

// ABI, Rust target triple, NDK clang prefix
val androidAbis =
    listOf(
        Triple("arm64-v8a", "aarch64-linux-android", "aarch64-linux-android"),
        Triple("armeabi-v7a", "armv7-linux-androideabi", "armv7a-linux-androideabi"),
        Triple("x86_64", "x86_64-linux-android", "x86_64-linux-android"),
    )
val androidRustSources =
    rustDir.asFileTree.matching {
        exclude("target/**")
    }
val androidLibsDir = uniffiDir.map { it.dir("jniLibs") }

val cargoBuildLeanSphincs by tasks.registering(Exec::class) {
    description = "Builds the leanSphincs native library with cargo."
    inputs
        .files(
            rustDir.asFileTree.matching {
                exclude("target/**")
            },
        ).withPropertyName("rustSources")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(nativeLib)
    workingDir = rustDir.asFile
    commandLine("cargo", "build", "--release", "--manifest-path", "Cargo.toml", "-p", "motte-leansphincs")
}

val generateLeanSphincsBindings by tasks.registering(Exec::class) {
    description = "Generates the UniFFI Kotlin bindings from the leanSphincs native library."
    dependsOn(cargoBuildLeanSphincs)
    val outDir = uniffiDir.map { it.dir("kotlin") }
    inputs.file(nativeLib).withPropertyName("nativeLib").withPathSensitivity(PathSensitivity.NONE)
    outputs.dir(outDir)
    workingDir = rustDir.asFile
    doFirst { outDir.get().asFile.deleteRecursively() }
    commandLine(
        "cargo",
        "run",
        "--release",
        "--manifest-path",
        "Cargo.toml",
        "--bin",
        "uniffi-bindgen",
        "--",
        "generate",
        "--library",
        nativeLib.asFile.absolutePath,
        "--language",
        "kotlin",
        "--no-format",
        "--out-dir",
        outDir.get().asFile.absolutePath,
    )
}

val copyLeanSphincsNativeLib by tasks.registering(Copy::class) {
    description = "Copies the leanSphincs native library to where JNA loads it from the classpath."
    dependsOn(cargoBuildLeanSphincs)
    from(nativeLib)
    into(uniffiDir.map { it.dir("resources/$jnaResourcePrefix") })
}

// Cross-compiles the native library for each Android ABI with the NDK's clang as linker (no cargo-ndk). Only the Android
// packaging depends on these tasks, so the JVM build and the tests do not need the NDK.
abstract class CollectJniLibs
    @Inject
    constructor(
        private val fs: FileSystemOperations,
    ) : DefaultTask() {
        @get:InputFiles
        @get:PathSensitive(PathSensitivity.RELATIVE)
        abstract val libs: ConfigurableFileCollection

        // The ABI of each file in `libs` (same order).
        @get:Input
        abstract val abis: ListProperty<String>

        @get:OutputDirectory
        abstract val outputDirectory: DirectoryProperty

        @TaskAction
        fun collect() {
            fs.sync {
                into(outputDirectory)
                libs.files.zip(abis.get()).forEach { (lib, abi) -> from(lib) { into(abi) } }
            }
        }
    }

val copyLeanSphincsAndroidLibs by tasks.registering(CollectJniLibs::class) {
    description = "Collects the Android leanSphincs native libraries as jniLibs/<abi>/."
    outputDirectory.set(androidLibsDir)
}
androidAbis.forEach { (abi, triple, clangPrefix) ->
    val cargoBuild =
        tasks.register<Exec>("cargoBuildLeanSphincsAndroid-$abi") {
            description = "Builds the leanSphincs native library for Android $abi with cargo and the NDK."
            inputs.files(androidRustSources).withPropertyName("rustSources").withPathSensitivity(PathSensitivity.RELATIVE)
            inputs.property("ndkVersion", ndkVersion)
            outputs.file(rustDir.file("target/$triple/release/libmotte_leansphincs.so"))
            workingDir = rustDir.asFile
            val linker = ndkDir.map { "$it/toolchains/llvm/prebuilt/$ndkHostTag/bin/$clangPrefix$androidMinSdk-clang$ndkClangSuffix" }
            // Resolved to a plain string at configuration time; a missing NDK fails when cargo cannot run the linker.
            environment("CARGO_TARGET_${triple.uppercase().replace('-', '_')}_LINKER", linker.get())
            commandLine("cargo", "build", "--release", "--manifest-path", "Cargo.toml", "-p", "motte-leansphincs", "--target", triple)
        }
    copyLeanSphincsAndroidLibs.configure {
        libs.from(cargoBuild.map { rustDir.file("target/$triple/release/libmotte_leansphincs.so") })
        abis.add(abi)
    }
}

group = "dev.rimeissner.motte"
version = "0.2.0"

publishing {
    repositories {
        maven {
            // ...
        }
    }
}

kotlin {
    jvm()
    android {
        namespace = "dev.rimeissner.motte.shared"
        compileSdk = 36
        minSdk = androidMinSdk
        optimization.consumerKeepRules.publish = true
        optimization.consumerKeepRules.file("consumer-rules.pro")
        // Instrumented smoke test of the native library (needs a device or emulator, see README.md).
        withDeviceTestBuilder { sourceSetTreeName = "test" }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    // Keeps the default hierarchy (iOS source sets) and adds `jvmCommonMain` / `jvmCommonTest` shared by jvm and android.
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmCommon") {
                withJvm()
                withCompilations { it.target.platformType == KotlinPlatformType.androidJvm }
            }
        }
    }
    listOf(
        iosX64(),
        iosArm64(),
        iosSimulatorArm64(),
    ).forEach {
        it.binaries.framework {
            baseName = "shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlin.stdlib)
            implementation(libs.okio)
            implementation(libs.kotlinx.coroutines)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        named("jvmCommonMain") {
            dependencies {
                implementation(libs.bouncycastle)
                // The generated bindings need JNA to compile; the runtime artifact differs per target (jar on the jvm, aar on android).
                compileOnly(libs.jna)
            }
            kotlin.srcDir(generateLeanSphincsBindings.map { uniffiDir.get().dir("kotlin") })
        }
        jvmMain {
            dependencies {
                implementation(libs.jna)
            }
            resources.srcDir(copyLeanSphincsNativeLib.map { uniffiDir.get().dir("resources") })
        }
        androidMain.dependencies {
            implementation("${libs.jna.get()}@aar")
        }
        getByName("androidDeviceTest").dependencies {
            implementation(libs.runner)
            implementation(libs.ext.junit)
            implementation(libs.junit)
        }
        jvmTest.dependencies {
            implementation(libs.junit)
        }
    }
}

// The Android library plugin has no `jniLibs.srcDir`; the generated native libraries are added through the variant API.
androidComponents {
    onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(copyLeanSphincsAndroidLibs, CollectJniLibs::outputDirectory)
    }
}
