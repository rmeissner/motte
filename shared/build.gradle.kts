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
        minSdk = 24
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
        jvmTest.dependencies {
            implementation(libs.junit)
        }
    }
}
