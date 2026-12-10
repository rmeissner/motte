import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.mavenPublish)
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
        // Instrumented smoke test of leanSPHINCS (needs a device or emulator, see README.md).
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
            }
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
